// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.data.UserBackup
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.rooms.LegalText
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class)
class AppUiTest {
    @get:Rule(order = 0)
    val fakeBannerRule = FakeBannerRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    @Test fun providerPathsNeverReachSharedJsonOrRestoredBackups() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        // Drain the Robolectric main looper as the catalog and each import return from IO.
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { model.index.value != null } }
        val uri = Uri.parse("content://test.documents/document/volumeA%3Aprivate%2Farchive%2Fsource.pdf")
        assertEquals("volumeA:private/archive/source.pdf", uri.lastPathSegment)
        val resolver = shadowOf(rule.activity.contentResolver)
        val bytes = DegreePlanPdf.render(DegreePlan(name = "Sample plan"), includeStudent = false)
        resolver.registerInputStream(uri, bytes.inputStream())
        rule.runOnIdle { model.importUri(uri) }
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.runOnIdle { model.user.value.degreePlans.any { it.name == "Sample plan" } }
        }

        fun checkExport(name: String) {
            val data = model.user.value
            rule.runOnIdle { model.exportUser() }
            val shared = File(rule.activity.cacheDir, "share/term-organize-data.json").readText()
            for (json in listOf(shared, UserJson.encode(data), UserBackup.encode(data))) {
                assertEquals(name, UserBackup.decode(json).degreePlans.last().name)
                for (fragment in listOf("importedFrom", "volumeA", "private", "archive", "source.pdf")) {
                    assertFalse(json.contains(fragment))
                }
            }
        }
        checkExport("Sample plan")

        val legacy = """{"degreePlans":[{"name":"Restored plan","importedFrom":"volumeA:private/archive/source.pdf"}]}"""
        val backup = Uri.parse("content://test.documents/document/old.json")
        resolver.registerInputStream(backup, legacy.byteInputStream())
        rule.runOnIdle { model.importUser(backup) }
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.runOnIdle { model.user.value.degreePlans.singleOrNull()?.name == "Restored plan" }
        }
        checkExport("Restored plan")
    }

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

    private fun openMore() {
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.onAllNodes(hasText("Search the catalog")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("More").performClick()
    }

    @Test fun settingsRowMentionsThePrivacyPolicy() {
        openMore()
        rule.onNodeWithText("Theme, backups, privacy and licenses").assertExists()
        rule.onNodeWithText("Theme, backups, and the license").assertDoesNotExist()
    }

    @Test fun settingsOpensTheBundledApacheLicense() {
        openMore()
        rule.onNodeWithText("Settings and legal").performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasText("Read Apache License 2.0 offline")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Read Apache License 2.0 offline").performScrollTo().performClick()
        rule.onNodeWithText("Version 2.0, January 2004", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("Version 2.0, January 2004", substring = true).assertDoesNotExist()
    }

    @Test fun settingsShowsAndOpensTheAndroidSourceOffer() {
        openMore()
        rule.onNodeWithText("Settings and legal").performClick()
        rule.onNodeWithText(LegalText.SOURCE_CODE_URL, substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("View source code").performScrollTo().performClick()

        val intent = checkNotNull(shadowOf(rule.activity).nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(LegalText.SOURCE_CODE_URL, intent.dataString)
    }
}
