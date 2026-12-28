// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseDependent
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.PrerequisiteRole
import app.termorganize.core.model.Requisite
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.ui.AppModel
import app.termorganize.ui.DependentList
import app.termorganize.ui.RequisiteTree
import app.termorganize.ui.TermOrganizeTheme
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
        val lab = Requisite.course(CourseKey("BINF", "6250"))
        val skills = Requisite.test("Biotechnology Lab Skills", 80.0)
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Column {
                    RequisiteTree(Requisite.or(listOf(lab, lab, skills)), null, loaded = true)
                    RequisiteTree(null, null, loaded = true)
                    RequisiteTree(null, null, loaded = false)
                }
            }
        }
        compose.onAllNodesWithText("BINF 6250").assertCountEquals(1)
        compose.onNodeWithText("Biotechnology Lab Skills (minimum score 80)").assertIsDisplayed()
        compose.onNodeWithText("None listed.").assertIsDisplayed()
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

/** HIST 1150 and ASNS 1150 are one cross-listed course in the bundled term, and ASNS 3482 names only the second. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class CrossListedPlanScreenTest {
    @get:Rule(order = 0) val banner = FakeBannerRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    private val taken = CourseKey("HIST", "1150")
    private val named = CourseKey("ASNS", "1150")
    private val needs = CourseKey("ASNS", "3482")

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
