// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.BannerParsers
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.Requisite
import app.termorganize.core.model.Term
import app.termorganize.core.model.CourseKey
import app.termorganize.data.AppDatabase
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.schedule.ScheduleNoResultsText
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.rules.ExternalResource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Drives the real TermOrganizeRoot on the bundled catalogs, so hoisted Schedule state is exercised where it lives. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class ScheduleRootTest {
    private val fallOnly = CourseKey("ZZQA", "9001")
    private val unavailable = CourseKey("ZZQA", "9000")
    private val missingPrerequisite = CourseKey("ZZQA", "9002")
    private val needsEquivalent = CourseKey("ZZQA", "9003")
    private val completed = CourseKey("ZZQA", "1000")
    private val equivalent = CourseKey("ZZQA", "1001")
    private val stalled = CourseKey("ZZQA", "9004")
    private var summerResponse: CompletableDeferred<Unit>? = null
    private val terms = mutableListOf(
        Term("202730", "Spring 2027 Semester"), Term("202710", "Fall 2026 Semester"), Term("202650", "Summer Full 2026 Semester"),
    )
    private var newestResponse: CompletableDeferred<Unit>? = null
    private val stalledOfferingStarted = CompletableDeferred<Unit>()
    private val partner = CourseKey("AACE", "6000")
    private val requests = java.util.concurrent.CopyOnWriteArrayList<List<CourseKey>>()

    @get:Rule(order = 0)
    val database: ExternalResource = object : ExternalResource() {
        private val property = "termorganize.dbname"
        private val previous = System.getProperty(property)

        override fun before() {
            System.setProperty(property, "schedule-root.db")
        }

        override fun after() {
            if (previous == null) System.clearProperty(property) else System.setProperty(property, previous)
        }
    }

    @get:Rule(order = 1)
    val fakeBannerRule = FakeBannerRule {
        object : FakeBannerClient() {
            override suspend fun fetchTerms(): List<Term> = terms.toList()

            override suspend fun fetchOfferedCourses(term: String, courses: List<CourseKey>): Set<CourseKey> {
                requests.add(courses)
                if (term == "202650") summerResponse?.await()
                if (term == "202750") newestResponse?.await()
                if (stalled in courses) {
                    stalledOfferingStarted.complete(Unit)
                    awaitCancellation()
                }
                return if (term == "202710") courses.intersect(setOf(fallOnly, missingPrerequisite, needsEquivalent)) else emptySet()
            }

            override suspend fun fetchCourseInfo(
                course: CourseKey, term: String, subjects: suspend () -> BannerParsers.SubjectLookup,
            ): CourseInfo? = when (course) {
                fallOnly -> CourseInfo(course, "Fall course", sourceTerm = term)
                completed -> CourseInfo(course, "Completed", equivalents = listOf(equivalent), sourceTerm = term)
                needsEquivalent -> CourseInfo(course, "Advanced", prerequisites = Requisite.CourseReq(equivalent), sourceTerm = term)
                missingPrerequisite -> CourseInfo(course, "Blocked", prerequisites = Requisite.CourseReq(unavailable), sourceTerm = term)
                stalled -> awaitCancellation()
                else -> null
            }
        }
    }

    @get:Rule(order = 2)
    val rule = createAndroidComposeRule<MainActivity>()

    private lateinit var model: AppModel

    private fun assertPlansSaved() {
        val expected = model.user.value
        val db = AppDatabase.create(rule.activity)
        try {
            rule.waitUntil(timeoutMillis = 10_000) {
                val saved = runBlocking(Dispatchers.IO) { db.userDao().get()?.let { UserJson.decode(it.json) } }
                saved != null && saved.plans == expected.plans && saved.degreePlans == expected.degreePlans
            }
        } finally {
            db.close()
        }
    }

    private fun hasNode(matcher: SemanticsMatcher) = rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** The bottom bar or rail item for a tab: matched by label and Role.Tab, so a page heading with the same text never matches. */
    private fun navItem(label: String) =
        rule.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun openSchedule() {
        rule.waitUntil(timeoutMillis = 90_000) { hasNode(hasText("Search the catalog")) && !hasNode(hasText("\u2014")) }
        model = ViewModelProvider(rule.activity)[AppModel::class.java]
        model.addToPlan(CourseKey("CS", "3000"))
        model.addToPlan(CourseKey("AACE", "6000"), "35746")
        rule.onNodeWithText("Schedule").performClick()
        rule.waitUntil(timeoutMillis = 10_000) { hasNode(hasText("Generate schedules")) }
    }

    private fun generate() {
        rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 10_000) { hasNode(hasTestTag("schedule-option")) }
    }

    private fun options() = rule.onAllNodesWithTag("schedule-option").fetchSemanticsNodes().size

    @Test fun choosingAnotherGeneratedOptionKeepsTheListAndSavesItsSections() {
        openSchedule()
        val plan = model.user.value.plans.single()
        val choices = model.generate(plan).schedules
        generate()
        val shown = options()
        assertTrue(shown >= 2)
        assertTrue(choices[0].crns != choices[1].crns)
        for (i in 0..1) {
            rule.onNodeWithText("Option ${i + 1}").performScrollTo().performClick()
            rule.waitForIdle()
            assertEquals(shown, options())
            assertEquals(choices[i].crns, model.user.value.plans.single().selectedCRNs)
            assertPlansSaved()
        }
        model.forgetSections(plan.id, choices[1].crns - "35746")
        rule.waitForIdle()
        assertEquals(0, options())
    }

    @Test fun generatorExplainsEachBlockedCourseEvenWhenNoAlternativeFits() {
        openSchedule()
        val term = model.index.value!!.term.name
        val plan = model.user.value.plans.single()
        model.updatePlan(plan.id) {
            it.copy(
                courses = listOf(
                    PlanCourse(CourseKey("AACE", "6000"), crn = "00000"),
                    PlanCourse(CourseKey("ZZZZ", "9999")),
                    PlanCourse(CourseKey("CS", "3000")),
                ),
                selectedCRNs = listOf("00000"),
                filters = it.filters.copy(minSeats = Int.MAX_VALUE),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
        rule.onNodeWithText("CRN 00000 is unavailable").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("ZZZZ 9999 isn’t offered in $term").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("No CS 3000 sections left").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("AACE 6000 isn’t offered in $term").assertDoesNotExist()
        assertEquals(0, options())
        rule.onNodeWithContentDescription("Remove CRN 00000").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(null, model.user.value.plans.single().courses.first().manualCRN)
        rule.onNodeWithText("CRN 00000 is unavailable").assertDoesNotExist()
    }

    @Test fun applyingAMoveUpdatesTheScheduleAndShowsWhenHistoryIsUnknown() {
        openSchedule()
        val blocked = CourseKey("ZZZZ", "9999")
        val term = model.index.value!!.term
        val season = PlanSeason.entries.first { DegreePlanTerm(season = it, year = term.calendarYear).matches(term) }
        val origin = DegreePlanTerm(season = season, year = term.calendarYear, courses = listOf(DegreePlanCourse.of(blocked, "Blocked", 4.0)))
        val later = DegreePlanTerm(season = PlanSeason.WINTER, year = term.calendarYear + 1)
        val planId = model.user.value.plans.single().id
        model.update { it.copy(degreePlans = listOf(DegreePlan(name = "Degree", isPrimary = true, terms = listOf(origin, later)))) }
        model.updatePlan(planId) {
            it.copy(
                courses = it.courses + PlanCourse(blocked, crn = "00000"),
                selectedCRNs = it.selectedCRNs + "00000",
                favoriteCombinations = listOf(listOf("35746", "00000"), listOf("35746")),
            )
        }
        val before = model.user.value
        rule.waitForIdle()
        rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 10_000) { hasNode(hasText(ScheduleNoResultsText.UNKNOWN_HISTORY)) }
        rule.onNodeWithText(ScheduleNoResultsText.UNKNOWN_HISTORY).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Offering history unknown").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Move ZZZZ 9999 to ${later.shortName}").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(hasText("Moved ZZZZ 9999 to ${later.shortName}") and polite).assertExists()
        assertEquals(
            listOf(CourseKey("CS", "3000"), CourseKey("AACE", "6000")),
            model.user.value.plans.single().courses.map { it.key },
        )
        assertEquals(listOf(blocked), model.user.value.degreePlans.single().terms.last().courses.map { it.key })
        assertEquals(listOf("35746"), model.user.value.plans.single().selectedCRNs)
        assertEquals(listOf(listOf("35746")), model.user.value.plans.single().favoriteCombinations)
        assertPlansSaved()
        generate()
        rule.onNodeWithText("Undo move").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(before, model.user.value)
        assertEquals(0, options())
        assertPlansSaved()
    }

    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun movePlan(vararg keys: CourseKey) = DegreePlan(
        name = "Degree", isPrimary = true,
        terms = listOf(
            DegreePlanTerm(
                season = PlanSeason.SPRING, year = 2027,
                courses = keys.map { DegreePlanCourse.of(it, it.description, 3.0) },
            ),
            DegreePlanTerm(season = PlanSeason.FALL, year = 2027),
        ),
    )

    @Test fun moveLookupAnnouncesLoadingAndTheNumberOfSuggestions() {
        openSchedule()
        val response = CompletableDeferred<Unit>()
        summerResponse = response
        val plan = model.user.value.plans.single().let { it.copy(courses = it.courses + PlanCourse(fallOnly)) }
        model.update { it.copy(plans = listOf(plan), degreePlans = listOf(movePlan(fallOnly))) }
        rule.waitForIdle()
        try {
            rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
            rule.onNode(hasText("Checking course offerings and prerequisites…") and polite).assertExists()
        } finally {
            response.complete(Unit)
        }
        rule.waitUntil(timeoutMillis = 10_000) { hasNode(hasText("Move ZZQA 9001 to Fall 2027")) }
        rule.onNode(hasText("1 move suggested.") and polite).assertExists()
    }

    @Test fun aStalledCourseCannotEraseKnownPrerequisitesAndEquivalences() {
        openSchedule()
        val index = model.index.value!!
        val blocking = listOf(missingPrerequisite, needsEquivalent)
        val plan = model.user.value.plans.single().copy(courses = blocking.map { PlanCourse(it) }, selectedCRNs = emptyList())
        val degree = movePlan(missingPrerequisite, needsEquivalent).copy(
            completed = listOf(DegreePlanCourse.of(completed, "Completed", 3.0)),
        )
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            model.update { it.copy(plans = listOf(plan), degreePlans = listOf(degree)) }
            val known = model.scheduleMoves(plan, degree, index, blocking, dispatcher)
            assertEquals(listOf(needsEquivalent), known.options.single().movedAway)
            val expanded = degree.copy(completed = degree.completed + DegreePlanCourse.of(stalled, "Pending", 3.0))
            model.update { it.copy(degreePlans = listOf(expanded)) }
            val result = model.scheduleMoves(plan, expanded, index, blocking, dispatcher)
            assertEquals(listOf(needsEquivalent), result.options.single().movedAway)
            assertTrue("Prerequisites still met" in result.options.single().reasons)
        }
    }

    @Test fun aStalledSummerLookupKeepsTheFallOfferingAnswer() {
        openSchedule()
        val index = model.index.value!!
        val plan = model.user.value.plans.single().copy(courses = listOf(PlanCourse(fallOnly)), selectedCRNs = emptyList())
        val degree = movePlan(fallOnly)
        model.update { it.copy(plans = listOf(plan), degreePlans = listOf(degree)) }
        summerResponse = CompletableDeferred()
        runTest {
            val result = model.scheduleMoves(plan, degree, index, listOf(fallOnly), StandardTestDispatcher(testScheduler))
            assertTrue(result.historyKnown)
            assertTrue("Offered in Fall 2026" in result.options.single().reasons)
        }
    }

    @Test fun aStalledNewestTermKeepsCachedOlderTerms() {
        terms.add(0, Term("202750", "Summer Full 2027 Semester"))
        openSchedule()
        val index = model.index.value!!
        val plan = model.user.value.plans.single().copy(courses = listOf(PlanCourse(fallOnly)), selectedCRNs = emptyList())
        val degree = movePlan(fallOnly)
        model.update { it.copy(plans = listOf(plan), degreePlans = listOf(degree)) }
        newestResponse = CompletableDeferred<Unit>().apply { completeExceptionally(java.io.IOException("unreachable")) }
        runBlocking { model.scheduleMoves(plan, degree, index, listOf(fallOnly)) }
        newestResponse = CompletableDeferred()
        runTest {
            val result = model.scheduleMoves(plan, degree, index, listOf(fallOnly), StandardTestDispatcher(testScheduler))
            assertTrue(result.historyKnown)
            assertTrue("Offered in Fall 2026" in result.options.single().reasons)
        }
    }

    @Test fun cachedTermsAnswerWhileTheDegreeLookupHoldsTheLock() {
        openSchedule()
        val index = model.index.value!!
        val plan = model.user.value.plans.single().copy(courses = listOf(PlanCourse(fallOnly)), selectedCRNs = emptyList())
        val degree = movePlan(fallOnly)
        model.update { it.copy(plans = listOf(plan), degreePlans = listOf(degree)) }
        runBlocking { model.scheduleMoves(plan, degree, index, listOf(fallOnly)) }
        rule.runOnIdle { model.refreshOffering(movePlan(fallOnly, stalled)) }
        rule.waitUntil(timeoutMillis = 10_000) { stalledOfferingStarted.isCompleted }
        runTest {
            val result = model.scheduleMoves(plan, degree, index, listOf(fallOnly), StandardTestDispatcher(testScheduler))
            assertTrue(result.historyKnown)
            assertTrue("Offered in Fall 2026" in result.options.single().reasons)
        }
    }

    @Test fun directScheduleEntryChecksHistoryAndPrerequisitesBeforeOfferingASwap() {
        openSchedule()
        val origin = DegreePlanTerm(
            season = PlanSeason.SPRING, year = 2027,
            courses = listOf(unavailable, fallOnly).map { DegreePlanCourse.of(it, it.description, 3.0) },
        )
        val later = DegreePlanTerm(
            season = PlanSeason.FALL, year = 2027,
            courses = listOf(DegreePlanCourse.of(partner, "Partner", 3.0), DegreePlanCourse.of(null, "Other credits", 17.0)),
        )
        val degree = DegreePlan(name = "Degree", isPrimary = true, terms = listOf(origin, later))
        val plan = model.user.value.plans.single().copy(
            courses = listOf(PlanCourse(unavailable), PlanCourse(fallOnly), PlanCourse(CourseKey("CS", "3000"))),
            selectedCRNs = emptyList(),
        )
        model.update { it.copy(degreePlans = listOf(degree), plans = listOf(plan)) }
        rule.waitForIdle()
        rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
        val swap = "Move ZZQA 9001 to Fall 2027 and AACE 6000 to Spring 2027"
        rule.waitUntil(timeoutMillis = 15_000) { hasNode(hasText(swap)) }
        rule.onNodeWithText("Move ZZQA 9000", substring = true).assertDoesNotExist()
        rule.onNodeWithText("ZZQA 9001: no prerequisites").assertExists()
        assertEquals(listOf(listOf(unavailable, fallOnly), listOf(partner)), requests.distinct())
        rule.onNodeWithText(swap).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(unavailable, CourseKey("CS", "3000"), partner), model.user.value.plans.single().courses.map { it.key })
        assertEquals(listOf(unavailable, partner), model.user.value.degreePlans.single().terms.first().courses.map { it.key })
        assertPlansSaved()
        rule.onNodeWithText("Undo move").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(plan, model.user.value.plans.single())
        assertEquals(degree, model.user.value.degreePlans.single())
        assertPlansSaved()
    }

    @Test fun movesFromAnOlderScheduleOrDegreePlanCannotOverwriteEdits() {
        openSchedule()
        val index = model.index.value!!
        val plan = model.user.value.plans.single().let { it.copy(courses = it.courses + PlanCourse(fallOnly)) }
        val degree = DegreePlan(
            name = "Degree", isPrimary = true,
            terms = listOf(
                DegreePlanTerm(season = PlanSeason.SPRING, year = 2027, courses = listOf(DegreePlanCourse.of(fallOnly, "Fall", 3.0))),
                DegreePlanTerm(season = PlanSeason.FALL, year = 2027),
            ),
        )
        model.update { it.copy(plans = listOf(plan), degreePlans = listOf(degree)) }
        val option = runBlocking { model.scheduleMoves(plan, degree, index, listOf(fallOnly)) }.options.single()
        assertEquals(listOf(listOf(fallOnly)), requests.distinct())
        model.updatePlan(plan.id) { it.copy(courses = it.courses.dropLast(1)) }
        val edited = model.user.value
        assertNull(model.applyReorder(plan, degree, index, option))
        assertEquals(edited, model.user.value)
        assertPlansSaved()

        model.update { it.copy(plans = listOf(plan), degreePlans = listOf(degree.copy(name = "Edited"))) }
        val renamed = model.user.value
        assertNull(model.applyReorder(plan, degree, index, option))
        assertEquals(renamed, model.user.value)
        assertPlansSaved()
    }

    @Test fun untimedRowBackReturnsToScheduleWithPlanStateKept() {
        openSchedule()
        rule.onNodeWithText("New plan").performTextInput("Kept draft")
        generate()
        val shown = options()
        rule.onNodeWithTag("untimed-row").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 10_000) { hasNode(hasTestTag("back")) }
        navItem("Schedule").assertIsSelected()
        navItem("Search").assertIsNotSelected()
        rule.onNodeWithTag("back").performClick()
        rule.waitUntil(timeoutMillis = 10_000) { hasNode(hasText("Generate schedules")) }
        navItem("Schedule").assertIsSelected()
        navItem("Search").assertIsNotSelected()
        rule.onNode(hasText("Schedule") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Kept draft").assertExists()
        assertEquals(shown, options())
    }

    @Test fun generatedOptionsAreDroppedWhenThePlanChangesAndCannotWriteOldCrns() {
        openSchedule()
        generate()
        val plan = model.user.value.plans.single()
        val before = plan.selectedCRNs
        model.setFilters(plan.id, plan.filters.copy(hideFullSections = !plan.filters.hideFullSections))
        rule.waitForIdle()
        assertEquals(0, options())
        assertEquals(before, model.user.value.plans.single().selectedCRNs)
    }

    @Test fun scheduleRemovalNamesTheCourseAndItsPinnedSection() {
        openSchedule()
        rule.onNodeWithContentDescription("Remove CS 3000").assertExists()
        rule.onNodeWithContentDescription("Remove AACE 6000 · CRN 35746")
            .performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(CourseKey("CS", "3000")), model.user.value.plans.single().courses.map { it.key })
    }
}
