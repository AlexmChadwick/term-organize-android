// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseKey
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Recreates the real activity, as rotation does, with the add-course dialog open. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class AddCourseRotationTest {
    @get:Rule(order = 0)
    val database: TestRule = FreshDatabase("add-course-rotation-${UUID.randomUUID()}.db")

    @get:Rule(order = 1)
    val banner = FakeBannerRule()

    @get:Rule(order = 2)
    val rule = createEmptyComposeRule()

    @Test fun recreationKeepsTheDegreeScreenDialogAndQuery() {
        rotate(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java))
    }

    @Test fun recreationAfterADeepLinkDoesNotReturnToTheLinkedScreen() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("termorganize://schedule"))
        rotate(link.setClass(ApplicationProvider.getApplicationContext(), MainActivity::class.java))
    }

    private fun tab(label: String) =
        rule.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun rotate(intent: Intent) {
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var model: AppModel
            scenario.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }
            rule.waitUntil(90_000) { rule.runOnIdle { model.index.value != null } }
            rule.runOnIdle {
                model.addDegreePlan()
                val id = model.user.value.degreePlans.single().id
                model.addTerm(id, PlanSeason.FALL, 2026)
                model.addTerm(id, PlanSeason.SPRING, 2027)
                model.duplicateDegree(id)
            }
            val (primary, copy) = model.user.value.degreePlans
            tab("Degree").performClick()
            rule.onNodeWithText(copy.name).performScrollTo().performClick()
            rule.onAllNodesWithTag("add-course-button")[1].performScrollTo().performClick()
            rule.onNodeWithTag("add-course-field").performTextReplacement("ZZZZ 9999")

            scenario.recreate()
            rule.waitForIdle()

            rule.onNodeWithText("Add course to Spring 2027").assertExists()
            rule.onNodeWithTag("add-course-field").assert(hasText("ZZZZ 9999"))
            tab("Degree").assertIsSelected()
            rule.onNodeWithText(copy.name).assertIsSelected()
            rule.mainClock.advanceTimeBy(300)
            rule.waitUntil(60_000) { rule.onAllNodesWithTag("add-by-code").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("add-by-code").performClick()
            val plans = model.user.value.degreePlans
            assertEquals(primary, plans.first())
            assertTrue(plans.last().terms.first().courses.isEmpty())
            assertEquals(CourseKey("ZZZZ", "9999"), plans.last().terms.last().courses.single().key)
        }
    }
}
