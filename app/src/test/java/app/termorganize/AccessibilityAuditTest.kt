// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.termorganize.core.model.CourseKey
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.ui.Dark
import app.termorganize.ui.DegreeCourseRow
import app.termorganize.ui.Light
import app.termorganize.ui.SettingSwitch
import app.termorganize.ui.TermOrganizeTheme
import app.termorganize.ui.contrastRatio
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w320dp-h640dp-mdpi")
class AccessibilityAuditTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun allThemeTextPairsMeetWcagAA() {
        for ((name, scheme) in listOf("light" to Light, "dark" to Dark)) {
            val pairs = listOf(
                Triple("onSurface/surface", scheme.onSurface, scheme.surface),
                Triple("onSurface/background", scheme.onSurface, scheme.background),
                Triple("onSurfaceVariant/surface", scheme.onSurfaceVariant, scheme.surface),
                Triple("onSurfaceVariant/background", scheme.onSurfaceVariant, scheme.background),
                Triple("onSurfaceVariant/surfaceVariant", scheme.onSurfaceVariant, scheme.surfaceVariant),
                Triple("onPrimary/primary", scheme.onPrimary, scheme.primary),
                Triple("onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer),
                Triple("onSecondary/secondary", scheme.onSecondary, scheme.secondary),
                Triple("onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer),
                Triple("onTertiary/tertiary", scheme.onTertiary, scheme.tertiary),
                Triple("onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer),
                Triple("onError/error", scheme.onError, scheme.error),
                Triple("onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer),
                Triple("primary/surface", scheme.primary, scheme.surface),
                Triple("tertiary/surface", scheme.tertiary, scheme.surface),
                Triple("error/surface", scheme.error, scheme.surface),
                Triple("onSurface/surfaceContainerHigh", scheme.onSurface, scheme.surfaceContainerHigh),
                Triple("onSurfaceVariant/surfaceContainerHigh", scheme.onSurfaceVariant, scheme.surfaceContainerHigh),
            )
            for ((label, fg, bg) in pairs) {
                val ratio = contrastRatio(bg, fg)
                assertTrue("$name $label contrast $ratio:1 below 4.5:1", ratio >= 4.5f)
            }
            val outlineRatio = contrastRatio(scheme.surface, scheme.outline)
            assertTrue("$name outline/surface contrast $outlineRatio:1 below 3:1", outlineRatio >= 3f)
        }
    }

    @Test fun buttonsWithHeightInEnforceMinTouchTarget() {
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Button(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Filled button") }
                    OutlinedButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Outlined button") }
                    TextButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Text button") }
                    SettingSwitch("A setting", true) {}
                }
            }
        }
        for (label in listOf("Filled button", "Outlined button", "Text button")) {
            rule.onNodeWithText(label)
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        }
        rule.onNodeWithText("A setting").assertHeightIsAtLeast(48.dp)
    }

    @Test fun degreeRowRemoveButtonHasLabelAndMinTarget() {
        val course = DegreePlanCourse.of(CourseKey("CS", "4973"), "Seminar", 4.0)
        val plan = mutableStateOf(DegreePlan(name = "Plan", completed = listOf(course)))
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                DegreeCourseRow(plan = plan.value, course = course, onRemove = {})
            }
        }
        rule.onNodeWithContentDescription("Remove CS 4973")
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Remove CS 4973")
    }
}
