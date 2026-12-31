// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.smoke

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.appBannerProvider
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.DaySet
import app.termorganize.core.model.Meeting
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.data.CatalogStore
import app.termorganize.logic.schedule.GeneratedSchedule
import app.termorganize.logic.schedule.ScheduleGenerationResult
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ReleaseSmokeTest {
    @Test fun offlineReleaseJourney() {
        assertThrows(IllegalStateException::class.java) { appBannerProvider().create() }
        val model = AppModel(ApplicationProvider.getApplicationContext())
        runReleaseSmoke(model, runOnMain = { it() }, idleMain = { shadowOf(Looper.getMainLooper()).idle() })
    }

    @Test fun catalogWaitsForBothBundledTermsAfterInitialAdoption() {
        val terms = CatalogStore.bundledTermCodes.map { Term(it, "Term $it") }
        val current = terms.maxBy { it.code }
        val index = CatalogIndex.build(TermCatalog(term = current))

        assertFalse(catalogReady(null, "", terms))
        assertFalse(catalogReady(index, "Loading", terms))
        assertFalse(catalogReady(index, "", listOf(current)))
        assertFalse(catalogReady(index, "", listOf(current, Term("999999", "Other"))))
        assertTrue(catalogReady(index, "", terms))
    }

    private val candidate = CourseSection(
        "10001", "TEST", "1000",
        meetings = listOf(Meeting(DaySet.MONDAY, 540, 600, startDate = "2027-01-11", endDate = "2027-04-19")),
    )

    private fun select(vararg schedules: GeneratedSchedule) =
        sectionToPin(candidate.courseKey, ScheduleGenerationResult(schedules.toList(), totalFound = schedules.size))

    @Test fun rejectsGeneratedScheduleWithoutSections() {
        assertThrows(AssertionError::class.java) { select(GeneratedSchedule.measured(emptyList())) }
    }

    @Test fun rejectsGeneratedScheduleForAnotherCourse() {
        val other = candidate.copy(number = "2000")
        assertThrows(AssertionError::class.java) { select(GeneratedSchedule.measured(listOf(other))) }
    }

    @Test fun rejectsGeneratedCrnsThatDisagreeWithSections() {
        val schedule = GeneratedSchedule.measured(listOf(candidate))
        assertThrows(AssertionError::class.java) { select(schedule.copy(crns = listOf("10002"))) }
    }

    @Test fun pinsADatedGeneratedSectionEvenWhenItDiffersFromTheCatalogCandidate() {
        val noDates = candidate.copy(meetings = listOf(Meeting(DaySet.MONDAY, 540, 600)))
        val undated = GeneratedSchedule.measured(listOf(noDates))
        val dated = candidate.copy(crn = "10002")
        assertEquals(dated, select(undated, GeneratedSchedule.measured(listOf(dated))))
        assertThrows(AssertionError::class.java) { select(undated) }
    }

    @Test fun weeklyEventRequiresAllFieldsInTheSameCompleteEvent() {
        val lines = listOf(
            "BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:plan-12345-0@example.org",
            "DTSTART:20270112T140000Z", "DTEND:20270112T150000Z", "RRULE:FREQ=WEEKLY",
            "SUMMARY:TEST 1\r\n 000 Lecture", "END:VEVENT", "END:VCALENDAR",
        )
        fun checkEvent(fields: List<String>) =
            assertWeeklyEvent(fields.joinToString("\r\n"), "PLAN", "12345", "TEST 1000")

        checkEvent(lines)
        for (line in lines) {
            assertThrows(line, AssertionError::class.java) { checkEvent(lines - line) }
        }
        assertThrows(AssertionError::class.java) {
            checkEvent(lines.take(3) + listOf("END:VEVENT", "BEGIN:VEVENT") + lines.drop(3))
        }
    }
}
