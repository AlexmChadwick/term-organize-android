// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.termorganize.logic.schedule.CalendarDestination
import app.termorganize.logic.schedule.ScheduleExporter
import app.termorganize.logic.schedule.hasCalendarAccess
import app.termorganize.logic.schedule.writableCalendars
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val EMPTY_CALENDAR_MESSAGE = "There are no scheduled classes to export yet."

@Composable
internal fun CalendarExportButton(
    hasSelections: Boolean,
    onReport: (String) -> Unit,
    insert: (CalendarDestination) -> String,
) {
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var calendars by remember { mutableStateOf(emptyList<CalendarDestination>()) }
    var selection by remember { mutableStateOf<CalendarDestination?>(null) }

    fun chooseCalendar() {
        busy = true
        scope.launch {
            val available = withContext(Dispatchers.IO) { ScheduleExporter.writableCalendars(appContext) }
            busy = false
            when {
                available == null -> onReport("Calendar permission is required to add every meeting.")
                available.isEmpty() -> onReport("No calendar is available for new events.")
                else -> calendars = available
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        chooseCalendar()
    }
    OutlinedButton(enabled = !busy, onClick = {
        when {
            !hasSelections -> onReport(EMPTY_CALENDAR_MESSAGE)
            ScheduleExporter.hasCalendarAccess(appContext) -> chooseCalendar()
            else -> permission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }
    }) { Text("Android Calendar") }

    fun dismiss() {
        calendars = emptyList()
        selection = null
    }

    if (calendars.isEmpty()) return
    val selected = selection
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(if (selected == null) "Choose a calendar" else "Add classes to this calendar?") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selected == null) {
                    calendars.forEach { calendar ->
                        OutlinedButton(onClick = { selection = calendar }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(calendar.name)
                                Text(calendar.account, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                } else {
                    Text(selected.name, style = MaterialTheme.typography.titleMedium)
                    Text(selected.account)
                    Text(
                        "Class times, locations, CRNs and instructor names may sync to this account and be visible to others who share the calendar.",
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = ::dismiss) { Text("Cancel") } },
        confirmButton = {
            if (selected != null) {
                TextButton(onClick = {
                    dismiss()
                    busy = true
                    scope.launch {
                        val message = withContext(Dispatchers.IO) { insert(selected) }
                        busy = false
                        onReport(message)
                    }
                }) { Text("Add events") }
            }
        },
    )
}
