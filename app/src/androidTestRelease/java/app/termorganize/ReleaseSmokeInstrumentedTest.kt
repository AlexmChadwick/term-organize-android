// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
//
// Smoke journey for the release variant, run by connectedReleaseAndroidTest on an offline
// emulator (airplane mode, wifi and data disabled). The release variant always uses the live
// Banner provider, so every flow here must work with Banner calls failing, exactly like the
// Robolectric release suite in app/src/testRelease. The catalog comes from the bundled
// snapshot or a saved cache file. UI rendering is covered by AppInstrumentedTest on debug.

package app.termorganize

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.termorganize.core.model.AppJson
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.data.CatalogStore
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.UserJson
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.GZIPInputStream

@RunWith(AndroidJUnit4::class)
class ReleaseSmokeInstrumentedTest {
    @get:Rule
    val scenario = ActivityScenarioRule(MainActivity::class.java)

    private fun waitUntil(step: String, timeoutMs: Long = 300_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out after ${timeoutMs}ms waiting for: $step")
    }

    /** Decodes a bundled snapshot the same way AppModel.readBundled does. */
    private fun readBundled(code: String): TermCatalog {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bytes = context.assets.open("catalog/term-$code.json.gz").use { it.readBytes() }
        val text = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString()
        return AppJson.catalog.decodeFromString(TermCatalog.serializer(), text)
    }

    @Test fun releaseVariantSmokeJourney() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        lateinit var model: AppModel
        scenario.scenario.onActivity { activity ->
            model = ViewModelProvider(activity)[AppModel::class.java]
        }

        // First launch: the bundled catalog loads with no Banner reachable.
        waitUntil("first catalog load") { model.index.value != null || model.error.value != null }
        assertNull("first launch errored: ${model.error.value}", model.error.value)
        val index = model.index.value!!
        assertTrue("unexpected term ${index.term.code}", index.term.code in CatalogStore.bundledTermCodes)
        assertTrue("catalog looks empty: ${index.courses.size} courses", index.courses.size > 500)

        // Search finds a course from the loaded catalog.
        val course = index.courses.first { index.sections(it.key).isNotEmpty() }
        val response = model.search(course.key.description)
        assertNotNull("search returned null", response)
        assertTrue(
            "search for ${course.key.description} missed it",
            response!!.results.any { it.course.key == course.key },
        )

        // Adding a course to a new schedule.
        val planName = "Release smoke " + System.currentTimeMillis()
        model.createSchedule(planName)
        val planId = model.user.value.plans.last().id
        val key: CourseKey = course.key
        model.updatePlan(planId) { it.copy(courses = listOf(PlanCourse(key, colorIndex = 0))) }
        val plan = model.user.value.plans.first { it.id == planId }
        assertEquals(listOf(key), plan.courses.map { it.key })

        // Pinning a section and generating a schedule.
        val section = index.sections(key).first { candidate ->
            candidate.weeklyMeetings.any { meeting ->
                meeting.start != null && meeting.end != null &&
                    meeting.startDate != null && meeting.endDate != null &&
                    meeting.days.indices.isNotEmpty()
            }
        }
        model.toggleCrn(planId, section.crn)
        val pinned = model.user.value.plans.first { it.id == planId }
        assertTrue(section.crn in pinned.selectedCRNs)
        val generated = model.generate(pinned)
        assertTrue("generator found no schedule for $key", generated.totalFound > 0)

        // Calendar export writes an ICS file with an event for the pinned CRN.
        model.exportIcs(pinned)
        val ics = File(context.cacheDir, "share").listFiles().orEmpty()
            .filter { it.name.endsWith(".ics") }
            .maxByOrNull { it.lastModified() }
        assertNotNull("exportIcs wrote no .ics file", ics)
        val text = ics!!.readText()
        assertTrue(text.contains("BEGIN:VCALENDAR"))
        assertTrue("no VEVENT for CRN ${section.crn}", text.contains("BEGIN:VEVENT"))
        assertTrue(text.contains(section.crn))

        // Backup and restore round trip through the exported JSON file.
        model.exportUser()
        val backup = File(context.cacheDir, "share/term-organize-data.json")
        assertTrue("exportUser wrote no backup file", backup.isFile)
        assertTrue(UserJson.decode(backup.readText()).plans.any { it.id == planId })
        model.deleteSchedule(planId)
        assertTrue(model.user.value.plans.none { it.id == planId })
        model.importUser(Uri.fromFile(backup))
        waitUntil("backup restore") { model.user.value.plans.any { it.id == planId } }
        assertEquals(planName, model.user.value.plans.first { it.id == planId }.name)

        // Catalog load from a saved cache file: the renamed term only exists on disk.
        val openCode = model.index.value!!.term.code
        val cachedCode = CatalogStore.bundledTermCodes.first { it != openCode }
        val renamed = readBundled(cachedCode).let { catalog ->
            catalog.copy(
                term = catalog.term.copy(bannerDescription = "Cached smoke term"),
                sectionsUpdatedAt = System.currentTimeMillis() / 1000.0 + 3600,
            )
        }
        CatalogStore(File(context.filesDir, "catalogs")).save(renamed)
        model.openTerm(Term(cachedCode, "Cached smoke term"))
        waitUntil("catalog switch to cached term") { model.index.value?.term?.code == cachedCode }
        assertEquals("Cached smoke term", model.index.value!!.term.name)
    }
}
