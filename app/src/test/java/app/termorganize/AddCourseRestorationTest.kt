// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.appBannerProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseKey
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserRow
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.ui.AppModel
import app.termorganize.ui.LocalAddCourseFrame
import app.termorganize.ui.TermOrganizeRoot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Restores the whole app root, route included, with add course open. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class AddCourseRestorationTest {
    @get:Rule(order = 0)
    val database: TestRule = FreshDatabase("add-course-restore-${UUID.randomUUID()}.db")

    @get:Rule(order = 1)
    val banner = FakeBannerRule()

    @get:Rule(order = 2)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun restoringTheRootKeepsTheScreenPlanSemesterAndQuery() {
        val model = rule.runOnUiThread {
            val factory = ViewModelProvider.AndroidViewModelFactory(rule.activity.application)
            ViewModelProvider(rule.activity, factory)[AppModel::class.java]
        }
        // A launch route that differs from the screen in use, as after a deep link.
        val startRoute = mutableStateOf("schedule")
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            CompositionLocalProvider(LocalAddCourseFrame provides { _, _, content -> content() }) {
                TermOrganizeRoot(model, startRoute.value, onImportPdf = {}, onImportJson = {})
            }
        }
        rule.waitUntil(90_000) { rule.runOnIdle { model.index.value != null } }
        rule.runOnIdle {
            model.addDegreePlan()
            val id = model.user.value.degreePlans.single().id
            model.addTerm(id, PlanSeason.FALL, 2026)
            model.addTerm(id, PlanSeason.SPRING, 2027)
            model.duplicateDegree(id)
        }
        val (primary, copy) = model.user.value.degreePlans
        val degree = rule.onNode(hasText("Degree") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        degree.performClick()
        rule.onNodeWithText(copy.name).performScrollTo().performClick()
        rule.onAllNodesWithTag("add-course-button")[1].performScrollTo().performClick()
        rule.onNodeWithTag("add-course-field").performTextReplacement("ZZZZ 9999")

        restoration.emulateSavedInstanceStateRestore()

        degree.assertIsSelected()
        rule.onNodeWithText(copy.name).assertIsSelected()
        rule.onNodeWithTag("add-course-field").assert(hasText("ZZZZ 9999"))
        rule.mainClock.advanceTimeBy(300)
        rule.waitUntil(60_000) { rule.onAllNodesWithTag("add-by-code").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("add-by-code").performScrollTo().performClick()
        val plans = model.user.value.degreePlans
        assertEquals(primary, plans.first())
        assertTrue(plans.last().terms.first().courses.isEmpty())
        assertEquals(CourseKey("ZZZZ", "9999"), plans.last().terms.last().courses.single().key)
    }

    @Test fun restoringWaitsForStoredPlansBeforeReconcilingSavedDialogState() {
        val initialModel = rule.runOnUiThread {
            val factory = ViewModelProvider.AndroidViewModelFactory(rule.activity.application)
            ViewModelProvider(rule.activity, factory)[AppModel::class.java]
        }
        val model = mutableStateOf(initialModel)
        val startRoute = mutableStateOf("schedule")
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            CompositionLocalProvider(LocalAddCourseFrame provides { _, _, content -> content() }) {
                TermOrganizeRoot(model.value, startRoute.value, onImportPdf = {}, onImportJson = {})
            }
        }
        rule.waitUntil(90_000) {
            rule.runOnIdle { initialModel.userLoaded.value && initialModel.index.value != null }
        }
        rule.runOnIdle {
            initialModel.addDegreePlan()
            val id = initialModel.user.value.degreePlans.single().id
            initialModel.addTerm(id, PlanSeason.FALL, 2026)
            initialModel.addTerm(id, PlanSeason.SPRING, 2027)
            initialModel.duplicateDegree(id)
        }
        val (primary, copy) = initialModel.user.value.degreePlans
        val degree = rule.onNode(hasText("Degree") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        degree.performClick()
        rule.onNodeWithText(copy.name).performScrollTo().performClick()
        rule.onAllNodesWithTag("add-course-button")[1].performScrollTo().performClick()
        rule.onNodeWithTag("add-course-field").performTextReplacement("ZZZZ 9999")
        runBlocking {
            AppDatabase.create(rule.activity.application).userDao().upsert(
                UserRow(json = UserJson.encode(initialModel.user.value)),
            )
        }

        val allowUserLoad = CompletableDeferred<Unit>()
        val delayedModel = AppModel(
            rule.activity.application,
            appBannerProvider(),
            beforeUserDataLoad = { allowUserLoad.await() },
        )
        model.value = delayedModel
        restoration.emulateSavedInstanceStateRestore()

        degree.assertIsSelected()
        rule.onNodeWithText(copy.name).assertIsSelected()
        rule.onNodeWithTag("add-course-field").assert(hasText("ZZZZ 9999"))

        allowUserLoad.complete(Unit)
        rule.waitUntil(90_000) {
            rule.runOnIdle { delayedModel.userLoaded.value && delayedModel.index.value != null }
        }
        rule.onNodeWithText(copy.name).assertIsSelected()
        rule.onNodeWithTag("add-course-field").assert(hasText("ZZZZ 9999"))
        rule.mainClock.advanceTimeBy(300)
        rule.waitUntil(60_000) { rule.onAllNodesWithTag("add-by-code").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("add-by-code").performScrollTo().performClick()
        val plans = delayedModel.user.value.degreePlans
        assertEquals(primary, plans.first())
        assertTrue(plans.last().terms.first().courses.isEmpty())
        assertEquals(CourseKey("ZZZZ", "9999"), plans.last().terms.last().courses.single().key)
    }
}
