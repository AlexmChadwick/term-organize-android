// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
//
// Smoke suite for the release variant, run by testReleaseUnitTest under Robolectric.
// The release variant always uses the live Banner provider, which refuses to run on a
// host JVM, so every flow here must work with Banner calls failing fast, exactly like
// an offline device. The catalog comes from the bundled snapshot or a saved cache file.

package app.termorganize.smoke

import android.app.Application
import android.net.Uri
import android.os.Looper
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.zip.GZIPInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ReleaseSmokeTest {
    private lateinit var app: Application

    @Before fun freshState() {
        // A unique database per test keeps user data isolated whatever the sandbox reuses.
        System.setProperty("termorganize.freshdb", "1")
        System.setProperty("termorganize.dbname", "release-smoke-" + System.nanoTime() + ".db")
        app = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    }

    /** Starts the model the way MainActivity does and waits for the first catalog load. */
    private fun launchModel(): AppModel {
        val model = AppModel(app)
        waitUntil { model.index.value != null || model.error.value != null }
        assertNull("first launch must not error: ${model.error.value}", model.error.value)
        return model
    }

    private fun waitUntil(timeoutMs: Long = 120_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(25)
        }
        shadowOf(Looper.getMainLooper()).idle()
        if (!condition()) throw AssertionError("Timed out after ${timeoutMs}ms waiting for condition")
    }

    /** Decodes a bundled snapshot the same way AppModel.readBundled does. */
    private fun readBundled(code: String): TermCatalog {
        val bytes = app.assets.open("catalog/term-$code.json.gz").use { it.readBytes() }
        val text = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString()
        return AppJson.catalog.decodeFromString(TermCatalog.serializer(), text)
    }

    /** A course with at least one section that has a dated, timed weekly meeting. */
    private fun exportableCourse(model: AppModel): CourseKey {
        val index = model.index.value!!
        return index.courses.first { course ->
            index.sections(course.key).any { section ->
                section.weeklyMeetings.any { meeting ->
                    meeting.start != null && meeting.end != null &&
                        meeting.startDate != null && meeting.endDate != null &&
                        meeting.days.indices.isNotEmpty()
                }
            }
        }.key
    }

    @Test fun firstLaunchLoadsBundledCatalog() {
        val model = launchModel()
        val index = model.index.value!!
        assertTrue("unexpected term ${index.term.code}", index.term.code in CatalogStore.bundledTermCodes)
        assertTrue("catalog looks empty: ${index.courses.size} courses", index.courses.size > 500)
        assertEquals("", model.status.value)
    }

    @Test fun catalogLoadsFromCacheFile() {
        val model = launchModel()
        val openCode = model.index.value!!.term.code
        val cachedCode = CatalogStore.bundledTermCodes.first { it != openCode }
        val renamed = readBundled(cachedCode).let { catalog ->
            catalog.copy(
                term = catalog.term.copy(bannerDescription = "Cached smoke term"),
                sectionsUpdatedAt = System.currentTimeMillis() / 1000.0 + 3600,
            )
        }
        CatalogStore(File(app.filesDir, "catalogs")).save(renamed)

        model.openTerm(Term(cachedCode, "Cached smoke term"))
        waitUntil { model.index.value?.term?.code == cachedCode }
        // The renamed term only exists in the saved file, so this proves the cache was read.
        assertEquals("Cached smoke term", model.index.value!!.term.name)
    }

    @Test fun searchFindsCatalogCourses() {
        val model = launchModel()
        val index = model.index.value!!
        val course = index.courses.first { index.sections(it.key).isNotEmpty() }
        val response = model.search(course.key.description)
        assertNotNull(response)
        assertTrue(
            "search for ${course.key.description} missed it",
            response!!.results.any { it.course.key == course.key },
        )
    }

    @Test fun addCourseAndGenerateSchedule() {
        val model = launchModel()
        val key = exportableCourse(model)
        model.createSchedule("Release smoke")
        val planId = model.user.value.plans.last().id
        model.updatePlan(planId) { it.copy(courses = listOf(PlanCourse(key, colorIndex = 0))) }
        val plan = model.user.value.plans.first { it.id == planId }
        assertEquals(listOf(key), plan.courses.map { it.key })

        val result = model.generate(plan)
        assertTrue("generator found no schedule for $key", result.totalFound > 0)
        assertTrue(result.schedules.isNotEmpty())
    }

    @Test fun calendarExportWritesIcsEvents() {
        val model = launchModel()
        val index = model.index.value!!
        val key = exportableCourse(model)
        val section = index.sections(key).first { candidate ->
            candidate.weeklyMeetings.any { meeting ->
                meeting.start != null && meeting.end != null &&
                    meeting.startDate != null && meeting.endDate != null &&
                    meeting.days.indices.isNotEmpty()
            }
        }
        model.createSchedule("Release smoke")
        val planId = model.user.value.plans.last().id
        model.updatePlan(planId) { it.copy(courses = listOf(PlanCourse(key, colorIndex = 0))) }
        model.toggleCrn(planId, section.crn)
        val plan = model.user.value.plans.first { it.id == planId }
        assertTrue(section.crn in plan.selectedCRNs)

        model.exportIcs(plan)
        val ics = File(app.cacheDir, "share").listFiles().orEmpty()
            .filter { it.name.endsWith(".ics") }
            .maxByOrNull { it.lastModified() }
        assertNotNull("exportIcs wrote no .ics file", ics)
        val text = ics!!.readText()
        assertTrue(text.contains("BEGIN:VCALENDAR"))
        assertTrue("no VEVENT for CRN ${section.crn}", text.contains("BEGIN:VEVENT"))
        assertTrue(text.contains(section.crn))
    }

    @Test fun backupRestoreRoundTrip() {
        val model = launchModel()
        model.createSchedule("Backup smoke")
        val planId = model.user.value.plans.last().id

        model.exportUser()
        val backup = File(app.cacheDir, "share/term-organize-data.json")
        assertTrue("exportUser wrote no backup file", backup.isFile)
        val decoded = UserJson.decode(backup.readText())
        assertTrue(decoded.plans.any { it.id == planId })

        model.deleteSchedule(planId)
        assertTrue(model.user.value.plans.none { it.id == planId })

        model.importUser(Uri.fromFile(backup))
        waitUntil { model.user.value.plans.any { it.id == planId } }
        assertEquals("Backup smoke", model.user.value.plans.first { it.id == planId }.name)
    }
}
