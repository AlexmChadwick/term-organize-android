// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.smoke

import android.app.Application
import android.net.Uri
import app.termorganize.BuildConfig
import app.termorganize.core.model.Term
import app.termorganize.data.CatalogStore
import app.termorganize.logic.degree.UserJson
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.util.concurrent.TimeUnit

/** Same offline journey on the host and device. Only Robolectric needs its main looper pumped. */
internal fun runReleaseSmoke(model: AppModel, idleMain: () -> Unit = {}) {
    assertEquals("release", BuildConfig.BUILD_TYPE)
    val app = model.getApplication<Application>()

    fun await(step: String, done: () -> Boolean) {
        val start = System.nanoTime()
        while (System.nanoTime() - start < TimeUnit.MINUTES.toNanos(2)) {
            idleMain()
            assertNull(step, model.error.value)
            if (done()) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for $step. Status: ${model.status.value}")
    }

    fun readExport(uri: Uri): String =
        checkNotNull(app.contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }

    await("first catalog load") { model.index.value != null && model.status.value.isEmpty() }
    val index = checkNotNull(model.index.value)
    assertEquals(CatalogStore.bundledTermCodes.max(), index.term.code)
    assertTrue("Expected a populated catalog", index.courses.size > 500)

    // Some courses have only untimed sections, which cannot produce a weekly event.
    val section = index.catalog.sections.first { candidate ->
        index.course(candidate.courseKey) != null &&
            candidate.weeklyMeetings.any { it.startDate != null && it.endDate != null }
    }
    val key = section.courseKey
    val response = checkNotNull(model.search(key.description))
    assertTrue("Search missed $key", response.results.any { it.course.key == key })

    model.createSchedule("Release smoke")
    val planId = model.user.value.plans.single().id
    model.addToPlan(key)
    val plan = model.user.value.plans.single()
    assertEquals(listOf(key), plan.courses.map { it.key })
    val generated = model.generate(plan)
    assertTrue("No schedule for $key", generated.totalFound > 0 && generated.schedules.isNotEmpty())

    model.toggleCrn(planId, section.crn)
    val pinned = model.user.value.plans.single()
    assertEquals(listOf(section.crn), pinned.selectedCRNs)
    val calendar = readExport(model.exportIcs(pinned))
    assertTrue(calendar.startsWith("BEGIN:VCALENDAR"))
    assertTrue(
        "No event for CRN ${section.crn}",
        calendar.split("BEGIN:VEVENT").drop(1).any {
            it.substringBefore("END:VEVENT").contains("UID:${planId.lowercase()}-${section.crn}-")
        },
    )

    val backup = model.exportUser()
    assertEquals(pinned, UserJson.decode(readExport(backup)).plans.single())
    model.deleteSchedule(planId)
    assertTrue(model.user.value.plans.isEmpty())
    model.importUser(backup)
    await("backup restore") { model.user.value.plans.isNotEmpty() }
    assertEquals(pinned, model.user.value.plans.single())

    // Only the saved file has this name. Reopen with the original term so its
    // argument and the bundled fallback cannot supply the expected name.
    val saved = index.catalog.copy(
        term = index.term.copy(bannerDescription = "Cached smoke term"),
        sectionsUpdatedAt = index.catalog.sectionsUpdatedAt + 1,
    )
    CatalogStore(File(app.filesDir, "catalogs")).save(saved)
    val other = CatalogStore.bundledTermCodes.first { it != index.term.code }
    model.openTerm(Term(other, "Other bundled term"))
    await("term switch") { model.index.value?.term?.code == other }
    model.openTerm(index.term)
    await("cached catalog") { model.index.value?.term?.code == index.term.code }
    assertEquals(saved.term, model.index.value?.term)
}
