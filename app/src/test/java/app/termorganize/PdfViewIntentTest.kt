// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.ui.AppModel
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Opening a PDF from another app imports it once, whether or not the app is already running. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class PdfViewIntentTest {
    @get:Rule(order = 0) val fakeBanner = FakeBannerRule()
    @get:Rule(order = 1) val rule = createEmptyComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val reads = AtomicInteger()

    private fun viewIntent(plan: DegreePlan): Intent {
        val uri = Uri.parse("content://app.termorganize.test/${plan.name}.pdf")
        val bytes = DegreePlanPdf.render(plan, includeStudent = true)
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            reads.incrementAndGet()
            bytes.inputStream()
        }
        return Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")
    }

    private fun <T> ActivityScenario<MainActivity>.model(read: (AppModel) -> T): T {
        var result: Result<T>? = null
        onActivity { result = runCatching { read(ViewModelProvider(it)[AppModel::class.java]) } }
        return result!!.getOrThrow()
    }

    private fun ActivityScenario<MainActivity>.waitFor(condition: (AppModel) -> Boolean) =
        rule.waitUntil(timeoutMillis = 60_000) { model(condition) }

    private fun ActivityScenario<MainActivity>.open(intent: Intent) = onActivity { activity ->
        val launchIntent = activity.intent
        try {
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, intent)
        } finally {
            // ActivityScenario matches lifecycle events by launch intent when recreating or closing.
            activity.intent = launchIntent
        }
    }

    /** Gives a second, unwanted read time to finish before the count is checked. */
    private fun assertReads(expected: Int) {
        Thread.sleep(500)
        rule.waitForIdle()
        assertEquals(expected, reads.get())
    }

    private fun names(model: AppModel) = model.user.value.degreePlans.map { it.name }

    @Test fun aPdfThatStartsTheAppIsImportedOnceAcrossRecreation() {
        ActivityScenario.launch<MainActivity>(viewIntent(DegreePlan(name = "Cold"))).use { scenario ->
            scenario.waitFor { names(it).isNotEmpty() && it.index.value != null }
            scenario.recreate()
            assertReads(1)
            assertEquals(listOf("Cold"), scenario.model(::names))
        }
    }

    @Test fun aPdfReopenedFromRecentsIsNotImportedAgain() {
        val intent = viewIntent(DegreePlan(name = "Recent")).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.waitFor { it.index.value != null }
            assertReads(0)
            assertEquals(emptyList<String>(), scenario.model(::names))
        }
    }

    @Test fun aPdfOpenedInTheRunningAppIsImportedOnce() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.waitFor { it.index.value != null }
            scenario.open(viewIntent(DegreePlan(name = "Warm")))
            scenario.waitFor { names(it).isNotEmpty() }
            assertReads(1)
            assertEquals(listOf("Warm"), scenario.model(::names))

            scenario.open(viewIntent(DegreePlan(name = "Named", studentName = "NAME_TOKEN", studentID = "ID_TOKEN")))
            scenario.waitFor { it.pendingImport.value != null }
            assertReads(2)
            rule.onNodeWithText("Save plan").assertExists()
            scenario.model { it.confirmImport(keepStudent = false) }
            scenario.recreate()
            assertReads(2)
            scenario.model { model ->
                assertNull(model.pendingImport.value)
                assertEquals(listOf("Warm", "Named"), names(model))
                assertEquals(false, model.user.value.degreePlans.last().hasPersonalDetails)
            }
        }
    }
}
