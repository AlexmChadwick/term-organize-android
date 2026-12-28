// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.DaySet
import app.termorganize.core.model.Meeting
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.schedule.ResolvedPlan
import app.termorganize.logic.schedule.ScheduleExportEvent
import app.termorganize.logic.schedule.ScheduleExporter
import app.termorganize.logic.schedule.calendarText
import app.termorganize.logic.schedule.events
import app.termorganize.logic.search.CatalogIndex
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleExportGuardTests {
    private val monday = DaySet(listOf(1))

    private fun section(crn: String, number: String, vararg meetings: Meeting, campus: String = "Boston", method: String? = "Traditional") =
        CourseSection(crn = crn, subject = "CS", number = number, campus = campus, instructionMethod = method, meetings = meetings.toList())

    private fun weekly(days: DaySet = monday, start: Int? = 600, end: Int? = 675, building: String? = null, room: String? = null) =
        Meeting(days, start, end, building = building, room = room, startDate = "2026-09-09", endDate = "2026-12-13")

    private fun index(vararg sections: CourseSection) =
        CatalogIndex.build(TermCatalog(term = Term("202710", "Fall 2026"), sections = sections.toList()))

    private fun plan(numbers: List<String>, crns: List<String>) = SchedulePlan(
        id = "P", name = "Plan", termCode = "202710",
        courses = numbers.map { PlanCourse(CourseKey("CS", it)) }, selectedCRNs = crns,
    )

    @Test fun leftoverAndUnlistedCrnsAreNeitherExportedNorCopied() {
        val catalog = index(section("11111", "3000", weekly()), section("22222", "3500", weekly()))
        // CS 3500 was removed from the plan, and 99999 is no longer in the catalog (a canceled section).
        val plan = plan(listOf("3000"), listOf("22222", "99999", "11111"))
        val (events, summary) = ScheduleExporter.events(plan, catalog)
        assertEquals(1, summary.classCount)
        assertEquals(listOf("p-11111-0@neuclasssearch"), events.map { it.uid })
        assertEquals(listOf("11111"), ResolvedPlan(plan, catalog).crnsForRegistration)
    }

    @Test fun registrationCrnsFollowPlanCourseOrderWithoutRepeats() {
        val catalog = index(section("11111", "3000", weekly()), section("11112", "3000", weekly()), section("22222", "3500", weekly()))
        val plan = plan(listOf("3500", "3000"), listOf("11112", "22222", "11111", "22222"))
        assertEquals(listOf("22222", "11112", "11111"), ResolvedPlan(plan, catalog).crnsForRegistration)
        assertTrue(ResolvedPlan(plan, null).crnsForRegistration.isEmpty())
    }

    @Test fun hybridSectionKeepsEachMeetingsOwnRoom() {
        val hybrid = section(
            "11111", "3000",
            weekly(DaySet(listOf(1)), building = "West Village H", room = "210"),
            weekly(DaySet(listOf(3)), building = "Snell Library", room = "033"),
            weekly(DaySet(listOf(4)), building = "Online"),
            weekly(DaySet(listOf(5))),
            method = "Hybrid",
        )
        val (events, _) = ScheduleExporter.events(plan(listOf("3000"), listOf("11111")), index(hybrid))
        assertEquals(listOf("West Village H 210", "Snell Library 033", "Online", null), events.map { it.location })
        assertEquals(4, events.map { it.uid }.toSet().size)
        assertEquals(3, Regex("\r\nLOCATION:").findAll(ScheduleExporter.calendarText(events, "P", 0L)).count())
    }

    @Test fun emptyTbaAndAsynchronousSchedulesHaveNoEvents() {
        val tba = section("11111", "3000", Meeting(startDate = "2026-09-09", endDate = "2026-12-13"))
        val online = section("22222", "3500", campus = "Online", method = "Online")
        val catalog = index(tba, online)
        assertTrue(ScheduleExporter.events(plan(emptyList(), emptyList()), catalog).first.isEmpty())
        val plan = plan(listOf("3000", "3500"), listOf("11111", "22222"))
        assertTrue(ScheduleExporter.events(plan, catalog).first.isEmpty())
        // They still have CRNs to register with.
        assertEquals(listOf("11111", "22222"), ResolvedPlan(plan, catalog).crnsForRegistration)
    }

    @Test fun impossibleTimesAreSkippedAndAnExamFallsBackToAllDay() {
        val odd = section(
            "11111", "3000",
            weekly(start = 675, end = 600),
            weekly(start = 600, end = 600),
            weekly(start = 1380, end = 1440),
            weekly(),
            Meeting(monday, 600, 540, kind = "Final Exam", startDate = "2026-12-15", endDate = "2026-12-15"),
        )
        val (events, summary) = ScheduleExporter.events(plan(listOf("3000"), listOf("11111")), index(odd))
        assertEquals(3, summary.skippedMeetings)
        assertEquals(1, summary.weeklyMeetings)
        assertNull(events.single { it.isFinalExam }.startMinute)
        assertFalse(ScheduleExporter.calendarText(events, "P", 0L).contains("T240000"))
    }

    @Test fun eveningClassOnTheLastDayStaysInsideUntilAcrossBothClockChanges() {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val newYork = ZoneId.of("America/New_York")
        // Fall ends in EST after starting in EDT; spring is the reverse. Both end on a Monday.
        for ((start, end, until) in listOf(
            Triple("2026-09-09", "2026-12-07", "20261208T045959Z"),
            Triple("2027-01-13", "2027-04-26", "20270427T035959Z"),
        )) {
            val evening = section("11111", "3000", Meeting(monday, 1200, 1290, startDate = start, endDate = end))
            val (events, _) = ScheduleExporter.events(plan(listOf("3000"), listOf("11111")), index(evening))
            val text = ScheduleExporter.calendarText(events, "P", 0L)
            assertTrue(text, text.contains("UNTIL=$until\r\n"))
            val limit = LocalDateTime.parse(until.removeSuffix("Z"), stamp).toInstant(ZoneOffset.UTC)
            val last = LocalDateTime.parse(end.replace("-", "") + "T200000", stamp)
            assertFalse(last.atZone(newYork).toInstant().isAfter(limit))
            assertTrue(last.plusWeeks(1).atZone(newYork).toInstant().isAfter(limit))
        }
    }

    @Test fun eventWithAnInvalidLastDayLeavesNoUnclosedBlock() {
        val good = ScheduleExportEvent("good", "Good", null, "", 2026, 9, 9, 600, 675, listOf(3), 2026, 12, 2)
        val text = ScheduleExporter.calendarText(listOf(good.copy(uid = "bad", lastMonth = 2, lastDay = 30), good), "P", 0L)
        assertEquals(1, Regex("BEGIN:VEVENT").findAll(text).count())
        assertEquals(1, Regex("END:VEVENT").findAll(text).count())
        assertFalse(text.contains("UID:bad"))
    }
}
