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
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class DegreePlanPdfShareTest {
    @get:Rule(order = 0) val fakeBanner = FakeBannerRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    @Test fun idOnlyPlanRequiresFreshConsentAndCannotChangeAnEarlierSharedPdf() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.runOnIdle { model.index.value != null || model.error.value != null }
        }
        rule.runOnIdle {
            assertNull(model.error.value)
            model.importText("SOURCE_TOKEN.pdf", "StudentID: ID_TOKEN\nPlan Name: Draft\nProgram: Computing")
        }
        rule.onNodeWithText("Degree").performClick()

        fun openDialog() {
            rule.onNodeWithText("Export PDF").performScrollTo().performClick()
            rule.onNodeWithText("Include student name and ID").assertIsOff()
        }
        fun sharePdf(): Uri {
            rule.onNodeWithText("Share PDF").performClick()
            val chooser = requireNotNull(rule.runOnIdle { shadowOf(rule.activity).nextStartedActivity })
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            val send = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("application/pdf", send.type)
            assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            return requireNotNull(send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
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
