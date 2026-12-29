// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Requisite
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.core.model.VariableCredits
import app.termorganize.logic.degree.CatalogProgram
import app.termorganize.logic.degree.CatalogYear
import app.termorganize.logic.degree.CourseDegreePlanStanding
import app.termorganize.logic.degree.CourseOption
import app.termorganize.logic.degree.CreditSync
import app.termorganize.logic.degree.DegreeAudit
import app.termorganize.logic.degree.DegreeCourseRepeats
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanAnalysis
import app.termorganize.logic.degree.DegreePlanAnalysis.PrerequisiteStatus
import app.termorganize.logic.degree.DegreePlanAutofill
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanEditing
import app.termorganize.logic.degree.DegreePlanFormat
import app.termorganize.logic.degree.DegreePlanReordering
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.PrerequisiteLookup
import app.termorganize.logic.degree.ProgramRequirements
import app.termorganize.logic.degree.RequirementGroup
import app.termorganize.logic.degree.RequirementRule
import app.termorganize.logic.degree.RequirementSection
import app.termorganize.logic.degree.RequirementSubstitution
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.degree.SubstitutionChange
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserDataStore
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.offering.OfferingHistory
import app.termorganize.logic.search.CatalogIndex
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zero-credit attempts from entry through refresh, prerequisites, scheduling, copying and warnings. */
class ZeroCreditAttemptTests {
    private val cs3000 = CourseKey("CS", "3000")
    private val cs4000 = CourseKey("CS", "4000")
    private val cs5800 = CourseKey("CS", "5800")
    private val now = Instant.parse("2026-12-01T17:00:00Z")
    private val spring = Term("202730", "Spring 2027 Semester")
    private val variable = Course("CS", "3000", "Algorithms", minCredits = 1.0, maxCredits = 4.0, creditHours = 4.0, detailsLoaded = true)
    private val fixed = variable.copy(minCredits = 4.0)

    // Entry, editing and refresh

    @Test fun zeroBlankAndPositiveHoursAreDifferentAnswers() {
        assertEquals(0.0, DegreePlanAnalysis.draftCredits("0", variable)!!, 0.0)
        assertEquals(0.0, DegreePlanAnalysis.draftCredits("0", null)!!, 0.0)
        assertEquals(4.0, DegreePlanAnalysis.draftCredits("", variable)!!, 0.0)
        assertEquals(4.0, DegreePlanAnalysis.draftCredits(null, variable)!!, 0.0)
        assertEquals(4.0, DegreePlanAnalysis.draftCredits(null, null)!!, 0.0)
        assertEquals(1.0, DegreePlanAnalysis.draftCredits(null, fixed.copy(minCredits = 1.0, maxCredits = 1.0))!!, 0.0)
        assertEquals(2.0, DegreePlanAnalysis.draftCredits(" 2 ", variable)!!, 0.0)
        assertNull("blank is not zero", DegreePlanAnalysis.draftCredits(" ", null))
        for (bad in listOf("-1", "NaN", "Infinity", "four", "9", "0.5", "2.5")) assertNull(bad, DegreePlanAnalysis.draftCredits(bad, variable))
        assertEquals("only variable credit has a range", 2.5, DegreePlanAnalysis.draftCredits("2.5", null)!!, 0.0)
    }

    @Test fun theHoursHintNamesTheChoicesTheFormAccepts() {
        fun hint(low: Double, high: Double, usual: Double? = null) =
            DegreePlanAnalysis.draftCreditsHint(variable.copy(minCredits = low, maxCredits = high, creditHours = usual))
        assertEquals("0, or 1 to 4 whole hours. Blank uses 4.", hint(1.0, 4.0, 4.0))
        assertEquals("0 to 4 whole hours. Blank uses 0.", hint(0.0, 4.0))
        assertEquals("0, or 1 hour. Blank uses 1.", hint(0.5, 1.0))
        assertEquals("Blank uses 4.", hint(4.0, 4.0))
        assertEquals("Enter hours as a number, zero or more. Blank uses 4.", DegreePlanAnalysis.draftCreditsHint(fixed, unusable = true))
        assertEquals("Enter hours as a number, zero or more.", DegreePlanAnalysis.draftCreditsHint(null, unusable = true))
        assertNull(DegreePlanAnalysis.draftCreditsHint(null))
    }

    @Test fun creditStepsReachZeroOnlyWhereItIsAllowed() {
        assertEquals(0.0, VariableCredits.stepDown(1.0, 1.0, 4.0, allowsZero = true), 0.0)
        assertEquals(1.0, VariableCredits.stepDown(1.0, 1.0, 4.0), 0.0)
        assertEquals(2.0, VariableCredits.stepDown(3.0, 2.0, 4.0, allowsZero = true), 0.0)
        assertEquals(0.0, VariableCredits.stepDown(2.0, 2.0, 4.0, allowsZero = true), 0.0)
        assertEquals(0.0, VariableCredits.stepDown(0.0, 1.0, 4.0, allowsZero = true), 0.0)
        assertEquals(2.0, VariableCredits.stepUp(0.0, 2.0, 4.0), 0.0)
        assertEquals(4.0, VariableCredits.stepUp(4.0, 1.0, 4.0), 0.0)
    }

    @Test fun enteredHoursSurviveSavingRefreshAndAudit() {
        for ((text, expected) in listOf("0" to 0.0, "" to 4.0, "2" to 2.0, "4" to 4.0)) {
            val hours = DegreePlanAnalysis.draftCredits(text, variable)!!
            val row = DegreePlanAnalysis.courseFromDraft("CS 3000", "", hours, variable)
            assertEquals(text, expected, row.credits, 0.0)
            assertTrue(row.isVariableCredit)
            val saved = UserData(degreePlans = listOf(planned(row)))
            val refreshed = CreditSync.clampSaved(UserJson.decode(UserJson.encode(saved)), termCatalog(variable))
            val plan = refreshed.degreePlans.single()
            assertEquals(text, expected, plan.terms.single().courses.single().credits, 0.0)
            val status = DegreeAudit.run(plan, requires(cs3000)).result("rule")!!.status
            assertEquals(text, if (expected == 0.0) DegreeAudit.Status.MISSING else DegreeAudit.Status.PLANNED, status)
        }
    }

    @Test fun refreshKeepsZeroWhenTheRangeChangesOrDisappears() {
        val row = DegreePlanCourse.of(cs3000, "Algorithms", 0.0, creditLow = 1.0, creditHigh = 4.0)
        val schedule = SchedulePlan(
            name = "Spring", termCode = spring.code,
            courses = listOf(PlanCourse(cs3000, credits = 0.0, creditLow = 1.0, creditHigh = 4.0), PlanCourse(cs3000)),
        )
        val data = UserData(plans = listOf(schedule), degreePlans = listOf(planned(row)))
        for (listed in listOf(variable.copy(minCredits = 2.0), fixed)) {
            val refreshed = CreditSync.clampSaved(data, termCatalog(listed))
            assertEquals(0.0, refreshed.degreePlans.single().terms.single().courses.single().credits, 0.0)
            assertEquals(0.0, refreshed.plans.single().courses[0].credits!!, 0.0)
        }
        // A missing schedule choice still becomes the catalog default.
        assertEquals(4.0, CreditSync.clampSaved(data, termCatalog(variable)).plans.single().courses[1].credits!!, 0.0)
    }

    @Test fun editingToAndFromZeroReachesOnlyTheMatchingRow() {
        val attempt = DegreePlanCourse.of(cs3000, "Algorithms", 0.0, id = "zero", creditLow = 1.0, creditHigh = 4.0)
        val retake = attempt.copy(id = "retake", credits = 4.0)
        fun choice(hours: Double) = PlanCourse(cs3000, credits = hours, creditLow = 1.0, creditHigh = 4.0)
        fun data(vararg rows: PlanCourse) = UserData(
            plans = listOf(SchedulePlan(id = "s", name = "Spring", termCode = spring.code, courses = rows.toList())),
            degreePlans = listOf(planned(attempt, retake).copy(id = "d")),
        )
        fun degree(data: UserData) = data.degreePlans.single().terms.single().courses.map { it.credits }
        fun schedule(data: UserData) = data.plans.single().courses.map { it.credits }

        val single = CreditSync.setScheduleCredits(data(choice(4.0)), "s", 0, 3.0)
        assertEquals(listOf(0.0, 3.0), degree(single))

        val both = CreditSync.setDegreeCredits(data(choice(4.0), choice(0.0)), "d", "zero", 2.0)
        assertEquals(listOf(2.0, 4.0), degree(both))
        assertEquals(listOf(4.0, 2.0), schedule(both))

        val dropped = CreditSync.setDegreeCredits(data(choice(4.0)), "d", "retake", 0.0)
        assertEquals(listOf(0.0, 0.0), degree(dropped))
        assertEquals(listOf(0.0), schedule(dropped))
    }

    // Prerequisites, standing and moves

    @Test fun aZeroCreditAttemptDoesNotMeetAPrerequisiteUntilTheRetake() {
        val index = CatalogIndex.build(termCatalog(fixed, Course("CS", "4000", "Later", minCredits = 4.0, maxCredits = 4.0, prereqs = Requisite.course(cs3000), detailsLoaded = true)))
        fun status(plan: DegreePlan, term: Int) = DegreePlanAnalysis.prerequisiteStatus(cs4000, term, plan, index)
        for (key in listOf(cs3000, cs5800)) {
            val plan = DegreePlan(
                name = "Plan",
                completed = listOf(row(key, 0.0)),
                terms = listOf(
                    DegreePlanTerm(season = PlanSeason.SPRING, year = 2027, courses = listOf(row(cs4000, 4.0), row(key, 4.0))),
                    DegreePlanTerm(season = PlanSeason.FALL, year = 2027, courses = listOf(row(cs4000, 4.0))),
                ),
            ).declareEquivalence(cs5800, cs3000)
            assertEquals(PrerequisiteStatus.Missing("CS 3000"), status(plan, 0))
            assertEquals(PrerequisiteStatus.Met, status(plan, 1))
            assertEquals("history is unchanged", setOf(key), plan.completedKeys)
            val alsoZero = plan.copy(terms = plan.terms.map { it.copy(courses = it.courses.map { c -> c.copy(credits = 0.0) }) })
            assertTrue(status(alsoZero, 1).isMissing)
        }
    }

    @Test fun coursesOfferedForZeroCreditAndCoopsStillMeetPrerequisites() {
        val lab = CourseKey("CHEM", "1103")
        val coop = CourseKey("COOP", "3945")
        val listedLab = Course("CHEM", "1103", "Recitation", detailsLoaded = true)
        val plan = DegreePlan(name = "Plan", completed = listOf(row(lab, 0.0), row(coop, 0.0)))
        val index = CatalogIndex.build(termCatalog(listedLab))
        fun status(key: CourseKey, index: CatalogIndex?, zero: (CourseKey) -> Boolean = { false }) =
            DegreePlanAnalysis.prerequisiteStatus(
                cs4000, 0, plan, index,
                { app.termorganize.logic.degree.RequisiteAnswer.Known(Requisite.course(key)) },
                offeredForZero = zero,
            )
        assertEquals(PrerequisiteStatus.Met, status(lab, index))
        assertEquals(PrerequisiteStatus.Met, status(coop, null))
        assertTrue(status(lab, null).isMissing)
        assertEquals(PrerequisiteStatus.Met, status(lab, null) { it == lab })
        assertTrue(CourseInfo(lab, "Recitation", 0.0, 0.0, sourceTerm = "202710").isOfferedForZeroCredit)
        assertFalse(CourseInfo(lab, "Recitation", sourceTerm = "202710").isOfferedForZeroCredit)
        assertFalse("a stub with no hours is unknown", Course("CHEM", "1103", "Recitation").isOfferedForZeroCredit)
    }

    @Test fun standingFollowsTheCreditedAttempt() {
        fun standing(plan: DegreePlan, key: CourseKey) =
            UserDataStore(UserData(degreePlans = listOf(plan))).courseDegreePlanStanding(key)?.kind
        for (key in listOf(cs3000, cs5800)) {
            val via = key.takeIf { it != cs3000 }
            val attempt = DegreePlan(name = "Plan", isPrimary = true, completed = listOf(row(key, 0.0))).declareEquivalence(cs5800, cs3000)
            assertNull(standing(attempt, cs3000))
            val retake = attempt.copy(terms = planned(row(key, 4.0)).terms)
            assertEquals(CourseDegreePlanStanding.Kind.Planned("Spring 2027", via), standing(retake, cs3000))
            val earned = attempt.copy(completed = attempt.completed + row(key, 4.0))
            assertEquals(CourseDegreePlanStanding.Kind.Completed(via), standing(earned, cs3000))
        }
    }

    @Test fun reorderingDoesNotRelyOnAZeroCreditAttempt() {
        val cs4100 = CourseKey("CS", "4100")
        fun suggestions(credits: Double, zero: (CourseKey) -> Boolean = { false }) = DegreePlanReordering.suggestions(
            DegreePlan(
                name = "Plan",
                completed = listOf(row(cs3000, credits)),
                terms = listOf(
                    DegreePlanTerm(id = "spring", season = PlanSeason.SPRING, year = 2027, courses = listOf(row(cs4100, 4.0))),
                    DegreePlanTerm(id = "fall", season = PlanSeason.FALL, year = 2027),
                ),
            ),
            "spring", listOf(cs4100),
            OfferingHistory(checkedTerms = listOf("202710", "202610"), offered = mapOf(cs4100 to setOf("202710", "202610"))),
            { PrerequisiteLookup.Needs(Requisite.course(cs3000)) },
            offeredForZero = zero,
        )
        assertTrue(suggestions(0.0).isEmpty())
        assertTrue(suggestions(4.0).isNotEmpty())
        assertTrue(suggestions(0.0) { it == cs3000 }.isNotEmpty())
    }

    // Schedule to degree plan

    @Test fun aScheduledRetakeIsKeptBesideTheZeroCreditAttempt() {
        val index = CatalogIndex.build(termCatalog(fixed))
        for (crn in listOf(null, "31234")) {
            val source = DegreePlan(name = "Plan", isPrimary = true, completed = listOf(row(cs3000, 0.0).copy(crn = crn)))
            val draft = draft(source, listOf(PlanCourse(cs3000, crn = crn)), index)
            assertEquals(listOf(cs3000 to 0.0), draft.completed.map { it.key to it.credits })
            val retake = draft.terms.single().courses.single()
            assertEquals(cs3000, retake.key)
            assertEquals(4.0, retake.credits, 0.0)
            assertEquals(crn, retake.crn)
            assertNotEquals(draft.completed.single().id, retake.id)
            val audit = DegreeAudit.run(draft, requires(cs3000))
            assertEquals(4.0, audit.plannedHours, 0.0)
            assertEquals(DegreeAudit.Status.PLANNED, audit.result("rule")!!.status)
            assertEquals(retake.id, audit.result("rule")!!.used.single().rowId)

            val earned = draft(source.copy(completed = listOf(row(cs3000, 4.0).copy(crn = crn))), listOf(PlanCourse(cs3000, crn = crn)), index)
            assertTrue("earned credit still absorbs the row", earned.terms.single().courses.isEmpty())
        }
    }

    @Test fun aScheduledRetakeDoesNotOverwriteAnAttemptInTheSameSemester() {
        val index = CatalogIndex.build(termCatalog(variable))
        fun choice(hours: Double) = PlanCourse(cs3000, credits = hours, creditLow = 1.0, creditHigh = 4.0)
        fun hours(rows: List<Double>, vararg scheduled: Double) =
            draft(planned(*rows.map { row(cs3000, it) }.toTypedArray()), scheduled.map(::choice), index)
                .terms.single().courses.map { it.credits }
        assertEquals(listOf(0.0, 3.0), hours(listOf(0.0), 3.0))
        assertEquals(listOf(0.0, 3.0), hours(listOf(0.0, 4.0), 3.0))
        assertEquals(listOf(4.0, 0.0), hours(listOf(4.0, 0.0), 0.0, 4.0))
    }

    @Test fun aFinishedZeroCreditCourseIsNotScheduledTwice() {
        val lab = CourseKey("CHEM", "1103")
        val index = CatalogIndex.build(termCatalog(Course("CHEM", "1103", "Recitation", detailsLoaded = true)))
        val source = DegreePlan(name = "Plan", completed = listOf(row(lab, 0.0)))
        assertTrue(draft(source, listOf(PlanCourse(lab)), index).terms.single().courses.isEmpty())
        val otherTerm = draft(source, listOf(PlanCourse(lab)), null) { it == lab }
        assertTrue(otherTerm.terms.single().courses.isEmpty())
    }

    // Copying plans

    @Test fun copiedPlansKeepSubstitutionsOnTheSameAttempt() {
        val attempt = row(cs3000, 0.0)
        val earned = row(cs3000, 4.0)
        fun pin(row: String?) = RequirementSubstitution(ruleID = "rule", ruleTitle = "rule", change = SubstitutionChange.CountCourse(cs3000, row))
        fun outcome(plan: DegreePlan) = DegreeAudit.run(plan, requires(cs4000)).let {
            it.result("rule")!!.status to it.unmatchedSubstitutions.size
        }
        for ((target, expected) in listOf(
            earned.id to (DegreeAudit.Status.COMPLETE to 0),
            attempt.id to (DegreeAudit.Status.MISSING to 1),
            null to (DegreeAudit.Status.COMPLETE to 0),
            "gone" to (DegreeAudit.Status.MISSING to 1),
        )) {
            val plan = DegreePlan(name = "Plan", completed = listOf(attempt, earned), substitutions = listOf(pin(target)))
            assertEquals(expected, outcome(plan))
            for (copy in listOf(DegreePlanEditing.duplicate(plan, listOf("Plan")), draft(plan, emptyList(), null))) {
                assertEquals(expected, outcome(copy))
                assertTrue(copy.completed.none { it.id == attempt.id || it.id == earned.id })
                val row = (copy.substitutions.single().change as SubstitutionChange.CountCourse).rowId
                val at = plan.completed.indexOfFirst { it.id == target }
                assertEquals(if (at >= 0) copy.completed[at].id else target, row)
            }
        }
        val later = planned(earned).copy(substitutions = listOf(pin(earned.id)))
        assertEquals(DegreeAudit.Status.PLANNED to 0, outcome(DegreePlanEditing.duplicate(later, emptyList())))
    }

    // Warnings

    @Test fun warningsSayWhichCopiesCount() {
        for ((first, second) in listOf("11111" to "22222", "11111" to null, null to null)) {
            val attempt = row(cs3000, 0.0).copy(crn = first)
            val retake = row(cs3000, 4.0).copy(crn = second)
            assertFalse(DegreeCourseRepeats.countsSeparately(attempt, retake))
            val plan = planned(retake).copy(completed = listOf(attempt))
            val uses = DegreeAudit.run(plan, requires(cs3000)).let { it.unused.single() to it.result("rule")!!.used.single() }
            assertFalse(DegreeCourseRepeats.countsSeparately(uses.first, uses.second))
            assertEquals(
                "1 course appears more than once in this plan. Copies with credit count. Attempts with no credit do not.",
                DegreePlanAnalysis.duplicateHeader(plan),
            )
            assertEquals("Also planned in Spring 2027. This attempt has no credit and does not count.", DegreePlanAnalysis.duplicateRowNote(plan, attempt))
            assertEquals("Already in your completed courses. Only this copy has credit and counts.", DegreePlanAnalysis.duplicateRowNote(plan, retake))
        }
        val mixed = DegreePlan(name = "Plan", completed = listOf(row(cs3000, 0.0), row(cs3000, 4.0), row(cs3000, 4.0)))
        assertEquals("Listed more than once in completed courses. Each copy with credit still counts.", DegreePlanAnalysis.duplicateRowNote(mixed, mixed.completed[1]))
        val credited = DegreePlan(name = "Plan", completed = mixed.completed.drop(1))
        assertEquals("1 course appears more than once in this plan. Each copy still counts.", DegreePlanAnalysis.duplicateHeader(credited))
        assertNull(DegreePlanAnalysis.duplicateHeader(DegreePlan(name = "Plan", completed = listOf(row(cs3000, 0.0)))))
    }

    @Test fun repeatedCoursesOfferedForZeroCreditAreNotCalledAttempts() {
        val lab = CourseKey("CHEM", "1103")
        val offered = { key: CourseKey -> key == lab }
        val first = row(lab, 0.0)
        val plan = planned(row(lab, 0.0)).copy(completed = listOf(first))
        assertEquals("1 course appears more than once in this plan. This course carries no credit.", DegreePlanAnalysis.duplicateHeader(plan, offered))
        assertEquals("Also planned in Spring 2027. This course carries no credit.", DegreePlanAnalysis.duplicateRowNote(plan, first, offeredForZero = offered))
        assertEquals("Also planned in Spring 2027. This attempt has no credit and does not count.", DegreePlanAnalysis.duplicateRowNote(plan, first))

        // A variable-credit course that starts at zero can have copies with and without credit.
        val credited = row(lab, 2.0)
        val varied = plan.copy(completed = listOf(first, credited), terms = emptyList())
        assertEquals("1 course appears more than once in this plan. Each copy with credit still counts.", DegreePlanAnalysis.duplicateHeader(varied, offered))
        assertEquals("Listed more than once in completed courses. This copy carries no credit.", DegreePlanAnalysis.duplicateRowNote(varied, first, offeredForZero = offered))
        assertEquals("Listed more than once in completed courses. Only this copy has credit.", DegreePlanAnalysis.duplicateRowNote(varied, credited, offeredForZero = offered))

        // A real attempt elsewhere in the plan is still explained.
        val both = plan.copy(completed = listOf(first, row(cs3000, 0.0), row(cs3000, 4.0)))
        assertEquals(
            "2 courses appear more than once in this plan. Copies with credit count. Attempts with no credit do not.",
            DegreePlanAnalysis.duplicateHeader(both, offered),
        )
        val coop = CourseKey("COOP", "3945")
        val coops = DegreePlan(name = "Plan", completed = listOf(row(coop, 0.0), row(coop, 0.0)))
        assertEquals("1 course appears more than once in this plan. Each copy still counts.", DegreePlanAnalysis.duplicateHeader(coops))
    }

    @Test fun aTitleIsNeverReadAsAGrade() {
        for (title in listOf("W", "WP", "WF", "Withdrawn", "Withdrew")) {
            val row = DegreePlanFormat.parseCourseLine("CS 3000 (4.0 Hours) $title")!!
            assertEquals(title, row.title)
            assertEquals(4.0, row.credits, 0.0)
            assertFalse(row.isUncreditedAttempt())
        }
    }

    private fun row(key: CourseKey, credits: Double) = DegreePlanCourse.of(key, "Course", credits)

    private fun planned(vararg rows: DegreePlanCourse) = DegreePlan(
        name = "Plan",
        terms = listOf(DegreePlanTerm(season = PlanSeason.SPRING, year = 2027, courses = rows.toList())),
    )

    private fun draft(source: DegreePlan, rows: List<PlanCourse>, index: CatalogIndex?, zero: (CourseKey) -> Boolean = { false }) = DegreePlanAutofill.newDegreePlanDraft(
        "Draft", source,
        listOf(SchedulePlan(name = "Spring", termCode = spring.code, courses = rows, isPrimary = true)),
        { index }, now, zero,
    )

    private fun termCatalog(vararg courses: Course) = TermCatalog(term = spring, courses = courses.toList())

    private fun requires(key: CourseKey) = ProgramRequirements(
        CatalogYear(2024),
        CatalogProgram("Test, BS", "undergraduate/test/"),
        listOf(
            RequirementSection(
                "major", "Major", false,
                listOf(RequirementGroup("group", "Group", listOf(RequirementRule("rule", RequirementRule.Kind.Required(CourseOption(listOf(listOf(key)))), "rule")))),
            ),
        ),
    )
}
