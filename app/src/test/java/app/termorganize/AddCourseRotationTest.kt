// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.ui.AppModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Recreates the real activity, as rotation does. [AddCourseRestorationTest] covers the open dialog. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class AddCourseRotationTest {
    @get:Rule(order = 0)
    val database: TestRule = FreshDatabase("add-course-rotation-${UUID.randomUUID()}.db")

    @get:Rule(order = 1)
    val banner = FakeBannerRule()

    @get:Rule(order = 2)
    val rule = createEmptyComposeRule()

    @Test fun recreationKeepsTheDegreeScreen() {
        staysOnDegree(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java))
    }

    @Test fun recreationAfterADeepLinkDoesNotReturnToTheLinkedScreen() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("termorganize://schedule"))
        staysOnDegree(link.setClass(ApplicationProvider.getApplicationContext(), MainActivity::class.java))
    }

    private fun tab(label: String) =
        rule.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun staysOnDegree(intent: Intent) {
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var model: AppModel
            scenario.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }
            rule.waitUntil(90_000) { rule.runOnIdle { model.index.value != null } }
            tab("Degree").performClick()
            rule.onNodeWithText("Import PDF").assertExists()

            scenario.recreate()
            rule.waitForIdle()

            tab("Degree").assertIsSelected()
            rule.onNodeWithText("Import PDF").assertExists()
        }
    }
}
