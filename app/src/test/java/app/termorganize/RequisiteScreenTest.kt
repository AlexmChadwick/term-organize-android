// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.BannerParsers
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseDependent
import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.PrerequisiteRole
import app.termorganize.core.model.Requisite
import app.termorganize.data.WidgetFiles
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.ui.AppModel
import app.termorganize.ui.DependentList
import app.termorganize.ui.RequisiteTree
import app.termorganize.ui.TermOrganizeTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h840dp-mdpi")
class RequisiteTreeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun treeShowsRepeatsOnceAndTellsUnknownFromNone() {
        val loading = mutableStateOf(true)
        val lab = Requisite.course(CourseKey("BINF", "6250"))
        val skills = Requisite.test("Biotechnology Lab Skills", 80.0)
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Column {
                    RequisiteTree(Requisite.or(listOf(lab, lab, skills)), null, loaded = true)
                    RequisiteTree(null, null, loaded = true, loading = loading.value)
                    RequisiteTree(null, null, loaded = false, loading = loading.value)
                }
            }
        }
        compose.onAllNodesWithText("BINF 6250").assertCountEquals(1)
        compose.onNodeWithText("Biotechnology Lab Skills (minimum score 80)").assertIsDisplayed()
        compose.onNodeWithText("None listed.").assertIsDisplayed()
        compose.onNodeWithText("Loading…").assertIsDisplayed()
        compose.onAllNodesWithText("Not loaded.").assertCountEquals(0)
        compose.runOnIdle { loading.value = false }
        compose.onAllNodesWithText("Loading…").assertCountEquals(0)
        compose.onNodeWithText("Not loaded.").assertIsDisplayed()
    }

    @Test fun dependentsSayWhetherTheyNeedTheCourse() {
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Column {
                    DependentList(
                        listOf(
                            CourseDependent(CourseKey("CS", "3500"), PrerequisiteRole.REQUIRED),
                            CourseDependent(CourseKey("CS", "3000"), PrerequisiteRole.OPTION),
                        ),
                        null,
                    )
                }
            }
        }
        for (text in listOf("Required", "CS 3500", "One option", "CS 3000")) compose.onNodeWithText(text).assertIsDisplayed()
    }
}

/** The bundled ASNS 3482 lists ASNS 1150 as an option. HIST 1150 counts through cross-listing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class CrossListedPlanScreenTest {
    private val taken = CourseKey("HIST", "1150")
    private val named = CourseKey("ASNS", "1150")
    private val needs = CourseKey("ASNS", "3482")
    private val retired = CourseKey("TEST", "1150")
    private var fallOfferings: suspend () -> Set<CourseKey> = { emptySet() }

    @get:Rule(order = 0) val banner = FakeBannerRule {
        object : FakeBannerClient() {
            override suspend fun fetchOfferedCourses(term: String, courses: List<CourseKey>): Set<CourseKey> =
                if (term == "202710") fallOfferings().intersect(courses.toSet()) else emptySet()

            override suspend fun fetchCourseInfo(
                course: CourseKey, term: String, subjects: suspend () -> BannerParsers.SubjectLookup,
            ): CourseInfo? = if (course == retired && term == "202710") {
                CourseInfo(retired, "Former course", 0.0, 4.0, equivalents = listOf(named), sourceTerm = term)
            } else null
        }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Before fun freshDatabase() {
        System.setProperty("termorganize.freshdb", "1")
        System.setProperty("termorganize.dbname", "requisite-screen.db")
    }

    private fun model(): AppModel {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[AppModel::class.java] }
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { model.index.value != null } }
        assertEquals("202730", model.index.value?.term?.code)
        return model
    }

    private fun AppModel.newPlan(): String {
        addDegreePlan(false)
        compose.waitForIdle()
        return user.value.degreePlans.last().id
    }

    private fun AppModel.plan(id: String) = user.value.degreePlans.first { it.id == id }

    private fun AppModel.springPlan(completed: CourseKey, credits: Double = 4.0) {
        val id = newPlan()
        setPrimaryDegree(id)
        updateDegree(id) {
            it.copy(
                completed = listOf(DegreePlanCourse.of(completed, "", credits)),
                terms = listOf(
                    DegreePlanTerm(season = PlanSeason.SPRING, year = 2027, courses = listOf(DegreePlanCourse.of(needs, "", 4.0))),
                    DegreePlanTerm(season = PlanSeason.FALL, year = 2027),
                ),
            )
        }
    }

    @Test fun scheduleMovesLoadCrossListingsAndHistoryWithoutOpeningDegree() {
        val model = model()
        model.springPlan(taken)
        fallOfferings = { setOf(needs) }
        assertTrue(model.courseInfo.value.equivalences.isEmpty)
        assertFalse(model.offering.value.isChecked(needs))

        val moves = runBlocking { model.scheduleMoves(listOf(needs)) }
        assertEquals(listOf("Move ASNS 3482 to Fall 2027"), moves.map { it.title })
        assertEquals("Offered in Fall 2026", moves.single().reasons.first())
        assertTrue("Prerequisites still met" in moves.single().reasons)
    }

    @Test fun scheduleMovesUseBannerEquivalentsAndSkipASeasonWithNoOfferings() {
        val model = model()
        model.springPlan(retired)
        val moves = runBlocking { model.scheduleMoves(listOf(needs)) }
        assertEquals(listOf("Move ASNS 3482 to a new Spring 2028 semester"), moves.map { it.title })
        assertTrue("Prerequisites still met" in moves.single().reasons)
    }

    @Test fun scheduleCountsZeroCreditEquivalentsOnlyWhenOfferedForZero() {
        val model = model()
        model.springPlan(taken, credits = 0.0)
        assertTrue(runBlocking { model.scheduleMoves(listOf(needs)) }.isEmpty())

        model.springPlan(retired, credits = 0.0)
        val move = runBlocking { model.scheduleMoves(listOf(needs)) }.single()
        assertTrue("Prerequisites still met" in move.reasons)
    }

    @Test fun scheduleShowsTheMoveWhenHistoryArrivesAndClearsItForAnotherPrimaryPlan() {
        val model = model()
        model.springPlan(taken)
        val original = model.user.value.degreePlans.single { it.isPrimary }.id
        val other = model.newPlan()
        val requested = CompletableDeferred<Unit>()
        val history = CompletableDeferred<Set<CourseKey>>()
        fallOfferings = {
            requested.complete(Unit)
            history.await()
        }
        // A missing pinned section blocks just this course.
        model.addToPlan(needs, "missing")
        model.addToPlan(CourseKey("CS", "3000"))
        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Generate schedules").performScrollTo().performClick()

        val title = "Move ASNS 3482 to Fall 2027"
        val checking = "Checking when these courses are usually offered…"
        val ready = "Suggested moves for your degree plan"
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.waitUntil(timeoutMillis = 10_000) { requested.isCompleted }
        compose.onNodeWithText(checking).performScrollTo().assertIsDisplayed().assert(polite)
        compose.onAllNodesWithText(title).assertCountEquals(0)
        history.complete(setOf(needs))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(checking).assertCountEquals(0)
        compose.onNodeWithText(ready).assert(polite)
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Offered in Fall 2026").assertExists()
        compose.onNodeWithText("Prerequisites still met").assertExists()
        compose.runOnIdle { model.setPrimaryDegree(other) }
        compose.onAllNodesWithText(title).assertCountEquals(0)
        compose.onAllNodesWithText(ready).assertCountEquals(0)
        compose.onAllNodesWithText(checking).assertCountEquals(0)

        compose.runOnIdle {
            model.updateDegree(original) { it.copy(completed = emptyList()) }
            model.setPrimaryDegree(original)
        }
        val empty = "No moves to suggest for your degree plan."
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(empty).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(empty).assert(polite)
        compose.onAllNodesWithText(checking).assertCountEquals(0)
        compose.onAllNodesWithText(title).assertCountEquals(0)
    }

    private fun AppModel.schedule(id: String) = user.value.plans.first { it.id == id }

    private fun applyFromSchedule(title: String) {
        compose.onNodeWithText("Generate schedules").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(title).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(title).assertCountEquals(0)
    }

    private fun regenerateFindsSchedules() {
        compose.onNodeWithText("Generate schedules").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 30_000) { compose.onAllNodesWithTag("schedule-option").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Suggested moves for your degree plan").assertCountEquals(0)
    }

    @Test fun applyingAMoveTakesTheBlockerOutOfTheScheduleSoItCanBeGenerated() {
        val model = model()
        model.springPlan(taken)
        fallOfferings = { setOf(needs) }
        val algorithms = CourseKey("CS", "3000")
        model.addToPlan(needs, "missing")
        model.addToPlan(algorithms)
        val id = model.user.value.plans.single { plan -> plan.contains(needs) }.id
        model.updatePlan(id) {
            it.copy(selectedCRNs = listOf("missing", "31308"), favoriteCombinations = listOf(listOf("31308", "missing"), listOf("31308")))
        }
        compose.onNodeWithText("Schedule").performClick()
        applyFromSchedule("Move ASNS 3482 to Fall 2027")

        val terms = model.user.value.degreePlans.single { it.isPrimary }.terms
        assertEquals(listOf(emptyList(), listOf(needs)), terms.map { term -> term.courses.map { it.key } })
        val schedule = model.schedule(id)
        assertEquals(listOf(algorithms), schedule.courses.map { it.key })
        assertEquals(listOf("31308"), schedule.selectedCRNs)
        assertEquals(listOf(listOf("31308")), schedule.favoriteCombinations)
        regenerateFindsSchedules()
    }

    @Test fun movingTheOnlySelectedCourseClearsSavedWidgetMeetings() {
        val model = model()
        model.springPlan(taken)
        fallOfferings = { setOf(needs) }
        val section = model.sections(needs).first { it.weeklyMeetings.isNotEmpty() }
        model.addToPlan(needs, section.crn)
        val primary = model.user.value.plans.single { it.isPrimary }
        val earlier = SchedulePlan(name = "Fall", termCode = "202710", isPrimary = true)
        model.update { it.copy(plans = listOf(earlier) + it.plans) }
        model.publishWidget()
        val before = requireNotNull(WidgetFiles.load(compose.activity))
        assertEquals(primary.termCode, before.termCode)
        assertEquals(setOf(section.crn), before.meetings.map { it.crn }.toSet())

        val move = runBlocking { model.scheduleMoves(listOf(needs)) }.single()
        assertTrue(model.applyReorder(primary.id, move))
        assertTrue(model.schedule(primary.id).selectedCRNs.isEmpty())
        val after = requireNotNull(WidgetFiles.load(compose.activity))
        assertEquals(primary.termCode, after.termCode)
        assertTrue(after.meetings.isEmpty())
    }

    @Test fun applyingASwapChangesOnlyTheOpenNonprimarySchedule() {
        val model = model()
        model.springPlan(taken)
        fallOfferings = { setOf(needs) }
        val writing = CourseKey("ENGW", "1111")
        val degreeId = model.user.value.degreePlans.single { it.isPrimary }.id
        // A full fall leaves room for a swap but not for a move.
        model.updateDegree(degreeId) { plan ->
            val (spring, fall) = plan.terms
            plan.copy(terms = listOf(spring, fall.copy(courses = listOf(
                DegreePlanCourse.of(writing, "", 4.0),
                DegreePlanCourse.of(CourseKey("TEST", "9999"), "", 16.0),
            ))))
        }
        model.addToPlan(needs, "missing")
        val primary = model.user.value.plans.single { plan -> plan.contains(needs) }
        model.createSchedule("Backup week")
        val backup = model.user.value.plans.last()
        assertFalse(backup.isPrimary)
        model.updatePlan(backup.id) { it.copy(courses = primary.courses, selectedCRNs = listOf("missing")) }

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Backup week").performScrollTo().performClick()
        val option = runBlocking { model.scheduleMoves(listOf(needs)) }.single()
        assertEquals(listOf(writing), option.movedIn)
        applyFromSchedule(option.title)

        val (spring, fall) = model.plan(degreeId).terms
        assertEquals(listOf(writing), spring.courses.map { it.key })
        assertEquals(setOf(needs, CourseKey("TEST", "9999")), fall.courses.map { it.key }.toSet())
        val changed = model.schedule(backup.id)
        assertEquals(listOf(writing), changed.courses.map { it.key })
        assertTrue(changed.selectedCRNs.isEmpty())
        assertEquals("the primary schedule is untouched", primary, model.schedule(primary.id))
        regenerateFindsSchedules()

        val before = model.user.value
        assertFalse("a used suggestion is stale", model.applyReorder(backup.id, option))
        assertEquals(before, model.user.value)
    }

    @Test fun movesCountCrossListedCourses() {
        val model = model()
        val id = model.newPlan()
        model.updateDegree(id) {
            it.copy(
                completed = listOf(DegreePlanCourse.of(taken, "", 4.0)),
                terms = listOf(
                    DegreePlanTerm(id = "fall", season = PlanSeason.FALL, year = 2027, courses = listOf(DegreePlanCourse.of(needs, "", 4.0))),
                    DegreePlanTerm(id = "spring", season = PlanSeason.SPRING, year = 2028),
                ),
            )
        }
        compose.runOnIdle {
            model.refreshOffering(model.plan(id))
            model.refreshCourseInfo(model.plan(id))
        }
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.runOnIdle { model.offering.value.isChecked(needs) && !model.courseInfo.value.equivalences.isEmpty }
        }
        assertTrue(model.courseInfo.value.equivalences.areEquivalent(taken, named))
        val plan = model.plan(id)
        val moves = model.moveSuggestions(plan, plan.terms.first())
        assertEquals(listOf("spring"), moves.flatMap { it.moves }.map { it.to })
    }

    @Test fun onePlansDeclaredEquivalencesStayInThatPlan() {
        val model = model()
        val id = model.newPlan()
        val old = CourseKey("CS", "2510")
        val current = CourseKey("CS", "2100")
        model.updateDegree(id) { it.copy(completed = listOf(DegreePlanCourse.of(old, "", 4.0))) }
        model.addEquivalence(id, old, current, "")
        model.addEquivalence(id, current, old, "")
        model.addEquivalence(id, old, old, "")
        assertEquals("repeats and self links are ignored", 1, model.plan(id).courseEquivalences.size)

        compose.runOnIdle { model.refreshCourseInfo(model.plan(id)) }
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { !model.courseInfo.value.equivalences.isEmpty } }
        assertTrue(model.plan(id).declaredEquivalences.areEquivalent(old, current))
        assertFalse(model.courseInfo.value.equivalences.areEquivalent(old, current))
    }

    @Test fun completedCoursesAreNotFlaggedForPrerequisites() {
        val model = model()
        val id = model.newPlan()
        model.setPrimaryDegree(id)
        model.updateDegree(id) { it.copy(completed = listOf(DegreePlanCourse.of(needs, "", 4.0))) }
        compose.onNodeWithText("Degree").performClick()
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("ASNS 3482").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Needs", substring = true).assertCountEquals(0)

        model.updateDegree(id) {
            it.copy(completed = emptyList(), terms = listOf(DegreePlanTerm(season = PlanSeason.FALL, year = 2027, courses = listOf(DegreePlanCourse.of(needs, "", 4.0)))))
        }
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodesWithText("Needs", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}
