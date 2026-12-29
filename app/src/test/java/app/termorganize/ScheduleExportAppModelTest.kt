// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseSection
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.schedule.ScheduleCalendarOutcome
import app.termorganize.logic.schedule.ScheduleExportEvent
import app.termorganize.logic.schedule.ScheduleExporter
import app.termorganize.logic.schedule.insertAll
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class ScheduleExportAppModelTest {
    @get:Rule(order = 0)
    val fakeBannerRule = FakeBannerRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    @Before fun freshDatabase() {
        System.setProperty("termorganize.freshdb", "1")
        System.setProperty("termorganize.dbname", "schedule-export-appmodel.db")
    }

    private val clipboard get() =
        ApplicationProvider.getApplicationContext<Context>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    /** The model, its open term, and two sections of different courses that meet weekly. */
    private fun opened(): Triple<AppModel, String, List<CourseSection>> {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.runOnIdle { model.index.value != null || model.error.value != null }
        }
        assertNull(model.status.value, model.error.value)
        val catalog = model.index.value!!.catalog
        val sections = catalog.sections.filter { it.weeklyMeetings.isNotEmpty() }.distinctBy { it.courseKey }.take(2)
        return Triple(model, catalog.term.code, sections)
    }

    private fun plan(term: String, sections: List<CourseSection>, crns: List<String> = sections.map { it.crn }) =
        SchedulePlan(name = "Export", termCode = term, courses = sections.map { PlanCourse(it.courseKey) }, selectedCRNs = crns)

    /** Runs [action] and returns the message it reported, read before the snackbar clears it. */
    private fun reported(model: AppModel, action: () -> Unit): String? = rule.runOnUiThread<String?> {
        model.clearError()
        action()
        model.error.value
    }

    @Test fun copyWritesOneCrnPerLineInCourseOrder() {
        val (model, term, sections) = opened()
        val crns = sections.map { it.crn }
        val message = reported(model) { model.copyCrns(plan(term, sections, crns.reversed() + "00000")) }
        assertEquals("Copied 2 CRNs.", message)
        assertEquals(crns.joinToString("\n"), clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertEquals("Copied 1 CRN.", reported(model) { model.copyCrns(plan(term, sections.take(1))) })
    }

    @Test fun emptyScheduleKeepsTheClipboardAndSharesNoFile() {
        val (model, term, sections) = opened()
        clipboard.setPrimaryClip(ClipData.newPlainText("note", "keep me"))
        val empty = plan(term, sections, emptyList())
        assertEquals("Choose sections first.", reported(model) { model.copyCrns(empty) })
        assertEquals("keep me", clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertEquals("There are no scheduled classes to export yet.", reported(model) { assertNull(model.exportIcs(empty)) })
        assertEquals("There are no scheduled classes to export yet.", model.insertCalendar(empty))
    }

    @Test fun anotherTermsPlanIsNotMatchedAgainstTheOpenCatalog() {
        val (model, _, sections) = opened()
        val other = plan("199910", sections)
        clipboard.setPrimaryClip(ClipData.newPlainText("note", "keep me"))
        val message = "Open this schedule\u2019s term first."
        assertEquals(message, reported(model) { model.copyCrns(other) })
        assertEquals("keep me", clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertEquals(message, reported(model) { assertNull(model.exportIcs(other)) })
        assertEquals(message, model.insertCalendar(other))
    }

    @Test fun scheduleWithMeetingsSharesAFile() {
        val (model, term, sections) = opened()
        assertNull(reported(model) { assertNotNull(model.exportIcs(plan(term, sections))) })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ScheduleCalendarInsertTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val event = ScheduleExportEvent("uid", "CS 3000 Lecture", null, "notes", 2026, 9, 9, 600, 675, listOf(3), 2026, 12, 9)

    @Test fun writeAccessAloneIsDeniedInsteadOfCrashing() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.WRITE_CALENDAR)
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        assertEquals(ScheduleCalendarOutcome.Denied, ScheduleExporter.insertAll(app, listOf(event)))
    }

    @Test fun everyEventGoesToTheWritableCalendar() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR)
        val provider = Robolectric.setupContentProvider(CalendarStub::class.java, CalendarContract.AUTHORITY)
        val outcome = ScheduleExporter.insertAll(app, listOf(event, event.copy(uid = "two", title = "CS 3500 Lab")))
        assertEquals(ScheduleCalendarOutcome.Added(2), outcome)
        assertEquals(listOf("CS 3000 Lecture", "CS 3500 Lab"), provider.inserted.map { it.getAsString(CalendarContract.Events.TITLE) })
        assertTrue(provider.inserted.all { it.getAsLong(CalendarContract.Events.CALENDAR_ID) == 7L })
        assertTrue(provider.selection.orEmpty().contains(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL))
    }
}

class CalendarStub : ContentProvider() {
    val inserted = mutableListOf<ContentValues>()
    var selection: String? = null

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
        this.selection = selection
        return MatrixCursor(projection).apply { addRow(arrayOf<Any>(7L, 1)) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        inserted += ContentValues(values)
        return ContentUris.withAppendedId(uri, inserted.size.toLong())
    }
    override fun getType(uri: Uri): String? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
