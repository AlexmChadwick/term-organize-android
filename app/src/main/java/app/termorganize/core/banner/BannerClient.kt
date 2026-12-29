// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
// Banner registration client. Endpoint shape follows SearchNEU (AGPL-3.0). See NOTICE.md.

package app.termorganize.core.banner

import app.termorganize.core.model.AppJson
import app.termorganize.core.model.AttributeInfo
import app.termorganize.core.model.Campus
import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.SectionRestriction
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.formUrlEncode
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit

open class BannerClient(
    client: HttpClient? = null,
) {
    private val httpClient: HttpClient by lazy {
        client ?: run {
            requireAndroidBannerRuntime()
            HttpClient(OkHttp) {
                expectSuccess = false
                engine {
                    config {
                        connectTimeout(8, TimeUnit.SECONDS)
                        readTimeout(20, TimeUnit.SECONDS)
                        callTimeout(25, TimeUnit.SECONDS)
                    }
                }
            }
        }
    }
    private val base = "https://nubanner.neu.edu/StudentRegistrationSsb/ssb/"

    private fun HttpResponse.checked(): HttpResponse {
        check(status.isSuccess()) { "Banner request failed (HTTP ${status.value})" }
        return this
    }

    open suspend fun fetchTerms(): List<Term> {
        val terms = BannerTermList.collect { page ->
            val text = httpClient.get(base + "classSearch/getTerms?offset=$page&max=${BannerTermList.PAGE_SIZE}&searchTerm=").checked().bodyAsText()
            AppJson.catalog.decodeFromString<List<BannerTerm>>(text)
        }
        check(terms.isNotEmpty()) { "Banner returned no terms" }
        return terms.map { Term(it.code, HTMLText.decodeEntities(it.description)) }
    }

    open suspend fun openSession(term: String): String {
        val response: HttpResponse = httpClient.post(base + "term/search?mode=search") {
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(
                listOf(
                    "term" to term, "studyPath" to "", "studyPathText" to "",
                    "startDatepicker" to "", "endDatepicker" to "",
                ).formUrlEncode(),
            )
        }
        val cookies = response.checked().headers.getAll("Set-Cookie").orEmpty()
            .map { it.substringBefore(';') }
            .filter { it.contains('=') }
        if (cookies.isEmpty()) error("Banner did not start a search session")
        return cookies.joinToString("; ")
    }

    open suspend fun searchSections(term: String, cookie: String, subject: String? = null, number: String? = null, offset: Int = 0, pageSize: Int = 500): List<BannerSection> =
        searchPage(term, cookie, offset, pageSize, subject, number).data.orEmpty()

    /**
     * Live sections for one course. Banner matches the number as a prefix, so the complete answer is
     * collected before it is filtered. No exact match for a course with [previous] sections is far more
     * likely a Banner fault than a cancellation, so that is a failure and the caller keeps what it has.
     */
    open suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>): List<CourseSection> {
        val (cookie, banner) = stableSnapshot(term) { cookie ->
            cookie to collectSections(term, cookie, key.subject, key.number)
        }
        val exact = banner.filter { it.subject == key.subject && it.courseNumber == key.number }
        check(exact.isNotEmpty() || previous.isEmpty()) {
            "Banner listed no sections for ${key.description}. The saved sections were kept."
        }
        val taught = exact.map { section ->
            val fmt = runCatching { facultyMeetings(term, section.courseReferenceNumber, cookie) }.getOrDefault(emptyList())
            section.withFacultyMeetings(fmt)
        }
        return CatalogBuilder.makeSections(taught, previous.associateBy { it.crn })
    }

    /**
     * Restriction lists for each section. Requests run one after another so a course with many
     * sections does not stampede Banner. A failed section stays out of the map and remains unknown.
     */
    open suspend fun fetchRestrictions(term: String, crns: List<String>): Map<String, List<SectionRestriction>> {
        val wanted = crns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (wanted.isEmpty()) return emptyMap()
        val cookie = openSession(term)
        val found = LinkedHashMap<String, List<SectionRestriction>>()
        for ((index, crn) in wanted.withIndex()) {
            if (index > 0) delay(250)
            val html = runCatching { postRestrictions(term, crn, cookie) }.getOrNull() ?: continue
            found[crn] = BannerParsers.restrictions(html)
        }
        return found
    }

    /**
     * Instructors for one section. The search-results row leaves faculty empty;
     * this is the call the Banner page makes when a row is expanded.
     */
    open suspend fun facultyMeetings(term: String, crn: String, cookie: String): List<BannerMeetingFaculty> {
        val text = httpClient.get(base + "searchResults/getFacultyMeetingTimes") {
            parameter("term", term)
            parameter("courseReferenceNumber", crn)
            header(HttpHeaders.Cookie, cookie)
        }.checked().bodyAsText()
        return runCatching {
            AppJson.catalog.decodeFromString(BannerFacultyMeetingTimes.serializer(), text).fmt.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** Fills empty faculty lists. Failures keep the section as Banner returned it. */
    open suspend fun attachFaculty(
        term: String,
        sections: List<BannerSection>,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<BannerSection> {
        val need = sections.filter { section ->
            section.courseReferenceNumber.isNotEmpty() &&
                section.meetingsFaculty.orEmpty().all { it.faculty.isNullOrEmpty() }
        }
        if (need.isEmpty()) return sections
        val cookie = openSession(term)
        val updates = ConcurrentHashMap<String, BannerSection>()
        val gate = Semaphore(6)
        val done = AtomicInteger(0)
        val total = need.size
        coroutineScope {
            need.map { section ->
                async {
                    gate.withPermit {
                        val fmt = runCatching { facultyMeetings(term, section.courseReferenceNumber, cookie) }.getOrDefault(emptyList())
                        updates[section.courseReferenceNumber] = section.withFacultyMeetings(fmt)
                        onProgress(done.incrementAndGet(), total)
                    }
                }
            }.awaitAll()
        }
        return sections.map { updates[it.courseReferenceNumber] ?: it }
    }

    open suspend fun fetchSubjects(term: String): List<Subject> =
        fetchCodes("classSearch/get_subject", term, 900).map { Subject(it.code, HTMLText.decodeEntities(it.description).trim()) }

    open suspend fun fetchCampuses(term: String): List<Campus> =
        fetchCodes("classSearch/get_campus", term, 200).map { Campus(it.code, HTMLText.decodeEntities(it.description).trim()) }

    open suspend fun fetchAttributes(term: String): List<AttributeInfo> =
        fetchCodes("classSearch/get_attribute", term, 500).map { AttributeInfo(it.code, HTMLText.decodeEntities(it.description).trim()) }

    open suspend fun resetSearch(cookie: String) {
        httpClient.post(base + "classSearch/resetDataForm") {
            header(HttpHeaders.Cookie, cookie)
        }.checked()
    }

    /**
     * Every section in a term. Fails unless Banner reports one total throughout and sends exactly that
     * many distinct sections, because the result replaces the saved catalog.
     */
    open suspend fun fetchAllSections(
        term: String,
        pageSize: Int = 500,
        onProgress: (fetched: Int, total: Int) -> Unit = { _, _ -> },
    ): List<BannerSection> = stableSnapshot(term) { cookie ->
        val total = reportedTotal(searchPage(term, cookie, offset = 0, pageSize = 1))
        check(total > 0) { "Banner returned no sections" }
        onProgress(0, total)
        collectSections(term, cookie, pageSize = pageSize, expectedTotal = total, onProgress = onProgress)
    }

    /** The section list changed or fell short while it was being read. A new session may get a stable one. */
    private class UnstableSnapshotException(message: String) : IllegalStateException(message)

    /** Runs [collect] in a new session, starting over when Banner's answer shifts part way through. */
    private suspend fun <T> stableSnapshot(term: String, collect: suspend (cookie: String) -> T): T {
        repeat(SNAPSHOT_ATTEMPTS - 1) {
            try {
                return collect(openSession(term))
            } catch (_: UnstableSnapshotException) {
                delay(250)
            }
        }
        return collect(openSession(term))
    }

    /** Pages through one search. A safety cap keeps a bad total from paging forever. */
    private suspend fun collectSections(
        term: String,
        cookie: String,
        subject: String? = null,
        number: String? = null,
        pageSize: Int = 500,
        expectedTotal: Int? = null,
        onProgress: (fetched: Int, total: Int) -> Unit = { _, _ -> },
    ): List<BannerSection> {
        var total = expectedTotal
        val sections = LinkedHashMap<String, BannerSection>()
        var page = 0
        do {
            val response = searchPage(term, cookie, page * pageSize, pageSize, subject, number)
            val reported = reportedTotal(response)
            if (reported != (total ?: reported)) throw UnstableSnapshotException("Banner changed its section total during the download")
            total = reported
            val rows = response.data.orEmpty()
            for (row in rows) {
                check(row.courseReferenceNumber.isNotBlank() && row.subject.isNotBlank() && row.courseNumber.isNotBlank()) {
                    "Banner returned a section without a CRN or course"
                }
                check(row.term.isNullOrBlank() || row.term == term) { "Banner returned sections for another term" }
                sections.putIfAbsent(row.courseReferenceNumber, row)
            }
            onProgress(minOf(sections.size, reported), reported)
            page += 1
        } while (sections.size < reported && rows.size == pageSize && page < 80)
        if (sections.size != total) throw UnstableSnapshotException("Banner returned an incomplete section list")
        return sections.values.toList()
    }

    private fun reportedTotal(page: BannerSectionPage): Int =
        checkNotNull(page.totalCount) { "Banner did not report a section total" }

    /**
     * Live sections for specific courses. One session, reset between courses.
     * Banner treats the course number as a prefix, so only exact matches are kept.
     */
    open suspend fun fetchSections(term: String, courses: List<CourseKey>): Map<CourseKey, List<BannerSection>> {
        if (courses.isEmpty()) return emptyMap()
        val cookie = openSession(term)
        val out = LinkedHashMap<CourseKey, List<BannerSection>>()
        courses.forEachIndexed { index, key ->
            if (index > 0) resetSearch(cookie)
            val page = searchSections(term, cookie, key.subject, key.number, pageSize = 500)
            out[key] = page.filter { it.subject == key.subject && it.courseNumber == key.number }
        }
        return out
    }

    /** Which of [courses] have at least one exact section in [term]. One session, reset between courses. */
    open suspend fun fetchOfferedCourses(term: String, courses: List<CourseKey>): Set<CourseKey> {
        if (courses.isEmpty()) return emptySet()
        val cookie = openSession(term)
        val offered = mutableSetOf<CourseKey>()
        courses.forEachIndexed { index, key ->
            if (index > 0) resetSearch(cookie)
            val page = searchSections(term, cookie, key.subject, key.number, pageSize = 20)
            if (page.any { it.subject == key.subject && it.courseNumber == key.number }) offered += key
        }
        return offered
    }

    /**
     * Catalog entry for one course in one term: title, credits, requisites, and mutual exclusions.
     * Null when that term's catalog does not list the course.
     */
    open suspend fun fetchCourseInfo(
        course: CourseKey,
        term: String,
        subjects: suspend () -> BannerParsers.SubjectLookup,
    ): CourseInfo? {
        if (!catalogLists(course, term)) return null
        val detailsHtml = postCourseForm("courseSearchResults/getCourseCatalogDetails", "catalog", term, course)
        val prerequisitesHtml = postCourseForm("courseSearchResults/getPrerequisites", "preReqs", term, course)
        val corequisitesHtml = postCourseForm("courseSearchResults/getCorequisites", "coReqs", term, course)
        val exclusionsHtml = postCourseForm("courseSearchResults/getCourseMutuallyExclusions", "mexc", term, course)
        val lookup = subjects()
        val descriptionHtml = postCourseForm("courseSearchResults/getCourseDescription", "courseDescription", term, course)
        val details = BannerParsers.catalogDetails(detailsHtml)
        return CourseInfo(
            key = course,
            title = details.title.orEmpty(),
            minCredits = details.minCredits,
            maxCredits = details.maxCredits,
            prerequisites = BannerParsers.prerequisites(prerequisitesHtml, lookup),
            corequisites = BannerParsers.corequisites(corequisitesHtml, lookup),
            equivalents = BannerParsers.mutualExclusions(exclusionsHtml, lookup),
            sourceTerm = term,
            fetchedAt = System.currentTimeMillis() / 1000.0,
            description = BannerParsers.description(descriptionHtml),
            college = details.college,
            department = details.department,
        )
    }

    private suspend fun catalogLists(course: CourseKey, term: String): Boolean {
        val text = httpClient.get(base + "courseSearch/get_subjectcoursecombo") {
            parameter("searchTerm", "${course.subject} ${course.number}")
            parameter("term", term)
            parameter("offset", 1)
            parameter("max", 10)
        }.checked().bodyAsText()
        val items = AppJson.catalog.decodeFromString<List<BannerCodeDescription>>(text)
        return BannerParsers.catalogCodes(items, course)
    }

    private suspend fun postRestrictions(term: String, crn: String, cookie: String): String {
        val response = httpClient.post(base + "searchResults/getRestrictions") {
            contentType(ContentType.Application.FormUrlEncoded)
            header(HttpHeaders.Cookie, cookie)
            setBody(listOf("term" to term, "courseReferenceNumber" to crn).formUrlEncode())
        }
        return BannerParsers.requireFragment(response.checked().bodyAsText(), "restrictions")
    }

    private suspend fun postCourseForm(path: String, label: String, term: String, course: CourseKey): String {
        val response = httpClient.post(base + path) {
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(
                listOf("courseNumber" to course.number, "subjectCode" to course.subject, "term" to term).formUrlEncode(),
            )
        }
        return BannerParsers.requireFragment(response.checked().bodyAsText(), label)
    }

    private suspend fun searchPage(
        term: String,
        cookie: String,
        offset: Int,
        pageSize: Int,
        subject: String? = null,
        number: String? = null,
    ): BannerSectionPage {
        val text = httpClient.get(base + "searchResults/searchResults") {
            parameter("txt_term", term)
            parameter("pageOffset", offset)
            parameter("pageMaxSize", pageSize)
            parameter("sortColumn", "subjectDescription")
            parameter("sortDirection", "asc")
            parameter("txt_subject", subject)
            parameter("txt_courseNumber", number)
            header(HttpHeaders.Cookie, cookie)
        }.checked().bodyAsText()
        val page = AppJson.catalog.decodeFromString(BannerSectionPage.serializer(), text)
        check(page.success != false && page.data != null) { "Banner section search failed" }
        return page
    }

    private suspend fun fetchCodes(path: String, term: String, max: Int): List<BannerCodeDescription> {
        val text = httpClient.get(base + path) {
            parameter("searchTerm", "")
            parameter("term", term)
            parameter("offset", 1)
            parameter("max", max)
        }.checked().bodyAsText()
        return AppJson.catalog.decodeFromString(text)
    }

    open fun close() {
        runCatching { httpClient.close() }
    }

    private companion object {
        const val SNAPSHOT_ATTEMPTS = 3
    }
}

internal class BannerProvider(private val createClient: () -> BannerClient) {
    fun create(): BannerClient = createClient()

    suspend fun <T> shared(block: suspend (BannerClient) -> T): T = sharedMutex.withLock {
        val client = create()
        try { block(client) } finally { client.close() }
    }

    private companion object {
        val sharedMutex = Mutex()
    }
}

internal val liveBannerProvider = BannerProvider {
    requireAndroidBannerRuntime()
    BannerClient()
}

private fun requireAndroidBannerRuntime() {
    // ART reports Dalvik on Android. Host JVMs must inject a fixture or an HTTP engine.
    check(System.getProperty("java.vm.name") == "Dalvik") {
        "Live Banner requires Android. Inject a Banner fixture for JVM tests."
    }
}
