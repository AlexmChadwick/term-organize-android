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
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserBackup
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.rooms.LegalText
import app.termorganize.ui.AppModel
import app.termorganize.work.runSeatCheck
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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

    @Test fun planImportsDropStudentHeadersBeforeStorageAndSharing() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(60_000) { rule.runOnIdle { model.index.value != null } }
        val resolver = shadowOf(rule.activity.contentResolver)
        val pdf = Uri.parse("content://test.documents/document/plan.pdf")
        val input = """
            %PDF-1.4
            stream
            (Student: NAME_MARKER) Tj
            (Student ID: ID_MARKER) Tj
            (Degree Audit Plan Name: Imported) Tj
            endstream
        """.trimIndent()
        resolver.registerInputStream(pdf, input.byteInputStream())
        rule.runOnIdle { model.importUri(pdf) }

        fun checkPlan(name: String) {
            rule.waitUntil(15_000) { rule.runOnIdle { model.user.value.degreePlans.singleOrNull()?.name == name } }
            val data = model.user.value
            rule.runOnIdle {
                model.exportUser()
                model.exportPlanPdf(data.degreePlans.single())
            }
            val dir = File(rule.activity.cacheDir, "share")
            val json = File(dir, "term-organize-data.json").readText()
            val exported = dir.listFiles()!!.single { it.name.startsWith(name) && it.extension == "pdf" }
            val text = checkNotNull(DegreePlanPdf.textFrom(exported.readBytes()))
            assertTrue(text.contains(name))
            assertEquals(name, UserBackup.decode(json).degreePlans.single().name)
            for (output in listOf(UserJson.encode(data), UserBackup.encode(data), json, text)) {
                for (fragment in listOf("NAME_MARKER", "ID_MARKER", "studentName", "studentID", "Student:")) {
                    assertFalse(output.contains(fragment))
                }
            }
        }
        checkPlan("Imported")

        val backup = Uri.parse("content://test.documents/document/backup.json")
        val legacy = """{"degreePlans":[{"name":"Restored","studentName":"NAME_MARKER","studentID":"ID_MARKER"}]}"""
        resolver.registerInputStream(backup, legacy.byteInputStream())
        rule.runOnIdle { model.importUser(backup) }
        checkPlan("Restored")
    }

    @Test fun editingAnOpenPlanPreservesWorkerResultsAndDoesNotRepeatAlerts() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(60_000) { rule.runOnIdle { model.index.value != null } }
        val section = CourseSection("12345", "CS", "3000", seatCapacity = 20)
        val banner = BannerProvider {
            object : FakeBannerClient() {
                override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>) =
                    listOf(section.copy(seatsRemaining = 1, seatCapacity = 21, waitlistRemaining = 3))
            }
        }
        val database = AppDatabase.create(rule.activity.application)
        val dao = database.userDao()
        fun stored() = runBlocking { dao.get()?.let { UserJson.decode(it.json) } }
        var alerts = 0
        fun checkSeats() = runBlocking { runSeatCheck(database, banner) { _, _ -> alerts++ } }
        try {
            rule.runOnIdle { model.watch(section, "Test course") }
            rule.waitUntil(15_000) { stored()?.watchlist?.size == 1 }
            checkSeats()
            val checked = stored()!!.watchlist.single()
            assertNotNull(checked.lastNotifiedAt)
            assertEquals(1, alerts)

            rule.runOnIdle {
                model.createSchedule("Edited")
                model.rememberSearch("CS 3000")
            }
            rule.waitUntil(15_000) { stored()?.searchHistory?.firstOrNull() == "CS 3000" }
            assertEquals("Edited", stored()!!.plans.single().name)
            assertEquals(checked, stored()!!.watchlist.single())
            rule.waitUntil(15_000) { rule.runOnIdle { model.user.value.watchlist.single() == checked } }
            checkSeats()
            assertEquals(1, alerts)
            rule.runOnIdle { model.removeWatch(checked.id) }
            rule.waitUntil(15_000) { stored()?.watchlist?.isEmpty() == true }
        } finally {
            database.close()
        }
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
