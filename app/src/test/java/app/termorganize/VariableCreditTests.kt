// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.banner.BannerSection
import app.termorganize.core.banner.CatalogBuilder
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.core.model.VariableCredits
import app.termorganize.logic.degree.CatalogProgram
import app.termorganize.logic.degree.CatalogYear
import app.termorganize.logic.degree.CourseRange
import app.termorganize.logic.degree.CreditSync
import app.termorganize.logic.degree.DegreeAudit
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanAutofill
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanFormat
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.ProgramRequirements
import app.termorganize.logic.degree.RequirementGroup
import app.termorganize.logic.degree.RequirementRule
import app.termorganize.logic.degree.RequirementSection
import app.termorganize.logic.degree.ScheduleCourseSync
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserDataStore
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.creditRange
import app.termorganize.logic.schedule.PlanEditing
import app.termorganize.logic.schedule.ResolvedPlan
import app.termorganize.logic.schedule.ScheduleAutofillSupport
import app.termorganize.logic.schedule.ScheduleCourseInput
import app.termorganize.logic.schedule.inputs
import app.termorganize.logic.search.CatalogIndex
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VariableCreditTests {
    private val readings = CourseKey("CS", "8982")

    @Test fun defaultsUseCreditHoursInsideTheRangeAndLowOutsideIt() {
        assertEquals(4.0, VariableCredits.defaultChosen(4.0, 1.0, 8.0), 0.0)
        assertEquals(4.0, VariableCredits.defaultChosen(4.0, 2.0, 4.0), 0.0)
        assertEquals(6.0, VariableCredits.defaultChosen(4.0, 6.0, 8.0), 0.0)
        assertEquals(8.0, VariableCredits.clamp(9.0, 1.0, 8.0), 0.0)
        assertEquals(1.0, VariableCredits.clamp(0.0, 1.0, 8.0), 0.0)
        assertEquals(4.0, VariableCredits.clamp(3.6, 1.0, 8.0), 0.0)
        assertEquals("Credits: 4 (1 to 8)", VariableCredits.label(4.0, 1.0, 8.0))
        assertFalse(VariableCredits.isVariable(4.0, 4.0))
        assertTrue(VariableCredits.isVariable(1.0, 8.0))
    }

    @Test fun draftAppliesEachScheduleChoiceOnceToPlannedThenCompletedCopies() {
        val row = DegreePlanCourse.of(readings, "Readings", 2.0, creditLow = 1.0, creditHigh = 8.0)
        val source = DegreePlan(
            name = "Original",
            completed = listOf(row),
            terms = listOf(DegreePlanTerm(season = PlanSeason.FALL, year = 2026, courses = listOf(row.copy(id = "planned")))),
        )
        val schedule = SchedulePlan(
            name = "Copies", termCode = "202710", isPrimary = true,
            courses = listOf(3.0, 7.0, 5.0).map { PlanCourse(readings, credits = it) },
        )
        val draft = DegreePlanAutofill.newDegreePlanDraft("Draft", source, listOf(schedule), { null }, Instant.EPOCH)
        assertEquals(listOf(3.0, 5.0), draft.terms.single().courses.map { it.credits })
        assertEquals(7.0, draft.completed.single().credits, 0.0)
        assertTrue(draft.completed.single().isVariableCredit)
        assertEquals(2.0, source.completed.single().credits, 0.0)
    }

    @Test fun oneCompletedRowIsClaimedByTheEarliestTermOnly() {
        val source = DegreePlan(name = "Original", completed = listOf(DegreePlanCourse.of(readings, "Readings", 2.0)))
        val fall = SchedulePlan(
            name = "Fall", termCode = "202710", isPrimary = true, courses = listOf(PlanCourse(readings, credits = 3.0)),
        )
        val spring = SchedulePlan(
            name = "Spring", termCode = "202730", isPrimary = true, courses = listOf(PlanCourse(readings, credits = 7.0)),
        )
        for (schedules in listOf(listOf(fall, spring), listOf(spring, fall))) {
            val draft = DegreePlanAutofill.newDegreePlanDraft("Draft", source, schedules, { null }, Instant.EPOCH)
            assertEquals(listOf(3.0), draft.completed.map { it.credits })
            assertEquals(listOf(emptyList(), listOf(7.0)), draft.terms.map { term -> term.courses.map { it.credits } })
            assertEquals(listOf(PlanSeason.FALL, PlanSeason.SPRING), draft.terms.map { it.season })
        }
    }

    @Test fun reversedAndFractionalRangesChooseTheNearestAllowedValue() {
        assertEquals(5.0, VariableCredits.clamp(5.0, 8.0, 1.0), 0.0)
        assertEquals(8.0, VariableCredits.clamp(9.0, 8.0, 1.0), 0.0)
        assertEquals(4.0, VariableCredits.defaultChosen(4.0, 8.0, 1.0), 0.0)
        assertEquals(1.0, VariableCredits.defaultChosen(null, 8.0, 1.0), 0.0)
        assertEquals("Credits: 4 (1 to 8)", VariableCredits.label(4.0, 8.0, 1.0))
        assertEquals(1.75, VariableCredits.clamp(3.0, 1.25, 1.75), 0.0)
        assertEquals(1.25, VariableCredits.clamp(1.0, 1.25, 1.75), 0.0)
        assertEquals(1.75, VariableCredits.clamp(3.0, 1.75, 1.25), 0.0)

        assertEquals("0, or 1 to 8 whole hours", VariableCredits.choices(8.0, 1.0))
        assertEquals("0, or 1.25 or 1.75 hours", VariableCredits.choices(1.75, 1.25))
        val section = CourseSection("11111", "CS", "8982", creditHourLow = 8.0, creditHourHigh = 1.0)
        assertEquals(VariableCredits.Seed(5.0, 1.0, 8.0), VariableCredits.sectionChoice(section, 5.0))
        assertEquals(VariableCredits.Seed(4.0, 1.0, 8.0), VariableCredits.seed(readingsCourse(8.0, 1.0, 4.0), 0.0))

        val saved = UserData(
            plans = listOf(schedule(PlanCourse(readings, credits = 5.0))),
            degreePlans = listOf(DegreePlan(name = "Plan", terms = listOf(DegreePlanTerm(
                season = PlanSeason.FALL, year = 2026, courses = listOf(DegreePlanCourse.of(readings, "Readings", 9.0)),
            )))),
        )
        val clamped = CreditSync.clampSaved(
            saved, TermCatalog(term = Term("202710", "Fall 2026"), courses = listOf(readingsCourse(8.0, 1.0, 4.0))),
        )
        val scheduled = clamped.plans.single().courses.single()
        assertEquals(listOf(5.0, 1.0, 8.0), listOf(scheduled.credits, scheduled.creditLow, scheduled.creditHigh))
        val planned = clamped.degreePlans.single().terms.single().courses.single()
        assertEquals(listOf(8.0, 1.0, 8.0), listOf(planned.credits, planned.creditLow, planned.creditHigh))

        val scraped = BannerSection(
            courseReferenceNumber = "41001", subject = "CS", courseNumber = "8982", courseTitle = "Readings",
            creditHourLow = 8.0, creditHourHigh = 1.0,
        )
        val listed = CatalogBuilder.stubCourses(listOf(scraped)).first.single()
        assertEquals(1.0 to 8.0, listed.minCredits to listed.maxCredits)
    }

    @Test fun draftUsesAnUnambiguousSectionRangeAndKeepsSiblingChoicesSeparate() {
        val catalog = CatalogIndex.build(TermCatalog(
            term = Term("202710", "Fall 2026"),
            courses = listOf(Course("CS", "8982", "Readings", minCredits = 1.0, maxCredits = 8.0, creditHours = 4.0)),
            sections = listOf(CourseSection("11111", "CS", "8982", creditHourLow = 2.0, creditHourHigh = 5.0, creditHours = 3.0)),
        ))
        fun draft(vararg rows: PlanCourse): List<DegreePlanCourse> {
            val schedule = SchedulePlan(
                name = "Readings", termCode = "202710", isPrimary = true,
                courses = rows.toList(), selectedCRNs = listOf("11111"),
            )
            val draft = DegreePlanAutofill.newDegreePlanDraft("Draft", null, listOf(schedule), { catalog }, Instant.EPOCH)
            assertEquals(draft.plannedCredits, ResolvedPlan(schedule, catalog).credits.first, 0.0)
            return draft.terms.single().courses
        }
        val single = draft(PlanCourse(readings)).single()
        assertNull(single.crn)
        assertEquals(3.0, single.credits, 0.0)
        val copies = draft(PlanCourse(readings, crn = "11111", credits = 7.0), PlanCourse(readings, credits = 7.0))
        assertEquals(listOf("11111", null), copies.map { it.crn })
        assertEquals(listOf(5.0, 7.0), copies.map { it.credits })
        assertEquals(listOf(5.0, 8.0), copies.map { it.creditHigh })
    }

    @Test fun zeroHoursSurvivePinnedSectionDefaultsAndRefresh() {
        val catalog = TermCatalog(
            term = Term("202710", "Fall 2026"),
            courses = listOf(readingsCourse(1.0, 8.0, 4.0)),
            sections = listOf(
                CourseSection("11111", "CS", "8982", creditHourLow = 5.0, creditHourHigh = 2.0),
                CourseSection("22222", "CS", "8982", creditHours = 3.0),
            ),
        )
        val index = CatalogIndex.build(catalog)
        val schedule = schedule(
            PlanCourse(readings, crn = "11111", credits = 0.0),
            PlanCourse(readings, crn = "22222", credits = 0.0),
        ).copy(isPrimary = true)
        val draft = DegreePlanAutofill.newDegreePlanDraft("Draft", null, listOf(schedule), { index }, Instant.EPOCH)
        assertEquals(0.0, ResolvedPlan(schedule, index).credits.first, 0.0)
        val rows = draft.terms.single().courses
        assertEquals(listOf(0.0, 0.0), rows.map { it.credits })
        assertEquals(listOf(2.0, null), rows.map { it.creditLow })
        val saved = UserData(degreePlans = listOf(draft))
        assertTrue(CreditSync.clampSaved(saved, catalog) === saved)
    }

    @Test fun refreshingADraftUsesEachPinnedSectionAndKeepsUnpinnedHours() {
        val catalog = TermCatalog(
            term = Term("202710", "Fall 2026"),
            courses = listOf(readingsCourse(1.0, 8.0, 4.0)),
            sections = listOf(
                CourseSection("11111", "CS", "8982", creditHourLow = 2.0, creditHourHigh = 5.0),
                CourseSection("22222", "CS", "8982", creditHours = 3.0),
                CourseSection("33333", "CS", "3000", creditHours = 4.0),
            ),
        )
        val schedule = SchedulePlan(
            name = "Copies", termCode = catalog.term.code, isPrimary = true,
            courses = listOf("11111", "22222", "33333", null).map { PlanCourse(readings, crn = it, credits = 7.0) },
        )
        val draft = DegreePlanAutofill.newDegreePlanDraft(
            "Draft", null, listOf(schedule), { CatalogIndex.build(catalog) }, Instant.EPOCH,
        )
        val initial = UserData(degreePlans = listOf(draft))
        assertTrue(CreditSync.clampSaved(initial, catalog) === initial)

        val updated = catalog.copy(sections = catalog.sections.map {
            if (it.crn == "11111") it.copy(creditHourHigh = 4.0) else it
        })
        val plan = CreditSync.clampSaved(initial, updated).degreePlans.single()
        val rows = plan.terms.single().courses
        assertEquals(listOf(4.0, 3.0, 7.0, 7.0), rows.map { it.credits })
        assertEquals(listOf(4.0, null, 8.0, 8.0), rows.map { it.creditHigh })
        val index = CatalogIndex.build(updated)
        assertEquals(plan.plannedCredits, ResolvedPlan(schedule, index).credits.first, 0.0)
        assertEquals(listOf(4, 3, 7, 7), ScheduleCourseInput.inputs(schedule, index).map { it.minCredits })
        val pdf = DegreePlanPdf.render(plan)
        val restored = DegreePlanFormat.parse(requireNotNull(DegreePlanPdf.textFrom(pdf))).plan
        assertEquals(rows.map { it.credits }, restored.terms.single().courses.map { it.credits })
        assertTrue(restored.terms.single().courses.all { it.crn == null && !it.isVariableCredit })
    }

    @Test fun aSectionWithOnlyAHighValueStartsAtZero() {
        val section = CourseSection("11111", "CS", "8982", creditHourLow = null, creditHourHigh = 5.0, creditHours = null)
        assertEquals(VariableCredits.Seed(0.0, 0.0, 5.0), VariableCredits.sectionChoice(section, null))
        assertEquals(VariableCredits.Seed(5.0, 0.0, 5.0), VariableCredits.sectionChoice(section, 7.0))
        assertEquals(VariableCredits.Seed(3.0, 0.0, 5.0), VariableCredits.sectionChoice(section, 3.0))
    }

    private val pinnedCatalog = TermCatalog(
        term = Term("202710", "Fall 2026"),
        courses = listOf(readingsCourse(1.0, 8.0, 4.0)),
        sections = listOf(
            CourseSection("11111", "CS", "8982", creditHourLow = 2.0, creditHourHigh = 5.0),
            CourseSection("22222", "CS", "8982", creditHours = 3.0),
            CourseSection("33333", "CS", "8982"),
        ),
    )
    private val pins = listOf("11111", "22222", "33333", null)

    private val fallIndex = CatalogIndex.build(pinnedCatalog)

    private fun generatedSchedule(crn: String = "11111"): SchedulePlan {
        val plan = schedule(PlanCourse(readings, credits = 3.0)).copy(isPrimary = true)
        val selected = PlanEditing.applyCombination(listOf(crn), plan) { fallIndex.section(it)?.courseKey }
        assertNull(selected.courses.single().manualCRN)
        return CreditSync.withSectionLimits(selected, fallIndex)
    }

    private fun draft(plan: SchedulePlan, source: DegreePlan? = null) =
        DegreePlanAutofill.newDegreePlanDraft("Draft", source, listOf(plan), { fallIndex }, Instant.EPOCH)

    @Test fun generatedSectionClaimsAnUnpinnedPlannedRowOnce() {
        val row = DegreePlanCourse.of(readings, "Imported", 4.0)
        val fall = DegreePlanTerm(season = PlanSeason.FALL, year = 2026, courses = listOf(row))
        val draft = draft(generatedSchedule(), DegreePlan(name = "Source", terms = listOf(fall)))
        assertEquals(3.0, draft.plannedCredits, 0.0)
        val claimed = draft.terms.single().courses.single()
        assertEquals("Imported", claimed.title)
        assertEquals(2.0 to 5.0, claimed.creditLow to claimed.creditHigh)
    }

    @Test fun generatedSectionClaimsAnUnpinnedCompletedRowEvenWithoutSectionHours() {
        val source = DegreePlan(name = "Source", completed = listOf(DegreePlanCourse.of(readings, "Imported", 4.0)))
        val draft = draft(generatedSchedule("33333"), source)
        assertEquals(3.0, draft.completed.single().credits, 0.0)
        assertTrue(draft.terms.single().courses.isEmpty())
    }

    @Test fun generatedSectionSyncsWithTheExactCopyBeforeAnUnpinnedCopy() {
        val unpinned = DegreePlanCourse.of(readings, "Open", 4.0)
        val exact = DegreePlanCourse.of(readings, "Selected", 2.0, crn = "11111")
        val term = DegreePlanTerm(season = PlanSeason.FALL, year = 2026, courses = listOf(unpinned, exact))
        val plan = generatedSchedule()
        val draft = draft(plan, DegreePlan(name = "Source", terms = listOf(term)))
        assertEquals(listOf(4.0, 3.0), draft.terms.single().courses.map { it.credits })
        val data = UserData(plans = listOf(plan), degreePlans = listOf(draft))
        val edited = CreditSync.setScheduleCredits(data, plan.id, 0, 5.0) { fallIndex }
        assertEquals(listOf(4.0, 5.0), edited.degreePlans.single().terms.single().courses.map { it.credits })
    }

    @Test fun generatedSectionKeepsCreditEditsInSyncBothWaysAfterDrafting() {
        val plan = generatedSchedule()
        val draft = draft(plan)
        val row = draft.terms.single().courses.single()
        val data = UserData(plans = listOf(plan), degreePlans = listOf(draft))
        val fromDegree = CreditSync.setDegreeCredits(data, draft.id, row.id, 4.0) { fallIndex }
        assertEquals(4.0, fromDegree.plans.single().courses.single().credits!!, 0.0)
        val fromSchedule = CreditSync.setScheduleCredits(fromDegree, plan.id, 0, 2.0) { fallIndex }
        assertEquals(2.0, fromSchedule.degreePlans.single().plannedCredits, 0.0)
    }

    @Test fun generatedSectionIsNotSuggestedBackFromTheDraftOrItsSource() {
        val row = DegreePlanCourse.of(readings, "Imported", 4.0)
        val fall = DegreePlanTerm(season = PlanSeason.FALL, year = 2026, courses = listOf(row))
        val source = DegreePlan(name = "Source", terms = listOf(fall))
        val plan = generatedSchedule()
        val suggestions = ScheduleAutofillSupport.suggestions(
            plan, emptyList(), listOf(source, draft(plan, source)), listOf(plan), fallIndex,
        )
        assertTrue(suggestions.isEmpty())
    }

    @Test fun aDraftFromAGeneratedSectionStillSyncsAfterItsTermCatalogCloses() {
        val plan = generatedSchedule()
        val draft = draft(plan)
        val row = draft.terms.single().courses.single()
        assertNull(row.crn)
        val data = UserData(plans = listOf(plan), degreePlans = listOf(draft))
        val edited = CreditSync.setDegreeCredits(data, draft.id, row.id, 4.0) { null }
        assertEquals(4.0, edited.plans.single().courses.single().credits!!, 0.0)
    }

    @Test fun regeneratingAScheduleKeepsItsDraftRowMatched() {
        val catalog = pinnedCatalog.copy(sections = listOf("11111", "22222").map {
            CourseSection(it, "CS", "8982", creditHourLow = 2.0, creditHourHigh = 5.0)
        })
        val index = CatalogIndex.build(catalog)
        fun generate(plan: SchedulePlan, crn: String) = CreditSync.withSectionLimits(
            PlanEditing.applyCombination(listOf(crn), plan) { index.section(it)?.courseKey }, index,
        )
        fun redraft(plan: SchedulePlan, source: DegreePlan?) =
            DegreePlanAutofill.newDegreePlanDraft("Draft", source, listOf(plan), { index }, Instant.EPOCH)

        val first = generate(schedule(PlanCourse(readings, credits = 3.0)).copy(isPrimary = true), "11111")
        val draft = redraft(first, null)
        val second = generate(first, "22222")
        assertNull(second.courses.single().manualCRN)
        assertEquals(listOf("22222"), second.selectedCRNs)

        val again = redraft(second, draft)
        assertEquals(1, again.terms.single().courses.size)
        val row = again.terms.single().courses.single()
        val data = UserData(plans = listOf(second), degreePlans = listOf(again))
        val fromDegree = CreditSync.setDegreeCredits(data, again.id, row.id, 4.0) { index }
        assertEquals(4.0, fromDegree.plans.single().courses.single().credits!!, 0.0)
        val fromSchedule = CreditSync.setScheduleCredits(fromDegree, second.id, 0, 2.0) { index }
        assertEquals(2.0, fromSchedule.degreePlans.single().plannedCredits, 0.0)

        val suggestions = ScheduleAutofillSupport.suggestions(second, emptyList(), listOf(draft), listOf(second), index)
        assertTrue(suggestions.isEmpty())
    }

    @Test fun aSeededZeroDoesNotStickThroughAVariableSectionThatExcludesZero() {
        val catalog = pinnedCatalog.copy(
            courses = listOf(Course("CS", "8982", "Readings", minCredits = 0.0, maxCredits = 4.0)),
            sections = listOf(
                CourseSection("44444", "CS", "8982", creditHours = 4.0),
                CourseSection("55555", "CS", "8982", creditHourLow = 1.0, creditHourHigh = 4.0),
            ),
        )
        val index = CatalogIndex.build(catalog)
        fun pin(plan: SchedulePlan, crn: String) = CreditSync.withSectionLimits(
            plan.copy(courses = listOf(plan.courses.single().copy(crn = crn))), index,
        )
        val seeded = CreditSync.withSectionLimits(schedule(PlanCourse(readings)), index)
        assertEquals(0.0, seeded.courses.single().credits!!, 0.0)
        val variable = pin(seeded, "55555")
        assertEquals(1.0, variable.courses.single().credits!!, 0.0)
        assertEquals(4.0, pin(variable, "44444").courses.single().credits!!, 0.0)
    }

    /** A draft of a generated schedule, as the data both editors see. */
    private fun draftedData(crn: String): Pair<UserData, String> {
        val plan = generatedSchedule(crn)
        val draft = draft(plan)
        return UserData(plans = listOf(plan), degreePlans = listOf(draft)) to draft.terms.single().courses.single().id
    }

    private fun assertBothRows(expected: Double, data: UserData) {
        assertEquals(expected, data.plans.single().courses.single().credits!!, 0.0)
        assertEquals(expected, data.degreePlans.single().terms.single().courses.single().credits, 0.0)
        assertNull(data.degreePlans.single().terms.single().courses.single().crn)
    }

    @Test fun degreeEditsStayInsideTheGeneratedSectionLimitsBeforeAndAfterRefresh() {
        val (data, row) = draftedData("11111")
        for (start in listOf(data, CreditSync.clampSaved(data, pinnedCatalog))) {
            for ((entered, expected) in listOf(4.0 to 4.0, 6.0 to 5.0, 1.0 to 2.0)) {
                var edited = CreditSync.setDegreeCredits(start, start.degreePlans.single().id, row, entered) { fallIndex }
                assertBothRows(expected, edited)
                edited = CreditSync.clampSaved(edited, pinnedCatalog)
                assertBothRows(expected, edited)
                val degree = edited.degreePlans.single()
                assertEquals(2.0 to 5.0, degree.creditRange(degree.terms.single().courses.single(), fallIndex, edited.plans))
            }
        }
    }

    @Test fun degreeEditsKeepTheGeneratedFixedSectionHours() {
        val (data, row) = draftedData("22222")
        val degree = data.degreePlans.single()
        assertNull(degree.creditRange(degree.terms.single().courses.single(), fallIndex, data.plans))
        val edited = CreditSync.setDegreeCredits(data, degree.id, row, 4.0) { fallIndex }
        assertBothRows(3.0, edited)
        assertBothRows(3.0, CreditSync.clampSaved(edited, pinnedCatalog))
    }

    @Test fun aScheduleEditKeepsTheGeneratedSectionRangeOnTheDegreeRow() {
        val (data, _) = draftedData("11111")
        val edited = CreditSync.setScheduleCredits(data, data.plans.single().id, 0, 4.0) { fallIndex }
        val row = edited.degreePlans.single().terms.single().courses.single()
        assertEquals(2.0 to 5.0, row.creditLow to row.creditHigh)
    }

    @Test fun thePrimaryScheduleSuppliesTheDegreeRowLimits() {
        val (data, row) = draftedData("11111")
        val other = generatedSchedule("22222").copy(id = "other", isPrimary = false)
        val both = data.copy(plans = listOf(other) + data.plans)
        val edited = CreditSync.setDegreeCredits(both, both.degreePlans.single().id, row, 6.0) { fallIndex }
        assertEquals(5.0, edited.degreePlans.single().plannedCredits, 0.0)
    }

    private val zeroRangeCatalog = pinnedCatalog.copy(
        courses = listOf(Course("CS", "8982", "Readings", minCredits = 0.0, maxCredits = 4.0)),
        sections = listOf(CourseSection("44444", "CS", "8982", creditHours = 4.0)),
    )

    /** Drafts a degree plan from [source], autofills an empty schedule from it, then chooses the fixed section. */
    private fun throughDegreePlan(source: SchedulePlan): Double {
        val index = CatalogIndex.build(zeroRangeCatalog)
        val draft = DegreePlanAutofill.newDegreePlanDraft(
            "Draft", null, listOf(source.copy(isPrimary = true)), { index }, Instant.EPOCH,
        )
        val restored = UserJson.decode(UserJson.encode(UserData(degreePlans = listOf(draft)))).degreePlans.single()
        val empty = schedule().copy(id = "empty")
        val suggestion = ScheduleAutofillSupport.suggestions(empty, emptyList(), listOf(restored), emptyList(), index).single()
        val copy = ScheduleCourseSync.merge(empty, suggestion.syncedRows())
        val pinned = copy.copy(courses = listOf(copy.courses.single().copy(crn = "44444")))
        return CreditSync.withSectionLimits(pinned, index).courses.single().credits!!
    }

    @Test fun aSeededZeroStaysADefaultThroughADegreePlan() {
        val index = CatalogIndex.build(zeroRangeCatalog)
        val seeded = CreditSync.withSectionLimits(schedule(PlanCourse(readings)), index)
        assertEquals(4.0, throughDegreePlan(seeded), 0.0)
        val raised = CreditSync.setScheduleCredits(UserData(plans = listOf(seeded)), seeded.id, 0, 1.0) { index }
        val chosen = CreditSync.setScheduleCredits(raised, seeded.id, 0, 0.0) { index }
        assertEquals(0.0, throughDegreePlan(chosen.plans.single()), 0.0)
    }

    @Test fun aRecordedDegreeZeroStaysChosenWhenARefreshAddsItsRange() {
        val imported = DegreePlanCourse.of(readings, "Readings", 0.0)
        val data = UserData(degreePlans = listOf(DegreePlan(name = "Plan", terms = listOf(DegreePlanTerm(
            season = PlanSeason.FALL, year = 2026, courses = listOf(imported),
        )))))
        val row = CreditSync.clampSaved(data, zeroRangeCatalog).degreePlans.single().terms.single().courses.single()
        assertEquals(0.0 to 4.0, row.creditLow to row.creditHigh)
        assertTrue(row.explicitZero)
    }

    @Test fun excludingAPlanDoesNotReplaceTheCoursesTheCallerSaysItHas() {
        val open = schedule().copy(id = "open")
        val degree = DegreePlan(name = "Plan", terms = listOf(DegreePlanTerm(
            season = PlanSeason.FALL, year = 2026, courses = listOf(DegreePlanCourse.of(readings, "Readings", 4.0)),
        )))
        val suggestions = DegreePlanAutofill.scheduleSuggestions(
            pinnedCatalog.term, listOf(degree), listOf(open),
            excludingPlanID = open.id, alreadyInPlan = listOf(readings),
        )
        assertTrue(suggestions.isEmpty())
    }

    @Test fun fixedSectionReplacesAZeroDefaultButKeepsAChosenZero() {
        val catalog = pinnedCatalog.copy(
            courses = listOf(Course("CS", "8982", "Readings", minCredits = 0.0, maxCredits = 4.0)),
            sections = listOf(CourseSection("44444", "CS", "8982", creditHours = 4.0)),
        )
        val index = CatalogIndex.build(catalog)
        val seeded = CreditSync.withSectionLimits(schedule(PlanCourse(readings)), index)
        assertEquals(0.0, seeded.courses.single().credits!!, 0.0)
        fun pin(plan: SchedulePlan): SchedulePlan {
            val pinned = plan.copy(courses = listOf(plan.courses.single().copy(crn = "44444")))
            return CreditSync.withSectionLimits(pinned, index)
        }
        val fixed = pin(seeded)
        assertEquals(4.0, fixed.courses.single().credits!!, 0.0)
        assertFalse(fixed.courses.single().isVariableCredit)
        assertEquals(4.0, ResolvedPlan(fixed, index).credits.first, 0.0)

        val raised = CreditSync.setScheduleCredits(UserData(plans = listOf(seeded)), seeded.id, 0, 1.0) { index }
        val chosen = CreditSync.setScheduleCredits(raised, seeded.id, 0, 0.0) { index }
        val restored = UserJson.decode(UserJson.encode(chosen))
        assertEquals(0.0, pin(restored.plans.single()).courses.single().credits!!, 0.0)

        // Copying a schedule through autofill must retain the distinction too.
        val empty = schedule()
        for ((source, expected) in listOf(seeded to 4.0, restored.plans.single() to 0.0)) {
            val suggestion = ScheduleAutofillSupport.suggestions(empty, emptyList(), emptyList(), listOf(source), index).single()
            val copy = ScheduleCourseSync.merge(empty, suggestion.syncedRows())
            assertEquals(expected, pin(copy).courses.single().credits!!, 0.0)
        }
    }

    /** A schedule and degree plan with one row for each pin, saved with the given hours and range. */
    private fun pinnedData(credits: Double, low: Double?, high: Double?) = UserData(
        plans = listOf(SchedulePlan(
            id = "s", name = "Fall", termCode = "202710", isPrimary = true,
            courses = pins.map { PlanCourse(readings, crn = it, credits = credits, creditLow = low, creditHigh = high) },
        )),
        degreePlans = listOf(DegreePlan(id = "d", name = "Plan", terms = listOf(DegreePlanTerm(
            season = PlanSeason.FALL, year = 2026,
            courses = pins.map {
                DegreePlanCourse.of(readings, "Readings", credits, id = it ?: "open", crn = it, creditLow = low, creditHigh = high)
            },
        )))),
    )
    private fun scheduleHours(data: UserData) = data.plans.single().courses.map { listOf(it.credits, it.creditLow, it.creditHigh) }
    private fun degreeHours(data: UserData) =
        data.degreePlans.single().terms.single().courses.map { listOf(it.credits, it.creditLow, it.creditHigh) }

    @Test fun refreshGivesScheduleAndDegreeRowsTheirPinnedSectionLimits() {
        val expected = listOf(listOf(5.0, 2.0, 5.0), listOf(3.0, null, null), listOf(7.0, 1.0, 8.0), listOf(7.0, 1.0, 8.0))
        for (saved in listOf(pinnedData(7.0, 1.0, 8.0), pinnedData(7.0, null, null))) {
            val refreshed = CreditSync.clampSaved(saved, pinnedCatalog)
            assertEquals(expected, scheduleHours(refreshed))
            assertEquals(expected, degreeHours(refreshed))
            assertTrue(CreditSync.clampSaved(refreshed, pinnedCatalog) === refreshed)
        }
    }

    @Test fun editsStayInsidePinnedSectionLimitsBeforeAndAfterRefresh() {
        val index = CatalogIndex.build(pinnedCatalog)
        val lookup = { code: String -> index.takeIf { code == "202710" } }
        val expected = listOf(listOf(5.0, 2.0, 5.0), listOf(3.0, null, null), listOf(7.0, 1.0, 8.0), listOf(7.0, 1.0, 8.0))
        val stale = pinnedData(4.0, 1.0, 8.0)
        for (start in listOf(stale, pinnedData(4.0, null, null), CreditSync.clampSaved(stale, pinnedCatalog))) {
            var fromSchedule = start
            var fromDegree = start
            for ((row, pin) in pins.withIndex()) {
                fromSchedule = CreditSync.setScheduleCredits(fromSchedule, "s", row, 7.0, lookup)
                fromDegree = CreditSync.setDegreeCredits(fromDegree, "d", pin ?: "open", 7.0, lookup)
            }
            for (edited in listOf(fromSchedule, fromDegree)) {
                assertEquals(expected, scheduleHours(edited))
                assertEquals(expected, degreeHours(edited))
                assertTrue(CreditSync.clampSaved(edited, pinnedCatalog) === edited)
            }
        }
    }

    @Test fun anEditWithoutTheCatalogNeverPutsTheCourseRangeOnAFixedRow() {
        val stale = pinnedData(3.0, 1.0, 8.0)
        val settled = CreditSync.clampSaved(stale, pinnedCatalog)
        val fixed = listOf(3.0, null, null)

        val fromSchedule = CreditSync.setScheduleCredits(stale.copy(degreePlans = settled.degreePlans), "s", 1, 7.0)
        assertEquals(fixed, degreeHours(fromSchedule)[1])
        val fromDegree = CreditSync.setDegreeCredits(stale.copy(plans = settled.plans), "d", "22222", 7.0)
        assertEquals(fixed, scheduleHours(fromDegree)[1])

        // Zero records an attempt, so it still reaches the partner row.
        val zero = CreditSync.setScheduleCredits(settled, "s", 1, 0.0)
        assertEquals(listOf(0.0, null, null), degreeHours(zero)[1])
    }

    @Test fun aSelectedSectionLimitsItsOnlyRowUntilItIsCleared() {
        val index = CatalogIndex.build(pinnedCatalog)
        val plan = schedule(PlanCourse(readings, credits = 7.0)).copy(selectedCRNs = listOf("11111"))
        val narrowed = CreditSync.withSectionLimits(plan, index)
        assertEquals(PlanCourse(readings, credits = 5.0, creditLow = 2.0, creditHigh = 5.0), narrowed.courses.single())
        val cleared = CreditSync.withSectionLimits(narrowed.copy(selectedCRNs = emptyList()), index)
        assertEquals(PlanCourse(readings, credits = 5.0, creditLow = 1.0, creditHigh = 8.0), cleared.courses.single())
        val otherTerm = plan.copy(termCode = "202730")
        assertTrue(CreditSync.withSectionLimits(otherTerm, index) === otherTerm)
    }

    @Test fun aPinnedRowOffersItsSectionRangeThenTheCourseRange() {
        val index = CatalogIndex.build(pinnedCatalog)
        val plan = pinnedData(3.0, null, null).degreePlans.single()
        val rows = plan.terms.single().courses
        assertEquals(listOf(2.0 to 5.0, null, 1.0 to 8.0, 1.0 to 8.0), rows.map { plan.creditRange(it, index) })
        // A stale course range does not reopen a fixed section.
        assertNull(plan.creditRange(rows[1].copy(creditLow = 1.0, creditHigh = 8.0), index))
        // The same CRN in another term says nothing about this row.
        val spring = CatalogIndex.build(pinnedCatalog.copy(term = Term("202730", "Spring 2027")))
        assertNull(plan.creditRange(rows[0], spring))
        assertNull(plan.creditRange(rows[2], spring))
    }

    @Test fun overlappingSummerCatalogCannotChangeAPinFromAnotherTerm() {
        val row = DegreePlanCourse.of(readings, "Readings", 7.0, crn = "11111", creditLow = 1.0, creditHigh = 8.0)
        val term = DegreePlanTerm(season = PlanSeason.SUMMER_A, year = 2027, courses = listOf(row))
        val data = UserData(degreePlans = listOf(DegreePlan(name = "Summer", terms = listOf(term))))
        val fullSummer = TermCatalog(
            term = Term("202750", "Summer Full 2027"),
            courses = listOf(readingsCourse(1.0, 4.0, 3.0)),
            sections = listOf(CourseSection("11111", "CS", "8982", creditHours = 3.0)),
        )
        assertTrue(CreditSync.clampSaved(data, fullSummer) === data)
    }

    @Test fun duplicateCopiesKeepDifferentChoicesAndBothCount() {
        val plan = DegreePlan(
            name = "Readings",
            terms = listOf(
                DegreePlanTerm(
                    id = "fall",
                    season = PlanSeason.FALL,
                    year = 2026,
                    courses = listOf(
                        DegreePlanCourse.of(readings, "Readings", 3.0, id = "a", creditLow = 1.0, creditHigh = 8.0),
                        DegreePlanCourse.of(readings, "Readings", 7.0, id = "b", creditLow = 1.0, creditHigh = 8.0),
                    ),
                ),
            ),
        )
        assertEquals(10.0, plan.plannedCredits, 0.0)
        val audit = DegreeAudit.run(plan, readingsRequirement())
        assertEquals(10.0, audit.plannedHours, 0.0)
        assertEquals(listOf("CS 8982", "CS 8982 (2)"), audit.result("readings")!!.used.map { it.id })
    }

    @Test fun scheduleTotalsUseTheChosenValue() {
        val variable = readingsCourse(1.0, 8.0, 4.0)
        val fixed = Course("CS", "3000", "Algorithms", minCredits = 4.0, maxCredits = 4.0, detailsLoaded = true)
        val index = catalog(variable, fixed)
        val ordinary = schedule(
            PlanCourse(readings, credits = 8.0, creditLow = 1.0, creditHigh = 8.0),
            PlanCourse(fixed.key),
        )
        val resolved = ResolvedPlan(ordinary, index)
        assertEquals(12.0, resolved.credits.first, 0.0)
        assertEquals(12.0, resolved.credits.second, 0.0)
        assertFalse(resolved.isOverCreditLimit)

        val heavy = schedule(
            PlanCourse(readings, credits = 16.0, creditLow = 1.0, creditHigh = 16.0),
            PlanCourse(fixed.key),
        )
        val over = ResolvedPlan(heavy, catalog(readingsCourse(1.0, 16.0, 4.0), fixed))
        assertEquals(20.0, over.credits.first, 0.0)
        assertTrue(over.isOverCreditLimit)
    }

    @Test fun chosenCreditsSyncBothWaysWithoutMergingRows() {
        val first = DegreePlanCourse.of(readings, "Readings", 3.0, id = "a", creditLow = 1.0, creditHigh = 8.0)
        val second = DegreePlanCourse.of(readings, "Readings", 7.0, id = "b", creditLow = 1.0, creditHigh = 8.0)
        var data = UserData(
            degreePlans = listOf(
                DegreePlan(
                    id = "deg",
                    name = "Plan",
                    isPrimary = true,
                    terms = listOf(DegreePlanTerm(id = "fall", season = PlanSeason.FALL, year = 2026, courses = listOf(first, second))),
                ),
            ),
            plans = listOf(
                SchedulePlan(
                    id = "sched",
                    name = "My Schedule",
                    termCode = "202710",
                    isPrimary = true,
                    courses = listOf(
                        PlanCourse(readings, credits = 3.0, creditLow = 1.0, creditHigh = 8.0),
                        PlanCourse(readings, credits = 7.0, creditLow = 1.0, creditHigh = 8.0),
                    ),
                ),
            ),
        )
        data = CreditSync.setDegreeCredits(data, "deg", "b", 5.0)
        assertEquals(listOf(3.0, 5.0), data.plans.single().courses.map { it.credits })
        assertEquals(listOf(3.0, 5.0), data.degreePlans.single().terms.single().courses.map { it.credits })
        data = CreditSync.setScheduleCredits(data, "sched", 0, 2.0)
        assertEquals(listOf(2.0, 5.0), data.plans.single().courses.map { it.credits })
        assertEquals(listOf(2.0, 5.0), data.degreePlans.single().terms.single().courses.map { it.credits })
        assertEquals(2, data.plans.single().courses.size)

        val store = UserDataStore(data)
        store.scheduleForDegreePlan(data.degreePlans.single().terms.single(), "202710")
        assertEquals(listOf(2.0, 5.0), store.plans.single().courses.map { it.credits })
    }

    @Test fun editingOneCopyDoesNotOverwriteOtherChoicesBeforePdfExport() {
        val degreeRows = listOf(2.0, 5.0, 7.0).map {
            DegreePlanCourse.of(readings, "Readings", it, creditLow = 1.0, creditHigh = 8.0)
        }
        val term = DegreePlanTerm(season = PlanSeason.FALL, year = 2026, courses = degreeRows)
        val degree = DegreePlan(name = "Draft", terms = listOf(term))
        val schedule = SchedulePlan(
            name = "Schedule", termCode = term.degreePlanBannerCode,
            courses = listOf(1.0, 4.0, 3.0).map { PlanCourse(readings, credits = it, creditLow = 1.0, creditHigh = 8.0) },
        )
        val data = UserData(plans = listOf(schedule), degreePlans = listOf(degree))
        val fromDegree = CreditSync.setDegreeCredits(data, degree.id, degreeRows[1].id, 6.0)
        assertEquals(listOf(1.0, 6.0, 3.0), fromDegree.plans.single().courses.map { it.credits })

        val fromSchedule = CreditSync.setScheduleCredits(fromDegree, schedule.id, 0, 4.0)
        val pdf = DegreePlanPdf.render(fromSchedule.degreePlans.single())
        val restored = DegreePlanFormat.parse(requireNotNull(DegreePlanPdf.textFrom(pdf))).plan
        assertEquals(listOf(4.0, 6.0, 7.0), restored.terms.single().courses.map { it.credits })
    }

    @Test fun oldDocumentsLoadAndAMissingChoiceBecomesTheDefault() {
        val decoded = UserJson.decode(
            """
            {"version":1,"plans":[{"name":"My Schedule","termCode":"202710","courses":[{"key":{"subject":"CS","number":"8982"}}]}],
            "degreePlans":[{"name":"Plan","terms":[{"season":"FALL","year":2026,"courses":[{"id":"row","key":{"subject":"CS","number":"8982"},"title":"Readings","credits":4.0}]}]}]}
            """.trimIndent(),
        )
        assertEquals(2, decoded.version)
        assertNull(decoded.plans.single().courses.single().credits)
        val clamped = CreditSync.clampSaved(decoded, TermCatalog(term = Term("202710", "Fall 2026 Semester"), courses = listOf(readingsCourse(1.0, 8.0, 4.0))))
        val schedule = clamped.plans.single().courses.single()
        assertEquals(4.0, schedule.credits!!, 0.0)
        assertEquals(1.0, schedule.creditLow!!, 0.0)
        assertEquals(8.0, schedule.creditHigh!!, 0.0)
        val degree = clamped.degreePlans.single().terms.single().courses.single()
        assertEquals(4.0, degree.credits, 0.0)
        assertEquals(1.0, degree.creditLow!!, 0.0)
        assertEquals(8.0, degree.creditHigh!!, 0.0)
    }

    @Test fun refreshClampsIntoTheNewRangeAndKeepsAnInRangeChoice() {
        val saved = UserData(
            plans = listOf(
                SchedulePlan(
                    name = "My Schedule",
                    termCode = "202710",
                    courses = listOf(PlanCourse(readings, credits = 7.0, creditLow = 1.0, creditHigh = 8.0)),
                ),
                SchedulePlan(
                    name = "Other",
                    termCode = "202630",
                    courses = listOf(PlanCourse(readings, credits = 7.0, creditLow = 1.0, creditHigh = 8.0)),
                ),
            ),
            degreePlans = listOf(
                DegreePlan(
                    name = "Plan",
                    terms = listOf(
                        DegreePlanTerm(
                            season = PlanSeason.FALL,
                            year = 2026,
                            courses = listOf(
                                DegreePlanCourse.of(readings, "Readings", 3.0, id = "kept", creditLow = 1.0, creditHigh = 8.0),
                                DegreePlanCourse.of(readings, "Readings", 7.0, id = "narrowed", creditLow = 1.0, creditHigh = 8.0),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val narrowed = CreditSync.clampSaved(saved, TermCatalog(term = Term("202710", "Fall 2026 Semester"), courses = listOf(readingsCourse(2.0, 6.0, 4.0))))
        assertEquals(6.0, narrowed.plans.first().courses.single().credits!!, 0.0)
        assertEquals(7.0, narrowed.plans[1].courses.single().credits!!, 0.0)
        val rows = narrowed.degreePlans.single().terms.single().courses
        assertEquals(3.0, rows.first { it.id == "kept" }.credits, 0.0)
        assertEquals(6.0, rows.first { it.id == "narrowed" }.credits, 0.0)
        assertEquals(2.0, rows.first().creditLow!!, 0.0)
        assertEquals(6.0, rows.first().creditHigh!!, 0.0)
    }

    @Test fun aFixedCourseDoesNotGainARange() {
        val fixed = Course("CS", "3000", "Algorithms", minCredits = 4.0, maxCredits = 4.0, creditHours = 4.0, detailsLoaded = true)
        val data = UserData(
            plans = listOf(
                SchedulePlan(
                    name = "My Schedule",
                    termCode = "202710",
                    courses = listOf(
                        PlanCourse(fixed.key),
                        PlanCourse(readings, credits = 5.0, creditLow = 1.0, creditHigh = 8.0),
                    ),
                ),
            ),
        )
        val catalog = TermCatalog(
            term = Term("202710", "Fall 2026 Semester"),
            courses = listOf(fixed, readingsCourse(4.0, 4.0, 4.0).copy(subject = "CS", number = "8982")),
        )
        val clamped = CreditSync.clampSaved(data, catalog)
        val courses = clamped.plans.single().courses
        assertNull(courses[0].credits)
        assertNull(courses[0].creditLow)
        assertFalse(courses[0].isVariableCredit)
        assertEquals(4.0, courses[1].credits!!, 0.0)
        assertNull(courses[1].creditLow)
        assertFalse(courses[1].isVariableCredit)
    }

    @Test fun sectionScrapeKeepsLowHighAndTheDefaultHours() {
        val variable = BannerSection(
            courseReferenceNumber = "41001",
            subject = "CS",
            courseNumber = "8982",
            courseTitle = "Readings",
            creditHours = 4.0,
            creditHourLow = 1.0,
            creditHourHigh = 8.0,
        )
        val alsoFixed = variable.copy(courseReferenceNumber = "41002", creditHourLow = 4.0, creditHourHigh = null, creditHours = 4.0)
        val (courses, _) = CatalogBuilder.stubCourses(listOf(variable, alsoFixed))
        assertEquals(1.0, courses.single().minCredits, 0.0)
        assertEquals(8.0, courses.single().maxCredits, 0.0)
        assertEquals(4.0, courses.single().creditHours!!, 0.0)
        val merged = CatalogBuilder.merge(
            null,
            listOf(variable, alsoFixed),
            Term("202710", "Fall 2026 Semester"),
            now = 1.0,
        )
        assertEquals(1.0, merged.courses.single().minCredits, 0.0)
        assertEquals(8.0, merged.courses.single().maxCredits, 0.0)
        assertEquals(4.0, merged.courses.single().creditHours!!, 0.0)
        assertEquals(8.0, merged.sections.first { it.crn == "41001" }.creditHourHigh!!, 0.0)
        assertNull(merged.sections.first { it.crn == "41002" }.creditHourHigh)
    }

    private fun readingsCourse(low: Double, high: Double, hours: Double) =
        Course("CS", "8982", "Readings", minCredits = low, maxCredits = high, creditHours = hours, detailsLoaded = true)

    private fun catalog(vararg courses: Course) = CatalogIndex.build(
        TermCatalog(term = Term("202710", "Fall 2026 Semester"), courses = courses.toList()),
    )

    private fun schedule(vararg courses: PlanCourse) =
        SchedulePlan(name = "My Schedule", termCode = "202710", courses = courses.toList())

    private fun readingsRequirement() = ProgramRequirements(
        CatalogYear(2024),
        CatalogProgram("Computer Science, BS", "undergraduate/cs/"),
        listOf(
            RequirementSection(
                "major",
                "Major",
                false,
                listOf(
                    RequirementGroup(
                        "readings",
                        "Readings",
                        listOf(
                            RequirementRule(
                                "readings",
                                RequirementRule.Kind.Choose(
                                    hours = 10.0,
                                    ranges = listOf(CourseRange("CS", 8000, 8999, emptyList(), "CS courses 8000-8999")),
                                ),
                                "Complete 10 semester hours",
                                hours = 10.0,
                            ),
                        ),
                    ),
                ),
            ),
        ),
        totalHours = 10.0,
    )
}
