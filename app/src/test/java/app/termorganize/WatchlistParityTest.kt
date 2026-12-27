// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.banner.BannerClient
import app.termorganize.core.model.CourseSection
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.WatchItem
import app.termorganize.logic.watchlist.WatchlistAlert.Kind
import app.termorganize.logic.watchlist.WatchlistComparison.compare
import app.termorganize.logic.watchlist.WatchlistStatus
import app.termorganize.logic.watchlist.newWatchItem
import app.termorganize.logic.watchlist.withNewerChecks
import app.termorganize.work.fetchWatchedCourses
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchlistParityTest {
    private val queued = CourseSection("12345", "CS", "3000", seatsRemaining = 2, waitlistCount = 3)
    private val key = queued.courseKey
    private val fall = newWatchItem(queued, "Course", "202710")
    private val spring = fall.copy(termCode = "202730")
    private val open = queued.copy(waitlistCount = 0, waitlistRemaining = 3)

    @Test fun queueCanReformAndClearWhileRawSeatsStayPositive() {
        fun check(items: List<WatchItem>, section: CourseSection, time: Long) =
            compare(items, mapOf(fall.termCode to mapOf(key to listOf(section))), time)

        val opened = check(listOf(fall), open, 1)
        assertEquals(Kind.SEATS, opened.alerts.single().kind)
        val closed = check(opened.items, queued, 2)
        assertEquals(0, closed.items.single().lastSeatsRemaining)
        assertEquals(1L, closed.items.single().lastNotifiedAt)
        val spot = check(closed.items, queued.copy(waitlistRemaining = 1), 3)
        assertEquals(Kind.WAITLIST, spot.alerts.single().kind)
        val reopened = check(spot.items, open, 4)
        assertEquals(Kind.SEATS, reopened.alerts.single().kind)
        assertTrue(check(reopened.items, open, 5).alerts.isEmpty())
    }

    @Test fun missingStateSurvivesStorageAndClearsOnlyForRecheckedWatches() {
        val other = fall.copy(crn = "56789", courseKey = key.copy(number = "4000"))
        val missing = compare(listOf(fall, spring, other), mapOf(fall.termCode to emptyMap()), 1)
        assertEquals(setOf(fall.id, other.id), missing.missingIDs)
        assertEquals(spring, missing.items[1])
        val stored = UserJson.decode(UserJson.encode(UserData(watchlist = missing.items))).watchlist
        assertEquals(WatchlistStatus.MISSING, WatchlistStatus.of(stored.first()))
        val live = mapOf(fall.termCode to mapOf(key to listOf(open)), spring.termCode to mapOf(key to emptyList()))
        val refreshed = compare(stored, live, 2, partialTerms = true)
        assertEquals(WatchlistStatus.OPEN, WatchlistStatus.of(refreshed.items.first()))
        assertEquals(WatchlistStatus.MISSING, WatchlistStatus.of(refreshed.items[1]))
        assertEquals(stored.last(), refreshed.items.last())
        assertEquals(fall.termCode, refreshed.alerts.single().termCode)
        val both = compare(listOf(fall, spring), live.mapValues { mapOf(key to listOf(open)) }, 3)
        assertEquals(listOf("watch-seats-202710-12345", "watch-seats-202730-12345"), both.alerts.map { it.identifier })
    }

    @Test fun refreshDeduplicatesPerTermAndDistinguishesEmptyFromFailure() = runTest {
        val another = fall.copy(crn = "23456")
        val failed = fall.copy(courseKey = key.copy(number = "4000"), crn = "34567")
        val items = listOf(fall, another, failed, spring)
        var requests = 0
        val live = fetchWatchedCourses(items) { term, course ->
            requests++
            if (course == failed.courseKey) error("Offline")
            if (term == fall.termCode) emptyList() else listOf(open)
        }
        assertEquals(3, requests)
        val result = compare(items, live, 5, partialTerms = true)
        assertEquals(setOf(fall.id, another.id), result.missingIDs)
        assertEquals(failed, result.items[2])
        assertEquals(spring.termCode, result.alerts.single().termCode)
    }

    @Test fun onlyConfirmedEmptySearchMarksAWatchMissing() = runBlocking {
        val empty = """{"success":true,"totalCount":0,"data":[]}"""
        val replies = mapOf(
            "3000" to (200 to empty),
            "3001" to (503 to empty),
            "3002" to (200 to """{"success":false,"data":[]}"""),
            "3003" to (200 to """{"success":true}"""),
            "3004" to (200 to """{"success":true,"totalCount":1,"data":[]}"""),
        )
        val items = replies.keys.mapIndexed { index, number ->
            fall.copy(crn = (12345 + index).toString(), courseKey = key.copy(number = number), lastCheckedAt = 1)
        }
        val client = BannerClient(HttpClient(OkHttp) {
            engine {
                addInterceptor { chain ->
                    val request = chain.request()
                    val number = request.url.queryParameter("txt_courseNumber")
                    val (status, body) = if (number == null) 200 to "" else replies.getValue(number)
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(status).message("Fixture").header("Set-Cookie", "session=test")
                        .body(body.toResponseBody()).build()
                }
            }
        })
        val live = try {
            fetchWatchedCourses(items) { term, course -> client.refreshCourse(term, course, emptyList()) }
        } finally {
            client.close()
        }
        val result = compare(items, live, 2, partialTerms = true)
        assertEquals(setOf(fall.id), result.missingIDs)
        assertEquals(2L, result.items.first().lastCheckedAt)
        assertEquals(items.drop(1), result.items.drop(1))
        assertTrue(result.alerts.isEmpty())
    }

    @Test fun backgroundChecksRespectRemovalRecreationAndNotificationPreferences() {
        val missing = fall.copy(isMissing = true, lastCheckedAt = 10)
        val removed = spring.copy(lastCheckedAt = 10)
        val saved = listOf(missing, removed)
        val optedOut = fall.copy(notifyOnWaitlist = false)
        assertEquals(listOf(missing.copy(notifyOnWaitlist = false)), listOf(optedOut).withNewerChecks(saved))
        val recreated = fall.copy(addedAt = fall.addedAt + 1)
        assertEquals(listOf(recreated), listOf(recreated).withNewerChecks(saved))
        val newer = fall.copy(lastCheckedAt = 11)
        assertEquals(listOf(newer), listOf(newer).withNewerChecks(saved))
    }
}
