// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.DaySet
import app.termorganize.core.model.Meeting
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.DegreeMilestone
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanFeasibility
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.offering.OfferingHistory
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whole-plan feasibility, ported from `DegreePlanReorganizationTests` in the Swift suite.
 * Plans use the sample-student pattern: no real names or IDs, just a plan called "Plan".
 * The reorganization proposer tests stay in the Swift suite; Android has its own
 * `DegreePlanReordering` suggestions.
 */
class DegreePlanFeasibilityTests {
    /** June 2025, so Fall 2026 and later are still upcoming no matter when the suite runs. */
    private val now: Instant = Instant.ofEpochSecond(1_750_000_000)
    private val allTerms = listOf("202710", "202650", "202630", "202610", "202550", "202530", "202510")
    private val fall = listOf("202710", "202610", "202510")
    private val spring = listOf("202630", "202530")

    @Test fun aCourseMissingFromHistoryIsAPrediction() {
        val plan = plan(
            listOf(
                semester(PlanSeason.SPRING, 2027, listOf("CS 3386")),
                semester(PlanSeason.FALL, 2027, listOf("CS 4100")),
            ),
        )
        val report = DegreePlanFeasibility.assess(
            plan,
            history(mapOf("CS 3386" to fall, "CS 4100" to fall)),
            sections = { null },
            now = now,
        )
        val springReport = report.report(plan.terms[0].id)
        assertTrue(springReport?.isInfeasible == true)
        assertTrue(springReport?.isPredicted == true)
        assertTrue(springReport?.problems?.firstOrNull()?.text?.startsWith("Predicted: CS 3386") == true)
        assertEquals(listOf(plan.terms[0].courses[0].id), springReport?.coursesToMove)
        assertTrue(report.report(plan.terms[1].id)?.isInfeasible == false)

        val milestone = DegreeMilestone.After(plan.terms[1].id, plan.terms[1].shortName)
        assertEquals("Spring 2027 can\u2019t be taken as planned", report.blockedFinishLine(milestone, plan, now))
    }

    @Test fun aLoadedCatalogOverridesOfferingHistory() {
        val plan = plan(listOf(semester(PlanSeason.SPRING, 2027, listOf("CS 3386"))))
        // History says spring is typical. The loaded term has no section, so it isn't offered,
        // and the wording is not a prediction.
        val report = DegreePlanFeasibility.assess(
            plan,
            history(mapOf("CS 3386" to spring)),
            sections = { term ->
                if (term.season == PlanSeason.SPRING) {
                    DegreePlanFeasibility.TermSections(mapOf(key("CS 3386") to emptyList<CourseSection>()))
                } else {
                    null
                }
            },
            now = now,
        )
        val problem = report.terms.firstOrNull()?.problems?.firstOrNull()
        assertEquals(DegreePlanFeasibility.Kind.NotOffered(DegreePlanFeasibility.OfferingBasis.CATALOG), problem?.kind)
        assertTrue(problem?.isPrediction == false)
        assertEquals("CS 3386 isn\u2019t offered in Spring 2027", problem?.text)
    }

    @Test fun summerAUsesTheOpenCombinedSummerWhenItIsTheOnlyMatch() {
        val summer = semester(PlanSeason.SUMMER_A, 2027, listOf("CS 3000", "MATH 2331"))
        val combined = TermCatalog(
            term = Term("202750", "Summer 2027"),
            sections = listOf(
                section("1", "CS", "3000", listOf(1), 10.0, 11.0),
                section("2", "MATH", "2331", listOf(1), 10.0, 11.0),
            ),
        )
        val posted = listOf(Term("202744", "CPS"), Term("202640", "Summer 1 2026"), combined.term)
        val report = DegreePlanFeasibility.assess(
            plan(listOf(summer)), OfferingHistory.empty,
            sections = { term ->
                DegreePlanFeasibility.sectionsFor(term, posted, combined) { error("Already open") }
            },
            now = now,
        )
        assertEquals(DegreePlanFeasibility.Kind.TimeClash, report.terms.single().problems.single().kind)
    }

    @Test fun anExactPostedSummerSessionTakesPrecedenceEvenWhenItIsNotSaved() {
        val summer = semester(PlanSeason.SUMMER_A, 2027, listOf("CS 3000"))
        val combined = TermCatalog(term = Term("202750", "Summer 2027"))
        val exact = Term("202740", "Summer 1 2027")
        val posted = listOf(combined.term, exact)
        val lecture = section("1", "CS", "3000", listOf(1), 10.0, 11.0)
        val saved = DegreePlanFeasibility.sectionsFor(summer, posted, combined) { code ->
            assertEquals(exact.code, code)
            TermCatalog(term = exact, sections = listOf(lecture))
        }
        assertEquals(listOf(lecture), saved?.byCourse?.get(key("CS 3000")))
        assertNull(DegreePlanFeasibility.sectionsFor(summer, posted, combined) { null })
    }

    @Test fun overlappingSectionsMakeTheTermInfeasible() {
        val plan = plan(
            listOf(
                semester(PlanSeason.SPRING, 2027, listOf("CS 3000", "MATH 2331")),
                semester(PlanSeason.FALL, 2027, listOf("CS 4100")),
            ),
        )
        val sections = DegreePlanFeasibility.TermSections(
            mapOf(
                key("CS 3000") to listOf(section("1", "CS", "3000", days = listOf(1), start = 10.0, end = 11.0)),
                key("MATH 2331") to listOf(section("2", "MATH", "2331", days = listOf(1), start = 10.0, end = 11.0)),
            ),
        )
        val report = DegreePlanFeasibility.assess(
            plan,
            history(emptyMap()),
            sections = { term -> if (term.season == PlanSeason.SPRING) sections else null },
            now = now,
        )
        val springReport = report.report(plan.terms[0].id)
        assertTrue(springReport?.isInfeasible == true)
        assertTrue(springReport?.problems?.any { it.kind == DegreePlanFeasibility.Kind.TimeClash } == true)
        assertEquals(
            "No conflict-free schedule: CS 3000 overlaps MATH 2331",
            springReport?.problems?.firstOrNull { it.kind == DegreePlanFeasibility.Kind.TimeClash }?.text,
        )
        // The first course in plan order is the one to move.
        assertEquals(listOf(plan.terms[0].courses[0].id), springReport?.coursesToMove)
    }

    @Test fun aWorkingSectionPreventsAClashInEitherOrder() {
        val term = semester(PlanSeason.SPRING, 2027, listOf("CS 3000", "MATH 2331"))
        val monday = section("1", "CS", "3000", listOf(1), 10.0, 11.0)
        val tuesday = section("2", "CS", "3000", listOf(2), 10.0, 11.0)
        val math = section("3", "MATH", "2331", listOf(1), 10.0, 11.0)
        for (choices in listOf(listOf(monday, tuesday), listOf(tuesday, monday))) {
            val sections = DegreePlanFeasibility.TermSections(
                mapOf(key("CS 3000") to choices, key("MATH 2331") to listOf(math, math.copy(crn = "4"))),
            )
            val report = DegreePlanFeasibility.assess(plan(listOf(term)), history(emptyMap()), { sections }, now)
            assertTrue(report.terms.single().problems.isEmpty())
            assertTrue(report.terms.single().coursesToMove.isEmpty())
        }
    }

    @Test fun aLargeOverlappingTermUsesOneBudgetAcrossCandidatesAndSemesters() {
        val repeated = semester(PlanSeason.SPRING, 2027, List(26) { "CS 3000" })
        val next = semester(PlanSeason.FALL, 2027, listOf("CS 3000", "CS 3000"))
        val monday = section("1", "CS", "3000", listOf(1), 10.0, 11.0)
        val sections = DegreePlanFeasibility.TermSections(mapOf(key("CS 3000") to listOf(monday)))
        val report = DegreePlanFeasibility.assess(
            plan(listOf(repeated, next)), OfferingHistory.empty, { sections }, now, searchLimit = 100,
        )

        val first = report.terms.first()
        assertEquals(DegreePlanFeasibility.Kind.TimeClash, first.problems.single().kind)
        assertEquals("No conflict-free schedule", first.problems.single().text)
        assertTrue(first.coursesToMove.isEmpty())
        // The second term starts with an exhausted budget, so even the clash is unproven.
        assertTrue(report.terms.last().problems.isEmpty())

        // Running out of section checks must not suppress independent offering warnings.
        val missing = DegreePlanFeasibility.TermSections(emptyMap())
        val both = plan(listOf(repeated, next))
        val warnings = DegreePlanFeasibility.assess(
            both, OfferingHistory.empty, { if (it == repeated) sections else missing }, now, searchLimit = 100,
        )
        assertEquals("2 semesters can’t be taken as planned", warnings.warningLine(null, both, now))
        assertEquals(next.courses.map { it.id }, warnings.terms.last().coursesToMove)
    }

    @Test fun anUnfinishedRemovalSearchCannotJustifyMovingACourse() {
        val term = semester(PlanSeason.SPRING, 2027, listOf("CS 3000", "CS 3001", "CS 3002", "CS 3003"))
        val sections = DegreePlanFeasibility.TermSections(
            term.courses.mapIndexed { index, course ->
                val key = requireNotNull(course.key)
                key to listOf(section(index.toString(), key.subject, key.number, listOf(1 + index / 2), 10.0, 11.0))
            }.toMap(),
        )
        fun assess(limit: Int) = DegreePlanFeasibility.assess(
            plan(listOf(term)), OfferingHistory.empty, { sections }, now, searchLimit = limit,
        ).terms.single()

        // The Monday pair proves a clash. Dropping the first course still leaves a Tuesday clash.
        val unfinished = assess(5)
        assertEquals("No conflict-free schedule", unfinished.problems.single().text)
        assertTrue(unfinished.coursesToMove.isEmpty())
        assertEquals(listOf(term.courses[0].id, term.courses[2].id), assess(100).coursesToMove)
    }

    @Test fun sectionsOnDifferentDaysAreFeasible() {
        val plan = plan(listOf(semester(PlanSeason.SPRING, 2027, listOf("CS 3000", "MATH 2331"))))
        val sections = DegreePlanFeasibility.TermSections(
            mapOf(
                key("CS 3000") to listOf(section("1", "CS", "3000", days = listOf(1), start = 10.0, end = 11.0)),
                key("MATH 2331") to listOf(section("2", "MATH", "2331", days = listOf(2), start = 10.0, end = 11.0)),
            ),
        )
        val report = DegreePlanFeasibility.assess(
            plan,
            history(emptyMap()),
            sections = { sections },
            now = now,
        )
        assertTrue(report.infeasibleTerms.isEmpty())
    }

    @Test fun aSemesterAfterTheFinishDoesNotBlockTheOnTrackLine() {
        val plan = plan(
            listOf(
                semester(PlanSeason.SPRING, 2027, listOf("CS 4100")),
                semester(PlanSeason.FALL, 2027, listOf("CS 3500")),
            ),
        )
        val report = DegreePlanFeasibility.assess(
            plan,
            history(mapOf("CS 3500" to spring, "CS 4100" to (spring + fall))),
            sections = { null },
            now = now,
        )
        val milestone = DegreeMilestone.After(plan.terms[0].id, plan.terms[0].shortName)
        assertTrue(report.report(plan.terms[1].id)?.isInfeasible == true)
        assertNull(report.blockedFinishLine(milestone, plan, now))
    }

    @Test fun aCoopTermOverTheClassCapIsInfeasible() {
        val term = DegreePlanTerm(
            season = PlanSeason.SPRING,
            year = 2027,
            courses = listOf(
                planned("COOP 3946", 0.0, title = "Co-op Work Experience"),
                planned("CS 4100"),
                planned("CS 3386"),
            ),
        )
        val plan = plan(listOf(term))
        val report = DegreePlanFeasibility.assess(
            plan,
            history(mapOf("CS 4100" to spring, "CS 3386" to spring)),
            sections = { null },
            now = now,
        )
        assertTrue(report.terms.firstOrNull()?.problems?.any { it.kind == DegreePlanFeasibility.Kind.CoopLoad } == true)
        assertEquals(listOf(term.courses[2].id), report.terms.firstOrNull()?.coursesToMove)
    }

    @Test fun aSeasonTheHistoryCannotSpeakToIsNotUnoffered() {
        // No checked winter term means the history stays quiet, not a prediction.
        val plan = plan(listOf(semester(PlanSeason.WINTER, 2027, listOf("CS 3386"))))
        val report = DegreePlanFeasibility.assess(
            plan,
            history(mapOf("CS 3386" to fall)),
            sections = { null },
            now = now,
        )
        assertTrue(report.terms.firstOrNull()?.isInfeasible == false)
    }

    @Test fun warningLineNamesUpcomingSemestersWhenThereIsNoFinish() {
        val plan = plan(
            listOf(
                semester(PlanSeason.SPRING, 2027, listOf("CS 3386")),
                semester(PlanSeason.FALL, 2027, listOf("CS 4100")),
            ),
        )
        val report = DegreePlanFeasibility.assess(
            plan,
            history(mapOf("CS 3386" to fall, "CS 4100" to fall)),
            sections = { null },
            now = now,
        )
        assertEquals("Spring 2027 can\u2019t be taken as planned", report.warningLine(null, plan, now))
        val milestone = DegreeMilestone.After(plan.terms[1].id, plan.terms[1].shortName)
        assertEquals("Spring 2027 can\u2019t be taken as planned", report.warningLine(milestone, plan, now))
        assertNull(report.warningLine(DegreeMilestone.Completed, plan, now))
    }

    // Fixtures

    private fun planned(code: String, credits: Double = 4.0, title: String? = null): DegreePlanCourse =
        DegreePlanCourse.of(key(code), title ?: code, credits)

    private fun semester(season: PlanSeason, year: Int, codes: List<String>, credits: Double = 4.0): DegreePlanTerm =
        DegreePlanTerm(season = season, year = year, courses = codes.map { planned(it, credits) })

    private fun plan(terms: List<DegreePlanTerm>): DegreePlan = DegreePlan(name = "Plan", terms = terms).sorted()

    private fun history(offered: Map<String, List<String>>): OfferingHistory =
        OfferingHistory(
            checkedTerms = allTerms,
            offered = offered.mapKeys { key(it.key) }.mapValues { it.value.toSet() },
            checkedKeys = offered.keys.map(::key).toSet(),
        )

    /** A section meeting on [days] (0 = Sunday) from [start] to [end] hours. */
    private fun section(crn: String, subject: String, number: String, days: List<Int>, start: Double, end: Double): CourseSection {
        val meeting = Meeting(
            days = DaySet(days),
            start = (start * 60).toInt(),
            end = (end * 60).toInt(),
            buildingCode = "WVH",
            building = "West Village H",
            room = "210",
            campusCode = "BOS",
            kind = "Class",
            startDate = "2027-01-11",
            endDate = "2027-04-28",
        )
        return CourseSection(
            crn = crn,
            subject = subject,
            number = number,
            title = "$subject $number",
            sectionNumber = "01",
            partOfTerm = "1",
            seatCapacity = 40,
            seatsRemaining = 10,
            enrollment = 30,
            waitlistCapacity = 0,
            waitlistCount = 0,
            waitlistRemaining = 0,
            classType = "Lecture",
            honors = false,
            campus = "Boston",
            instructionMethod = "Traditional",
            meetings = listOf(meeting),
            instructors = emptyList(),
            crossListCRNs = emptyList(),
            attributes = emptyList(),
        )
    }

    private fun key(code: String): CourseKey = CourseKey.parse(code) ?: error("bad course code $code")
}
