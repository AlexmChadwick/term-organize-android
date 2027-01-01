// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker.Result
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserRow
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.watchlist.newWatchItem
import app.termorganize.work.runSeatCheck
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class SeatWorkerTest {
    private val section = CourseSection("12345", "CS", "3000", seatCapacity = 20)
    private val watch = newWatchItem(section, "Test course", "202710")
    private val other = newWatchItem(section.copy(crn = "23456", number = "3001"), "Other", "202710")
    private val plan = SchedulePlan(name = "Edited while checking", termCode = "202710")

    @Test fun optOutStopsRemainingRequestsAndTheNextRun() {
        val initial = UserData(watchlist = listOf(watch, other))
        val edited = initial.copy(preferences = initial.preferences.copy(backgroundRefreshEnabled = false))
        assertEquals(edited, editDuringRequest(initial, edited, checkAgain = true))
    }

    @Test fun removingTheWatchSuppressesNotificationAndTheNextRun() {
        val edited = UserData(plans = listOf(plan))
        assertEquals(edited, editDuringRequest(UserData(watchlist = listOf(watch)), edited, checkAgain = true))
    }

    @Test fun readdingTheSameSectionDoesNotReuseTheOldResponse() {
        val edited = UserData(watchlist = listOf(watch.copy(addedAt = watch.addedAt + 1)))
        assertEquals(edited, editDuringRequest(UserData(watchlist = listOf(watch)), edited))
    }

    @Test fun onlySurvivingWatchesMergeIntoTheEditedPlan() {
        val initial = UserData(watchlist = listOf(watch, other))
        val added = watch.copy(crn = "34567")
        val edited = initial.copy(plans = listOf(plan), watchlist = listOf(added, watch.copy(notifyOnWaitlist = false)))
        val saved = editDuringRequest(initial, edited, expectedAlerts = 1)
        assertEquals(edited.plans, saved.plans)
        assertEquals(added, saved.watchlist.first())
        val checked = saved.watchlist.last()
        assertEquals(2, saved.watchlist.size)
        assertEquals(watch.id, checked.id)
        assertEquals(false, checked.notifyOnWaitlist)
        assertEquals(1, checked.lastSeatsRemaining)
        assertTrue(checked.lastNotifiedAt != null)
    }

    private fun editDuringRequest(
        initial: UserData,
        edited: UserData,
        checkAgain: Boolean = false,
        expectedAlerts: Int = 0,
    ): UserData = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        val dao = database.userDao()
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val requests = mutableListOf<CourseKey>()
        val alerts = mutableListOf<String>()
        val banner = BannerProvider {
            object : FakeBannerClient() {
                override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>): List<CourseSection> {
                    requests += key
                    started.complete(Unit)
                    resume.await()
                    return listOf(section.copy(seatsRemaining = 1), section.copy(crn = "34567", seatsRemaining = 1))
                }
            }
        }
        suspend fun check() = runSeatCheck(database, banner) { _, body -> alerts += body }
        try {
            withTimeout(15_000) {
                dao.upsert(UserRow(json = UserJson.encode(initial)))
                val running = async { check() }
                started.await()
                dao.upsert(UserRow(json = UserJson.encode(edited)))
                resume.complete(Unit)
                assertEquals(Result.success(), running.await())
                if (checkAgain) assertEquals(Result.success(), check())
                assertEquals(listOf(section.courseKey), requests)
                assertEquals(expectedAlerts, alerts.size)
                UserJson.decode(dao.get()!!.json)
            }
        } finally {
            database.close()
        }
    }
}
