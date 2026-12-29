// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.termorganize.core.banner.FakeBannerRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class)
class AppUiTest {
    @get:Rule(order = 0)
    val fakeBannerRule = FakeBannerRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    @Test fun homeShowsTheDisclaimerAndOpensSearch() {
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.onAllNodes(hasText("—")).fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodes(hasText("Search the catalog")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodes(hasText("Spring 2027"))[0].assertIsDisplayed()
        rule.onNodeWithText("Unofficial, not affiliated with Northeastern University or Sandbox.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Search the catalog").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasText("Course, professor, CRN, or shorthand")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("search-field").performTextInput("CS 3000")
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasText("CS 3000", substring = true)).fetchSemanticsNodes().size > 1
        }
        rule.onNodeWithText("Algorithms", substring = true).assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class SettingsRowTest {
    @get:Rule(order = 0)
    val fakeBannerRule = FakeBannerRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    @Test fun settingsRowMentionsThePrivacyPolicy() {
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.onAllNodes(hasText("Search the catalog")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Theme, backups, privacy and licenses").assertExists()
        rule.onNodeWithText("Theme, backups, and the license").assertDoesNotExist()
    }
}
