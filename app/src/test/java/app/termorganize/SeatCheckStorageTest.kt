// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserBackup
import app.termorganize.data.UserRow
import app.termorganize.logic.degree.AppPreferences
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.WatchItem
import app.termorganize.work.checkWatchedSeats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SeatCheckStorageTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val database = AppDatabase.create(app)
    private val key = CourseKey("TEST", "1001")
    private val watched = UserData(
        watchlist = listOf(WatchItem("202710", "00123", key, "Lab", "01", 1, 0, 0, 30)),
    )
    private var requests = 0
    private var duringRequest: suspend () -> Unit = {}
    private val banner = BannerProvider {
        object : FakeBannerClient() {
            override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>): List<CourseSection> {
                requests++
                duringRequest()
                return listOf(CourseSection("00123", key.subject, key.number, seatsRemaining = 4, seatCapacity = 30))
            }
        }
    }

    @After fun closeDatabase() = database.close()

    private fun stored() = runBlocking(Dispatchers.IO) { database.userDao().get()!!.json }
    private fun check(json: String): ListenableWorker.Result = runBlocking(Dispatchers.IO) {
        database.userDao().upsert(UserRow(json = json))
        checkWatchedSeats(app, banner)
    }
    private fun alerts() = shadowOf(app.getSystemService(NotificationManager::class.java)).size()

    @Test fun seatsAreSavedAndAlerted() {
        assertEquals(ListenableWorker.Result.success(), check(UserBackup.encode(watched)))
        assertEquals(1, requests)
        assertEquals(4, UserBackup.decode(stored()).watchlist.single().lastSeatsRemaining)
        assertEquals(1, alerts())
    }

    @Test fun damagedDocumentsAreNeitherCheckedNorRewritten() {
        val json = UserBackup.encode(watched)
        val preferences = Regex(""""preferences": \{[^}]*\}""")
        val season = """"degreePlans": [{"name":"Plan","terms":[{"season":"FUTURE","year":2027}]}]"""
        val nullConstraint = """"plans": [{"name":"P","termCode":"202710","preferences":{"blockedTimes":null}}]"""
        for (damaged in listOf(
            json.replace(preferences, """"preferences": false"""),
            json.replace(""""backgroundRefreshEnabled": true""", """"backgroundRefreshEnabled": "bad""""),
            json.replace(""""degreePlans": []""", season),
            json.replace(""""plans": []""", nullConstraint),
        )) {
            assertNotEquals(json, damaged)
            assertEquals(ListenableWorker.Result.success(), check(damaged))
            assertEquals(damaged, stored())
        }
        assertEquals(0, requests)
        assertEquals(0, alerts())
    }

    @Test fun importDuringACheckIsNotUndone() {
        val imported = UserBackup.encode(UserData(searchHistory = listOf("imported")))
        duringRequest = { database.userDao().upsert(UserRow(json = imported)) }
        assertEquals(ListenableWorker.Result.retry(), check(UserBackup.encode(watched)))
        assertEquals(1, requests)
        assertEquals(imported, stored())
        assertEquals(0, alerts())
    }

    @Test fun disabledRefreshMakesNoRequests() {
        check(UserBackup.encode(watched.copy(preferences = AppPreferences(backgroundRefreshEnabled = false))))
        assertEquals(0, requests)
    }
}
