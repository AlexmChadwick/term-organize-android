// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.termorganize.core.model.CourseKey
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.ui.CreditStepper
import app.termorganize.ui.DegreeCourseRow
import app.termorganize.ui.SettingSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w320dp-h640dp-mdpi")
class ControlAccessibilityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun settingHasOneLabeledSwitchAcrossTheRow() {
        val checked = mutableStateOf(false)
        rule.setContent {
            Column(Modifier.width(240.dp)) {
                SettingSwitch("Show weekends", checked.value, "weekends") { checked.value = it }
            }
        }
        rule.onAllNodes(isToggleable(), useUnmergedTree = true).assertCountEquals(1)
        val row = rule.onNodeWithTag("weekends")
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertTextEquals("Show weekends").assertIsOff()
            .assertWidthIsAtLeast(240.dp).assertHeightIsAtLeast(48.dp)
            .performClick()
        row.assertIsOn()
    }

    @Test fun bothCreditButtonsKeepTheirTargetsWhenLabelWraps() {
        rule.setContent {
            Column(Modifier.width(176.dp)) {
                CreditStepper("CS 8982", 4.0, 1.0, 8.0) {}
            }
        }
        for (label in listOf("Fewer credits for CS 8982", "More credits for CS 8982")) {
            val button = rule.onNodeWithContentDescription(label)
            button.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
            val bounds = button.getUnclippedBoundsInRoot()
            val center = (bounds.left + bounds.right) / 2
            assertTrue("$label outside row $bounds", center in 24.dp..152.dp)
        }
    }

    @Test fun duplicateRowsNameTheirOwnActionsAndReportCreditChangesAtTheLimits() {
        val first = DegreePlanCourse.of(CourseKey("CS", "4973"), "Seminar", 1.0, creditLow = 1.0, creditHigh = 2.0)
        val second = first.copy(id = "second")
        val plan = mutableStateOf(DegreePlan(name = "Seminars", completed = listOf(first, second)))
        val removed = mutableListOf<String>()
        rule.setContent {
            Column {
                plan.value.completed.forEach { course ->
                    DegreeCourseRow(
                        plan = plan.value,
                        course = course,
                        onSetCredits = { credits ->
                            plan.value = plan.value.copy(completed = plan.value.completed.map {
                                if (it.id == course.id) it.copy(credits = credits) else it
                            })
                        },
                        onRemove = { removed += course.id },
                    )
                }
            }
        }
        val oneCredit = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 credit")
        val twoCredits = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "2 credits")
        val more = rule.onNodeWithContentDescription("More credits for CS 4973 (2)")
        val fewer = rule.onNodeWithContentDescription("Fewer credits for CS 4973 (2)")
        fewer.assertIsNotEnabled().assert(oneCredit)
        more.assertIsEnabled().performClick()
        more.assertIsNotEnabled().assert(twoCredits)
        fewer.assertIsEnabled().assert(twoCredits)
        rule.onNodeWithContentDescription("More credits for CS 4973").assertIsEnabled().assert(oneCredit)
        rule.onNodeWithContentDescription("Remove CS 4973 (2)").assertTextEquals("Remove").performClick()
        assertEquals(listOf(second.id), removed)
    }
}
