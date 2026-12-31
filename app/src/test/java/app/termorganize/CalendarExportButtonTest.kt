// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.Manifest
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.termorganize.logic.schedule.CalendarDestination
import app.termorganize.logic.schedule.ScheduleCalendarOutcome
import app.termorganize.logic.schedule.ScheduleExportEvent
import app.termorganize.logic.schedule.ScheduleExporter
import app.termorganize.logic.schedule.insertAll
import app.termorganize.ui.CalendarExportButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboCursor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h840dp-mdpi")
class CalendarExportButtonTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val resolver get() = shadowOf(rule.activity.contentResolver)
    private val event = ScheduleExportEvent("test", "CS 3000", null, "", 2026, 9, 9, 600, 675)

    private fun provideCalendars(account: String = "Account B", access: Int = Calendars.CAL_ACCESS_CONTRIBUTOR) {
        val cursor = RoboCursor().apply {
            setColumnNames(listOf(
                Calendars._ID, Calendars.ACCOUNT_NAME, Calendars.CALENDAR_DISPLAY_NAME,
                Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE,
            ))
            setResults(arrayOf(
                arrayOf<Any>(1L, "Account A", "Shared", Calendars.CAL_ACCESS_OWNER, 1),
                arrayOf<Any>(2L, "Account A", "Read only", Calendars.CAL_ACCESS_READ, 1),
                arrayOf<Any>(3L, account, "Classes", access, 1),
                arrayOf<Any>(4L, "Account B", "Hidden", Calendars.CAL_ACCESS_EDITOR, 0),
            ))
        }
        resolver.setCursor(Calendars.CONTENT_URI, cursor)
    }

    @Test fun pickAnAccountThenCancelOrConfirmWithoutAutomaticInserts() {
        shadowOf(rule.activity.application).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val context = rule.activity.application
        val reports = mutableListOf<String>()
        rule.setContent {
            CalendarExportButton(hasSelections = true, onReport = { reports += it }) { destination ->
                ScheduleExporter.insertAll(context, listOf(event), destination).toString()
            }
        }
        fun pick() {
            provideCalendars()
            rule.onNodeWithText("Android Calendar").performClick()
            rule.waitUntil(10_000) { rule.onAllNodes(hasText("Choose a calendar")).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Shared").assertExists()
            rule.onNodeWithText("Account A").assertExists()
            rule.onNodeWithText("Classes").assertExists()
            val first = rule.onNodeWithText("Shared").fetchSemanticsNode().boundsInRoot
            val second = rule.onNodeWithText("Classes").fetchSemanticsNode().boundsInRoot
            assertTrue(second.top - first.bottom >= 8f)
            rule.onNodeWithText("Read only").assertDoesNotExist()
            rule.onNodeWithText("Hidden").assertDoesNotExist()
            rule.onNodeWithText("Add events").assertDoesNotExist()
            rule.onNodeWithText("Account B").performScrollTo().performClick()
            rule.onNodeWithText("Add classes to this calendar?").assertExists()
            rule.onNodeWithText("Account B").assertExists()
            rule.onNodeWithText("Classes").assertExists()
            val account = rule.onNodeWithText("Account B").fetchSemanticsNode().boundsInRoot
            val warning = rule.onNodeWithText("Class times,", substring = true).fetchSemanticsNode().boundsInRoot
            assertTrue(warning.top - account.bottom >= 8f)
            assertTrue(resolver.insertStatements.isEmpty())
        }
        pick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Add events").assertDoesNotExist()
        assertTrue(resolver.insertStatements.isEmpty())
        assertTrue(reports.isEmpty())

        pick()
        provideCalendars()
        rule.onNodeWithText("Add events").performClick()
        rule.waitUntil(10_000) { rule.runOnIdle { reports.isNotEmpty() } }
        assertEquals(ScheduleCalendarOutcome.Added(1).toString(), reports.single())
        assertEquals(3L, resolver.insertStatements.single().contentValues.getAsLong(Events.CALENDAR_ID))
    }

    @Test fun revokedAccessOrReusedIdCannotRedirectAnExport() {
        shadowOf(rule.activity.application).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val selected = CalendarDestination(3L, "Account B", "Classes")
        provideCalendars(access = Calendars.CAL_ACCESS_READ)
        assertTrue(ScheduleExporter.insertAll(rule.activity, listOf(event), selected) is ScheduleCalendarOutcome.Failed)
        provideCalendars(account = "Account C")
        assertTrue(ScheduleExporter.insertAll(rule.activity, listOf(event), selected) is ScheduleCalendarOutcome.Failed)
        assertTrue(resolver.insertStatements.isEmpty())
    }
}
