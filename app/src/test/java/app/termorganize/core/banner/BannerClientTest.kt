// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.core.banner

import app.termorganize.core.model.CourseKey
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class BannerClientTest {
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
                else -> "[]"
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
                else -> 200 to ""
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
        reply = { 200 to """{"success":true,"totalCount":2,"data":[{"courseReferenceNumber":"1"}]}""" }
        val failure = runCatching { client.fetchAllSections(term) }.exceptionOrNull()
        assertEquals("Banner returned an incomplete catalog", failure?.message)
    }
}
