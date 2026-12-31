// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.smoke

import android.app.Application
import android.net.Uri
import app.termorganize.BuildConfig
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.data.AppDatabase
import app.termorganize.data.CatalogStore
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.schedule.ScheduleGenerationResult
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.ui.AppModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Same offline journey on the host and device. Only Robolectric needs its main looper pumped. */
internal fun runReleaseSmoke(
    model: AppModel,
    runOnMain: (() -> Unit) -> Unit,
    idleMain: () -> Unit = {},
) {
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

    // Startup reads the local catalogs for term names before publishing the full list.
    // Wait for those reads to finish before writing the cache fixture.
    await("first catalog load and bundled term list") {
        catalogReady(model.index.value, model.status.value, model.availableTerms.value)
    }
    val index = checkNotNull(model.index.value)
    assertEquals(CatalogStore.bundledTermCodes.max(), index.term.code)
    assertTrue("Expected a populated catalog", index.courses.size > 500)

    // Some courses have only untimed sections, which cannot produce a weekly event.
    val key = index.catalog.sections.first { section ->
        index.course(section.courseKey) != null && section.hasDatedWeeklyMeeting()
    }.courseKey
    val response = checkNotNull(model.search(key.description))
    assertTrue("Search missed $key", response.results.any { it.course.key == key })

    // Observe deletion on a separate Room connection so a stale pin cannot pass as a restore.
    val database = AppDatabase.create(app)
    try {
        val dao = database.userDao()
        fun storedPlans() = runBlocking { dao.get()?.let { UserJson.decode(it.json).plans } }

        runOnMain { model.createSchedule("Release smoke") }
        val planId = model.user.value.plans.single().id
        await("new plan in Room") { storedPlans() == model.user.value.plans }
        runOnMain { model.addToPlan(key) }
        val plan = model.user.value.plans.single()
        assertEquals(listOf(key), plan.courses.map { it.key })
        await("added course in Room") { storedPlans() == listOf(plan) }
        val section = sectionToPin(key, model.generate(plan))

        runOnMain { model.toggleCrn(planId, section.crn) }
        val pinned = model.user.value.plans.single()
        assertEquals(listOf(section.crn), pinned.selectedCRNs)
        assertWeeklyEvent(readExport(model.exportIcs(pinned)), planId, section.crn, key.description)

        val backup = model.exportUser()
        assertEquals(pinned, UserJson.decode(readExport(backup)).plans.single())
        await("saved pin in Room") { storedPlans() == listOf(pinned) }
        runOnMain { model.deleteSchedule(planId) }
        assertTrue(model.user.value.plans.isEmpty())
        await("deleted plan in Room") { storedPlans()?.isEmpty() == true }
        runOnMain { model.importUser(backup) }
        await("backup restore") { model.user.value.plans.isNotEmpty() }
        assertEquals(pinned, model.user.value.plans.single())
        await("restored plan in Room") { storedPlans() == listOf(pinned) }
    } finally {
        database.close()
    }

    // Only the saved file has this name. Reopen with the original term so its
    // argument and the bundled fallback cannot supply the expected name.
    val saved = index.catalog.copy(
        term = index.term.copy(bannerDescription = "Cached smoke term"),
        sectionsUpdatedAt = index.catalog.sectionsUpdatedAt + 1,
    )
    CatalogStore(File(app.filesDir, "catalogs")).save(saved)
    val other = CatalogStore.bundledTermCodes.first { it != index.term.code }
    runOnMain { model.openTerm(Term(other, "Other bundled term")) }
    await("term switch") { model.index.value?.term?.code == other }
    runOnMain { model.openTerm(index.term) }
    await("cached catalog") { model.index.value?.term?.code == index.term.code }
    assertEquals(saved.term, model.index.value?.term)
}

internal fun catalogReady(index: CatalogIndex?, status: String, availableTerms: List<Term>): Boolean =
    index != null && status.isEmpty() && availableTerms.map { it.code }.containsAll(CatalogStore.bundledTermCodes)

private fun CourseSection.hasDatedWeeklyMeeting(): Boolean =
    weeklyMeetings.any { it.startDate != null && it.endDate != null }

internal fun sectionToPin(key: CourseKey, generated: ScheduleGenerationResult): CourseSection {
    assertTrue("No schedule for $key", generated.totalFound > 0 && generated.schedules.isNotEmpty())
    val sections = generated.schedules.map { schedule ->
        val section = schedule.sections.singleOrNull()
            ?: throw AssertionError("Expected exactly one generated section for $key")
        assertEquals(key, section.courseKey)
        assertEquals(listOf(section.crn), schedule.crns)
        section
    }
    return sections.firstOrNull { it.hasDatedWeeklyMeeting() }
        ?: throw AssertionError("No generated section for $key has a dated weekly meeting")
}

internal fun assertWeeklyEvent(calendar: String, planId: String, crn: String, course: String) {
    val unfolded = calendar.trimEnd().replace("\r\n", "\n").replace(Regex("\n[ \t]"), "")
    assertTrue(unfolded.startsWith("BEGIN:VCALENDAR\n"))
    assertTrue(unfolded.endsWith("\nEND:VCALENDAR"))
    val uid = "UID:${planId.lowercase(Locale.US)}-$crn-"
    val found = unfolded.split("\nBEGIN:VEVENT\n").drop(1).any { block ->
        val lines = block.lines()
        val end = lines.indexOf("END:VEVENT")
        if (end < 0) return@any false
        val event = lines.take(end)
        event.any { it.startsWith(uid) } &&
            event.any { it.startsWith("DTSTART;") || it.startsWith("DTSTART:") } &&
            event.any { it.startsWith("DTEND;") || it.startsWith("DTEND:") } &&
            event.any { it.startsWith("RRULE:FREQ=WEEKLY") } &&
            event.any { it.startsWith("SUMMARY:$course ") || it == "SUMMARY:$course" }
    }
    assertTrue("Missing complete weekly event for $course, CRN $crn", found)
}
