// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.core.banner

import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Requisite
import app.termorganize.core.model.Term
import app.termorganize.logic.offering.CourseInfoFetching
import app.termorganize.logic.offering.CourseInfoLookup
import app.termorganize.logic.offering.CourseInfoRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URLDecoder

class BannerClientTest {
    @get:Rule val folder = TemporaryFolder()
    private val term = "20+27&x=#%"
    private val key = CourseKey("A&B + É", "10/2#%20")
    private val urls = mutableListOf<HttpUrl>()
    private val forms = mutableListOf<Map<String, String>>()
    private var reply: (String) -> Pair<Int, String> = { 200 to "[]" }

    private val client = BannerClient(HttpClient(OkHttp) {
        engine {
            addInterceptor { chain ->
                val request = chain.request()
                urls.add(request.url)
                request.body?.let { body ->
                    val buffer = Buffer()
                    body.writeTo(buffer)
                    forms.add(buffer.readUtf8().split('&').associate {
                        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                    })
                }
                val (status, text) = reply(request.url.pathSegments.last())
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(status).message("Fixture").header("Set-Cookie", "session=test")
                    .body(text.toResponseBody()).build()
            }
        }
    })

    @After fun close() = client.close()

    @Test fun queryAndFormValuesRoundTripOnce() = runBlocking {
        reply = { path ->
            200 to when (path) {
                "searchResults" -> """{"data":[]}"""
                "get_subjectcoursecombo" -> """[{"code":"${key.description}"}]"""
                else -> emptyFragments[path] ?: "[]"
            }
        }
        client.searchSections(term, "session=test", key.subject, key.number, 12, 25)
        val search = urls.single()
        assertEquals(term, search.queryParameter("txt_term"))
        assertEquals(key.subject, search.queryParameter("txt_subject"))
        assertEquals(key.number, search.queryParameter("txt_courseNumber"))
        assertEquals("12", search.queryParameter("pageOffset"))
        assertEquals("25", search.queryParameter("pageMaxSize"))

        client.fetchSubjects(term)
        assertEquals(term, urls.last().queryParameter("term"))
        client.facultyMeetings(term, key.number, "session=test")
        assertEquals(key.number, urls.last().queryParameter("courseReferenceNumber"))
        client.fetchRestrictions(term, listOf(key.number))
        assertEquals(term, forms.first()["term"])
        assertEquals("", forms.first()["studyPath"])
        assertEquals(mapOf("term" to term, "courseReferenceNumber" to key.number), forms.last())

        client.fetchCourseInfo(key, term) { BannerParsers.SubjectLookup(emptyList()) }
        val combo = urls.single { it.pathSegments.last() == "get_subjectcoursecombo" }
        assertEquals(key.description, combo.queryParameter("searchTerm"))
        assertEquals(term, combo.queryParameter("term"))
        val expected = mapOf("term" to term, "subjectCode" to key.subject, "courseNumber" to key.number)
        assertEquals(List(5) { expected }, forms.drop(2))
    }

    @Test fun descriptionErrorPageIsNeverReturnedAsCourseText() = runBlocking {
        reply = { path ->
            when (path) {
                "get_subjectcoursecombo" -> 200 to """[{"code":"${key.description}"}]"""
                "getCourseDescription" -> 503 to "<p>Service unavailable</p>"
                else -> 200 to emptyFragments[path].orEmpty()
            }
        }
        val failure = runCatching {
            client.fetchCourseInfo(key, term) { BannerParsers.SubjectLookup(emptyList()) }
        }.exceptionOrNull()
        assertEquals("Banner request failed (HTTP 503)", failure?.message)
    }

    @Test fun malformedListingsAreFailuresInsteadOfNegativeLookups() = runBlocking {
        reply = { 200 to "<html>Unavailable</html>" }
        assertTrue(runCatching { client.fetchTerms() }.isFailure)
        assertTrue(runCatching {
            client.fetchCourseInfo(key, term) { BannerParsers.SubjectLookup(emptyList()) }
        }.isFailure)
    }

    @Test fun failedOrIncompleteSearchCannotReplaceKnownSections() = runBlocking {
        reply = { 200 to """{"success":false,"data":[]}""" }
        assertTrue(runCatching { client.refreshCourse(term, key, emptyList()) }.isFailure)
        reply = { 200 to """{"success":true,"totalCount":2,"data":[${row("1")}]}""" }
        val failure = runCatching { client.fetchAllSections(term) }.exceptionOrNull()
        assertEquals("Banner returned an incomplete section list", failure?.message)
    }

    /** The sections Banner sends when a course has nothing to list. */
    private val emptyFragments = mapOf(
        "getCourseCatalogDetails" to """<section aria-labelledby="catalog"><span>Title:</span><span>Known title</span><br/></section>""",
        "getPrerequisites" to """<section aria-labelledby="preReqs"><h3>Catalog Prerequisites</h3> No prerequisite information available.</section>""",
        "getCorequisites" to """<section aria-labelledby="coReqs"><h3>Corequisites</h3> No corequisite information available.</section>""",
        "getCourseMutuallyExclusions" to """<section aria-labelledby="mexc">No Mutual Exclusion information available.</section>""",
        "getCourseDescription" to "\n<section aria-labelledby=\"courseDescription\"><!-- text -->No course description is available.</section> ",
        "getRestrictions" to """<section aria-labelledby="restrictions"></section>""",
    )
    private val course = CourseKey("CS", "3000")
    private val known = listOf(CourseSection("1", "CS", "3000"), CourseSection("2", "CS", "3000"))

    private fun row(crn: String, number: String = "3000", rowTerm: String = term) =
        """{"term":"$rowTerm","courseReferenceNumber":"$crn","subject":"CS","courseNumber":"$number"}"""

    private fun page(total: Int, vararg rows: String) =
        200 to """{"success":true,"totalCount":$total,"data":[${rows.joinToString(",")}]}"""

    private fun failure(block: suspend () -> Any?): String? =
        runBlocking { runCatching { block() } }.exceptionOrNull()?.message

    @Test fun inconclusiveSeatRefreshIsAFailure() = runBlocking {
        val kept = "Banner listed no sections for CS 3000. The saved sections were kept."
        reply = { page(0) }
        assertEquals(kept, failure { client.refreshCourse(term, course, known) })
        assertEquals(emptyList<CourseSection>(), client.refreshCourse(term, course, emptyList()))
        reply = { page(1, row("9", "3000L")) }
        assertEquals(kept, failure { client.refreshCourse(term, course, known) })
        reply = { page(2, row("1")) }
        assertEquals("Banner returned an incomplete section list", failure { client.refreshCourse(term, course, known) })
        reply = { page(1, row("1")) }
        assertEquals(listOf("1"), client.refreshCourse(term, course, known).map { it.crn })
    }

    @Test fun seatRefreshReadsEveryPageBeforeFiltering() = runBlocking {
        val first = Array(500) { row("${it + 10}", "3000L") }
        reply = { path ->
            when {
                path != "searchResults" -> 200 to "{}"
                urls.last().queryParameter("pageOffset") == "0" -> page(501, *first)
                else -> page(501, row("1"))
            }
        }
        assertEquals(listOf("1"), client.refreshCourse(term, course, known).map { it.crn })
    }

    @Test fun fullDownloadRejectsChangedTotalsAndInvalidRows() {
        fun download(pages: (probe: Boolean) -> Pair<Int, String>): String? {
            reply = { path -> if (path == "searchResults") pages(urls.last().queryParameter("pageMaxSize") == "1") else 200 to "" }
            return failure { client.fetchAllSections(term) }
        }
        assertEquals(
            "Banner changed its section total during the download",
            download { probe -> if (probe) page(1, row("1")) else page(2, row("1")) },
        )
        assertEquals("Banner returned a section without a CRN or course", download { page(1, "{}") })
        assertEquals("Banner returned a section without a CRN or course", download { page(1, row("1", number = " ")) })
        assertEquals("Banner returned sections for another term", download { page(1, row("1", rowTerm = "202730")) })
        assertEquals("Banner returned an incomplete section list", download { page(2, row("1"), row("1")) })
        assertEquals("Banner returned an incomplete section list", download { page(1, row("1"), row("2")) })
        assertEquals("Banner did not report a section total", download { 200 to """{"data":[${row("1")}]}""" })
    }

    @Test fun fullDownloadStartsOverWhenTheListChanges() = runBlocking {
        var searches = 0
        reply = { path ->
            if (path != "searchResults") 200 to ""
            else if (++searches == 1) page(1, row("1")) else page(2, row("1"), row("2"))
        }
        assertEquals(listOf("1", "2"), client.fetchAllSections(term).map { it.courseReferenceNumber })
        assertEquals(2, urls.count { it.pathSegments.last() == "search" })
    }

    @Test fun errorPagesWithStatus200AreNotCourseDetails() = runBlocking {
        fun serve(path: String, body: String?) = 200 to when (path) {
            "get_subjectcoursecombo" -> """[{"code":"CS3000"}]"""
            else -> body ?: emptyFragments.getValue(path)
        }
        suspend fun fetch() = client.fetchCourseInfo(course, term) { BannerParsers.SubjectLookup(emptyList()) }
        reply = { serve(it, null) }
        assertEquals("", fetch()!!.description)
        assertEquals("Known title", fetch()!!.title)
        val errors = listOf(
            "", "<p>Service unavailable</p>", "<html><body>Sign in</body></html>",
            "<html><body><section aria-labelledby=\"courseDescription\">Sign in</section></body></html>",
            "<section>Service unavailable</section>",
        )
        for (broken in emptyFragments.keys - "getRestrictions") for (body in errors) {
            reply = { serve(it, body.takeIf { _ -> it == broken }) }
            assertEquals("$broken $body", "Banner returned an unexpected page", failure { fetch() })
        }
        reply = { 200 to "<html>Sign in</html>" }
        assertTrue("An error page is not an empty restriction list", client.fetchRestrictions(term, listOf("1")).isEmpty())
        reply = { 200 to emptyFragments.getValue("getRestrictions") }
        assertEquals(mapOf("1" to emptyList<Any>()), client.fetchRestrictions(term, listOf("1")))
    }

    @Test fun malformedListingIsNotAMiss() = runBlocking {
        for (body in listOf("[{}]", """[{"code":" "}]""", """[{"code":"CS3000"},{}]""")) {
            reply = { 200 to body }
            assertEquals("Banner returned a malformed course listing", failure {
                client.fetchCourseInfo(course, term) { BannerParsers.SubjectLookup(emptyList()) }
            })
        }
        reply = { 200 to "[]" }
        assertNull(client.fetchCourseInfo(course, term) { BannerParsers.SubjectLookup(emptyList()) })
    }

    @Test fun unusableAnswersKeepTheExpiredRecordAfterReopening() = runBlocking {
        val terms = listOf(Term("202710", "Fall 2026 Semester"), Term("202630", "Spring 2026 Semester"))
        val old = CourseInfo(
            course, "Known title", 4.0, 4.0, description = "Known text",
            prerequisites = Requisite.course(CourseKey("CS", "2510")), sourceTerm = "202710", fetchedAt = 0.0,
        )
        val sibling = CourseKey("CS", "4050")
        var live = false
        var clock = 0.0
        val fetcher = object : CourseInfoFetching {
            override suspend fun terms() = terms
            override suspend fun catalogEntry(key: CourseKey, term: String): CourseInfo? =
                if (!live) old.takeIf { it.key == key }
                else if (key == sibling) old.copy(key = sibling, fetchedAt = clock)
                else client.fetchCourseInfo(key, term) { BannerParsers.SubjectLookup(emptyList()) }
        }
        fun open() = CourseInfoRepository(fetcher, folder.root, now = { clock })
        open().lookup(course)
        live = true
        clock = 200.0 * 24 * 3600
        val answers = listOf<(String) -> String>(
            // The newest term is malformed and the older term is a real miss.
            { if (urls.last().queryParameter("term") == "202710") "[{}]" else "[]" },
            { if (it == "get_subjectcoursecombo") """[{"code":"CS3000"}]""" else "<html>Service unavailable</html>" },
        )
        for (answer in answers) {
            reply = { 200 to answer(it) }
            assertTrue(open().lookup(listOf(course, sibling))[sibling] is CourseInfoLookup.Found)
            assertNull("No miss was saved", open().cachedLookup(course))
            assertEquals(CourseInfoLookup.Found(old.copy(isRetired = false), isStale = true), open().lookup(course))
            clock += 181.0 * 24 * 3600
        }
    }
}
