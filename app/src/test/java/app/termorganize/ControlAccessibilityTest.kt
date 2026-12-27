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
import app.termorganize.ui.CreditStepper
import app.termorganize.ui.SettingSwitch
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
                CreditStepper(4.0, 1.0, 8.0) {}
            }
        }
        for (label in listOf("Fewer credits", "More credits")) {
            val button = rule.onNodeWithContentDescription(label)
            button.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
            val bounds = button.getUnclippedBoundsInRoot()
            val center = (bounds.left + bounds.right) / 2
            assertTrue("$label outside row $bounds", center in 24.dp..152.dp)
        }
    }
}
