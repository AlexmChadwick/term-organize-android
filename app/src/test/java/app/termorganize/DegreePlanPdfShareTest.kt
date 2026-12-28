// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class DegreePlanPdfShareTest {
    @get:Rule(order = 0) val fakeBanner = FakeBannerRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    /** FileProvider keeps the first test's cache folder in a static map. Each test has its own folder. */
    @Before fun forgetEarlierCacheFolder() {
        ReflectionHelpers.getStaticField<MutableMap<*, *>>(FileProvider::class.java, "sCache").clear()
    }

    private fun loadedModel(): AppModel {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.runOnIdle { model.index.value != null || model.error.value != null }
        }
        rule.runOnIdle { assertNull(model.error.value) }
        return model
    }

    private fun sharedUri(type: String): Uri {
        val chooser = requireNotNull(rule.runOnIdle { shadowOf(rule.activity).nextStartedActivity })
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals(type, send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        return requireNotNull(send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
    }

    @Test fun importSavesStudentDetailsOnlyWhenChosen() {
        val model = loadedModel()
        fun open() = rule.runOnIdle {
            model.importText("plan.pdf", "Student: NAME_TOKEN\nStudentID: ID_TOKEN\nPlan Name: Draft\nProgram: Computing")
        }
        open()
        rule.onNodeWithText("Keep student name and ID").assertIsOff()
        rule.runOnIdle { assertTrue(model.user.value.degreePlans.isEmpty()) }
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Save plan").assertDoesNotExist()
        rule.runOnIdle { assertTrue(model.user.value.degreePlans.isEmpty()) }

        open()
        rule.onNodeWithText("Save plan").performClick()
        rule.runOnIdle {
            val plan = model.user.value.degreePlans.single()
            assertEquals("Computing", plan.program)
            assertTrue(plan.isPrimary)
            assertFalse(plan.hasStudentInfo)
        }

        open()
        rule.onNodeWithText("Keep student name and ID").assertIsOff().performClick().assertIsOn()
        rule.onNodeWithText("Save plan").performClick()
        rule.runOnIdle {
            val plan = model.user.value.degreePlans.last()
            assertEquals("NAME_TOKEN" to "ID_TOKEN", plan.studentName to plan.studentID)
            assertFalse(plan.isPrimary)
        }

        rule.runOnIdle { model.importText("plan.pdf", "Plan Name: No details\nProgram: Computing") }
        rule.onNodeWithText("Save plan").assertDoesNotExist()
        rule.runOnIdle { assertEquals("No details", model.user.value.degreePlans.last().name) }
    }

    @Test fun backupWarnsAboutStudentDetailsAndKeepsEachSharedFile() {
        val model = loadedModel()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Settings and legal").performClick()
        fun export() = rule.onNodeWithText("Export data").performScrollTo().performClick()
        fun read(uri: Uri) = requireNotNull(rule.activity.contentResolver.openInputStream(uri)).use { it.readBytes() }.decodeToString()

        while (rule.runOnIdle { shadowOf(rule.activity).nextStartedActivity } != null) Unit
        export()
        val first = sharedUri("application/json")

        rule.runOnIdle {
            model.addDegreePlan()
            model.updateDegree(model.user.value.degreePlans.single().id) { it.copy(studentID = "ID_TOKEN") }
        }
        export()
        rule.onNodeWithText("It includes the student name or ID", substring = true).assertExists()
        rule.runOnIdle { assertNull(shadowOf(rule.activity).nextStartedActivity) }
        rule.onNodeWithText("Share backup").performClick()
        val second = sharedUri("application/json")

        assertNotEquals(first, second)
        assertFalse(read(first).contains("ID_TOKEN"))
        assertTrue(read(second).contains("ID_TOKEN"))
    }

    @Test fun idOnlyPlanRequiresFreshConsentAndCannotChangeAnEarlierSharedPdf() {
        val model = loadedModel()
        rule.runOnIdle {
            model.importText("SOURCE_TOKEN.pdf", "StudentID: ID_TOKEN\nPlan Name: Draft\nProgram: Computing")
            model.confirmImport(keepStudent = true)
        }
        rule.onNodeWithText("Degree").performClick()

        fun openDialog() {
            rule.onNodeWithText("Export PDF").performScrollTo().performClick()
            rule.onNodeWithText("Include student name and ID").assertIsOff()
        }
        fun sharePdf(): Uri {
            rule.onNodeWithText("Share PDF").performClick()
            return sharedUri("application/pdf")
        }
        fun readPdf(uri: Uri): String {
            val bytes = requireNotNull(rule.activity.contentResolver.openInputStream(uri)).use { it.readBytes() }
            return requireNotNull(DegreePlanPdf.textFrom(bytes))
        }

        val beforeCancel = rule.runOnIdle { shadowOf(rule.activity).peekNextStartedActivity()?.action }
        openDialog()
        rule.onNodeWithText("Include student name and ID").performClick().assertIsOn()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertEquals(beforeCancel, shadowOf(rule.activity).peekNextStartedActivity()?.action) }

        openDialog()
        rule.onNodeWithText("Include student name and ID").performClick()
        rule.runOnIdle {
            model.updateDegree(model.user.value.degreePlans.single().id) { it.copy(studentName = "NAME_TOKEN") }
        }
        rule.onNodeWithText("Share PDF").assertDoesNotExist()

        openDialog()
        val first = sharePdf()
        openDialog()
        rule.onNodeWithText("Include student name and ID").performClick()
        val optedIn = sharePdf()
        assertNotEquals(first, optedIn)
        val shared = readPdf(optedIn)
        assertTrue(shared.contains("ID_TOKEN"))
        assertTrue(shared.contains("NAME_TOKEN"))
        val original = readPdf(first)
        assertTrue(original.contains("Draft"))
        assertTrue(original.contains("Computing"))
        assertFalse(original.contains("ID_TOKEN"))
        assertFalse(original.contains("NAME_TOKEN"))
        assertFalse(first.toString().contains("SOURCE_TOKEN"))

        openDialog()
        assertFalse(readPdf(sharePdf()).contains("ID_TOKEN"))
    }
}
