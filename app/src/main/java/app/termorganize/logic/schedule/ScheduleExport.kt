// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.schedule

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import androidx.core.content.ContextCompat
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Meeting
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.degree.TermCalendar
import app.termorganize.logic.search.CatalogIndex
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

/** A class meeting (weekly) or final exam (single) ready to be written to a calendar. */
data class ScheduleExportEvent(
    val uid: String,
    val title: String,
    val location: String?,
    val notes: String,
    val year: Int,
    val month: Int,
    val day: Int,
    val startMinute: Int?,
    val endMinute: Int?,
    val weekdays: List<Int> = emptyList(),
    val lastYear: Int? = null,
    val lastMonth: Int? = null,
    val lastDay: Int? = null,
    val isFinalExam: Boolean = false,
) {
    val isRecurring: Boolean get() = weekdays.isNotEmpty() && lastYear != null && lastMonth != null && lastDay != null
}

data class ScheduleExportSummary(
    var classCount: Int = 0,
    var weeklyMeetings: Int = 0,
    var finalExams: Int = 0,
    var skippedMeetings: Int = 0,
)

sealed class ScheduleCalendarOutcome {
    data class Added(val count: Int) : ScheduleCalendarOutcome()
    data object NothingToAdd : ScheduleCalendarOutcome()
    data object Denied : ScheduleCalendarOutcome()
    data class Failed(val message: String) : ScheduleCalendarOutcome()
}

private val weekdayCodes = listOf("SU", "MO", "TU", "WE", "TH", "FR", "SA")

/** One event per weekly meeting of every chosen section, plus each final exam. */
fun ScheduleExporter.events(plan: SchedulePlan, index: CatalogIndex): Pair<List<ScheduleExportEvent>, ScheduleExportSummary> {
    val selected = LinkedHashMap<String, CourseSection>()
    for (crn in plan.selectedCRNs) {
        val section = index.section(crn) ?: continue
        selected.putIfAbsent(crn, section)
    }
    val summary = ScheduleExportSummary()
    val events = ArrayList<ScheduleExportEvent>()
    for (section in selected.values) {
        summary.classCount += 1
        val code = section.courseKey.description
        val catalogTitle = index.course(section.courseKey)?.title.orEmpty()
        val courseTitle = if (catalogTitle.isEmpty()) section.title else catalogTitle
        val notes = buildList {
            add(courseTitle)
            add("CRN ${section.crn} · ${ScheduleFormat.sectionTitle(section)}")
            val instructors = section.instructorLabel
            if (instructors != "Instructor unavailable" && instructors != "TBA") add("Instructor: $instructors")
            add("Added from Term Organize")
        }.joinToString("\n")
        section.weeklyMeetings.forEachIndexed { number, meeting ->
            val event = weeklyEvent(plan, section, meeting, number, code, notes)
            if (event == null) summary.skippedMeetings += 1
            else {
                summary.weeklyMeetings += 1
                events += event
            }
        }
        val exam = section.finalExam
        if (exam != null) {
            val examDate = parseLocalDate(exam.startDate)
            if (examDate != null) {
                summary.finalExams += 1
                val timed = exam.start != null && exam.end != null
                events += ScheduleExportEvent(
                    uid = "${plan.id.lowercase(Locale.US)}-${section.crn}-final@neuclasssearch",
                    title = "$code Final Exam",
                    location = locationOf(exam, section),
                    notes = "Final exam\n$notes",
                    year = examDate.year,
                    month = examDate.monthValue,
                    day = examDate.dayOfMonth,
                    startMinute = if (timed) exam.start else null,
                    endMinute = if (timed) exam.end else null,
                    isFinalExam = true,
                )
            }
        }
    }
    return events to summary
}

fun ScheduleExporter.contentValues(event: ScheduleExportEvent, calendarId: Long): ContentValues {
    val values = ContentValues()
    values.put(CalendarContract.Events.CALENDAR_ID, calendarId)
    values.put(CalendarContract.Events.TITLE, event.title)
    event.location?.let { values.put(CalendarContract.Events.EVENT_LOCATION, it) }
    values.put(CalendarContract.Events.DESCRIPTION, event.notes)
    val timed = event.startMinute != null && event.endMinute != null
    // CalendarContract requires all-day events to be stored in UTC at UTC midnights.
    values.put(CalendarContract.Events.EVENT_TIMEZONE, if (timed) "America/New_York" else "UTC")
    values.put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
    val start = event.startMinute
    val end = event.endMinute
    if (start != null && end != null) {
        values.put(CalendarContract.Events.ALL_DAY, 0)
        values.put(CalendarContract.Events.DTSTART, zonedMillis(event.year, event.month, event.day, start))
        if (event.isRecurring) {
            values.put(CalendarContract.Events.DURATION, duration(end - start))
            values.put(CalendarContract.Events.RRULE, rrule(event))
        } else {
            values.put(CalendarContract.Events.DTEND, zonedMillis(event.year, event.month, event.day, end))
        }
    } else {
        values.put(CalendarContract.Events.ALL_DAY, 1)
        val day = try {
            LocalDate.of(event.year, event.month, event.day)
        } catch (_: Exception) {
            null
        }
        if (day != null) {
            values.put(CalendarContract.Events.DTSTART, utcMidnightMillis(day))
            if (event.isRecurring) {
                values.put(CalendarContract.Events.DURATION, "P1D")
                values.put(CalendarContract.Events.RRULE, rrule(event))
            } else {
                values.put(CalendarContract.Events.DTEND, utcMidnightMillis(day.plusDays(1)))
            }
        }
    }
    return values
}

data class CalendarDestination(val id: Long, val account: String, val name: String)

fun ScheduleExporter.hasCalendarAccess(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

/** Null means permission was denied. Never offer a calendar whose destination we cannot identify. */
fun ScheduleExporter.writableCalendars(context: Context): List<CalendarDestination>? {
    if (!hasCalendarAccess(context)) return null
    val projection = arrayOf(
        Calendars._ID, Calendars.ACCOUNT_NAME, Calendars.CALENDAR_DISPLAY_NAME,
        Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE,
    )
    return try {
        context.contentResolver.query(
            Calendars.CONTENT_URI, projection,
            "${Calendars.VISIBLE}=1 AND ${Calendars.CALENDAR_ACCESS_LEVEL}>=?",
            arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null,
        )?.use { cursor ->
            val id = cursor.getColumnIndexOrThrow(Calendars._ID)
            val account = cursor.getColumnIndexOrThrow(Calendars.ACCOUNT_NAME)
            val name = cursor.getColumnIndexOrThrow(Calendars.CALENDAR_DISPLAY_NAME)
            val access = cursor.getColumnIndexOrThrow(Calendars.CALENDAR_ACCESS_LEVEL)
            val visible = cursor.getColumnIndexOrThrow(Calendars.VISIBLE)
            buildList {
                while (cursor.moveToNext()) {
                    if (cursor.getInt(visible) != 1 || cursor.getInt(access) < Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                    val accountName = cursor.getString(account)
                    val displayName = cursor.getString(name)
                    if (cursor.isNull(id) || accountName.isNullOrBlank() || displayName.isNullOrBlank()) continue
                    add(CalendarDestination(cursor.getLong(id), accountName, displayName))
                }
            }
        }.orEmpty()
    } catch (_: SecurityException) {
        null
    } catch (_: RuntimeException) {
        emptyList()
    }
}

/** Recheck the confirmed account, name and write access. Never fall back to another calendar. */
fun ScheduleExporter.insertAll(
    context: Context,
    events: List<ScheduleExportEvent>,
    destination: CalendarDestination,
): ScheduleCalendarOutcome {
    if (events.isEmpty()) return ScheduleCalendarOutcome.NothingToAdd
    val available = writableCalendars(context) ?: return ScheduleCalendarOutcome.Denied
    if (available.isEmpty()) return ScheduleCalendarOutcome.Failed("No calendar is available for new events.")
    if (destination !in available) return ScheduleCalendarOutcome.Failed("Calendar changed. Choose a calendar again.")
    var added = 0
    try {
        for (event in events) {
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, ScheduleExporter.contentValues(event, destination.id))
            if (uri != null) added += 1
        }
    } catch (error: SecurityException) {
        return ScheduleCalendarOutcome.Denied
    } catch (error: Exception) {
        return ScheduleCalendarOutcome.Failed(error.message ?: "Couldn’t add the events.")
    }
    return if (added == 0) ScheduleCalendarOutcome.NothingToAdd else ScheduleCalendarOutcome.Added(added)
}

/** `Plan - Term`, or the term alone when the plan name is blank. Used for both the calendar name and the file name. */
fun ScheduleExporter.calendarName(planName: String, termName: String): String =
    if (planName.isBlank()) termName else "$planName - $termName"

fun ScheduleExporter.calendarText(events: List<ScheduleExportEvent>, calendarName: String, nowMillis: Long = System.currentTimeMillis()): String {
    val lines = mutableListOf(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "PRODID:-//Term Organize//Schedule//EN",
        "CALSCALE:GREGORIAN",
        "METHOD:PUBLISH",
        "X-WR-CALNAME:${escapeIcs(calendarName)}",
        "X-WR-TIMEZONE:America/New_York",
        "BEGIN:VTIMEZONE",
        "TZID:America/New_York",
        "X-LIC-LOCATION:America/New_York",
        "BEGIN:DAYLIGHT",
        "TZOFFSETFROM:-0500",
        "TZOFFSETTO:-0400",
        "TZNAME:EDT",
        "DTSTART:19700308T020000",
        "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=2SU",
        "END:DAYLIGHT",
        "BEGIN:STANDARD",
        "TZOFFSETFROM:-0400",
        "TZOFFSETTO:-0500",
        "TZNAME:EST",
        "DTSTART:19701101T020000",
        "RRULE:FREQ=YEARLY;BYMONTH=11;BYDAY=1SU",
        "END:STANDARD",
        "END:VTIMEZONE",
    )
    val stamp = utcStamp(nowMillis)
    for (event in events) {
        val eventDate = try {
            LocalDate.of(event.year, event.month, event.day)
        } catch (_: Exception) {
            null
        } ?: continue
        lines += "BEGIN:VEVENT"
        lines += "UID:${event.uid}"
        lines += "DTSTAMP:$stamp"
        val start = event.startMinute
        val end = event.endMinute
        if (start != null && end != null) {
            lines += "DTSTART;TZID=America/New_York:${localStamp(event.year, event.month, event.day, start)}"
            lines += "DTEND;TZID=America/New_York:${localStamp(event.year, event.month, event.day, end)}"
        } else {
            lines += "DTSTART;VALUE=DATE:${dateStamp(event.year, event.month, event.day)}"
            val next = eventDate.plusDays(1)
            lines += "DTEND;VALUE=DATE:${dateStamp(next.year, next.monthValue, next.dayOfMonth)}"
        }
        if (event.isRecurring) {
            val lastDate = try {
                LocalDate.of(event.lastYear!!, event.lastMonth!!, event.lastDay!!)
            } catch (_: Exception) {
                null
            } ?: continue
            val days = event.weekdays.joinToString(",") { weekdayCodes[it] }
            val until = if (start != null && end != null) {
                untilStamp(lastDate.year, lastDate.monthValue, lastDate.dayOfMonth)
            } else {
                dateStamp(lastDate.year, lastDate.monthValue, lastDate.dayOfMonth)
            }
            lines += "RRULE:FREQ=WEEKLY;BYDAY=$days;UNTIL=$until"
        }
        lines += "SUMMARY:${escapeIcs(event.title)}"
        event.location?.let { lines += "LOCATION:${escapeIcs(it)}" }
        lines += "DESCRIPTION:${escapeIcs(event.notes)}"
        lines += "TRANSP:OPAQUE"
        lines += "END:VEVENT"
    }
    lines += "END:VCALENDAR"
    return lines.joinToString("\r\n") { foldIcs(it) } + "\r\n"
}

private fun weeklyEvent(
    plan: SchedulePlan,
    section: CourseSection,
    meeting: Meeting,
    number: Int,
    code: String,
    notes: String,
): ScheduleExportEvent? {
    val start = meeting.start ?: return null
    val end = meeting.end ?: return null
    val startDay = parseLocalDate(meeting.startDate) ?: return null
    val endDay = parseLocalDate(meeting.endDate) ?: return null
    val weekdays = meeting.days.indices
    if (weekdays.isEmpty()) return null
    val first = firstDay(startDay, weekdays) ?: return null
    if (first.isAfter(endDay)) return null
    return ScheduleExportEvent(
        uid = "${plan.id.lowercase(Locale.US)}-${section.crn}-$number@neuclasssearch",
        title = "$code ${section.classType}",
        location = locationOf(meeting, section),
        notes = notes,
        year = first.year,
        month = first.monthValue,
        day = first.dayOfMonth,
        startMinute = start,
        endMinute = end,
        weekdays = weekdays,
        lastYear = endDay.year,
        lastMonth = endDay.monthValue,
        lastDay = endDay.dayOfMonth,
    )
}

private fun firstDay(start: LocalDate, weekdays: List<Int>): LocalDate? {
    var day = start
    repeat(7) {
        if (day.dayOfWeek.value % 7 in weekdays) return day
        day = day.plusDays(1)
    }
    return null
}

private fun locationOf(meeting: Meeting, section: CourseSection): String? {
    if (meeting.isOnline || section.isOnline) return "Online"
    val label = meeting.longLocationLabel
    return if (label == "Location TBA") null else label
}

private fun parseLocalDate(iso: String?): LocalDate? {
    if (iso.isNullOrBlank()) return null
    val parts = iso.split("-")
    if (parts.size < 3) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val day = parts[2].take(2).toIntOrNull() ?: return null
    return try {
        LocalDate.of(year, month, day)
    } catch (_: Exception) {
        null
    }
}

private fun isoParts(iso: String?): IntArray? {
    val date = parseLocalDate(iso) ?: return null
    return intArrayOf(date.year, date.monthValue, date.dayOfMonth)
}

private fun duration(minutes: Int): String {
    val whole = minutes.coerceAtLeast(0)
    val hours = whole / 60
    val mins = whole % 60
    return when {
        hours > 0 && mins > 0 -> "PT${hours}H${mins}M"
        hours > 0 -> "PT${hours}H"
        else -> "PT${mins}M"
    }
}

private fun rrule(event: ScheduleExportEvent): String {
    val days = event.weekdays.joinToString(",") { weekdayCodes[it] }
    val year = event.lastYear ?: event.year
    val month = event.lastMonth ?: event.month
    val day = event.lastDay ?: event.day
    // All-day DTSTART is UTC midnight, so UNTIL must be lastDay 00:00:00Z or the New York end of day adds an extra occurrence.
    val allDay = event.startMinute == null || event.endMinute == null
    val until = if (allDay) {
        val lastDate = try {
            LocalDate.of(year, month, day)
        } catch (_: Exception) {
            null
        }
        if (lastDate != null) utcStamp(utcMidnightMillis(lastDate)) else untilStamp(year, month, day)
    } else {
        untilStamp(year, month, day)
    }
    return "FREQ=WEEKLY;BYDAY=$days;UNTIL=$until"
}

private fun zonedMillis(year: Int, month: Int, day: Int, minute: Int): Long =
    ZonedDateTime.of(year, month, day, minute / 60, minute % 60, 0, 0, TermCalendar.newYork).toInstant().toEpochMilli()

private fun utcMidnightMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun escapeIcs(text: String): String {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    return normalized
        .replace("\\", "\\\\")
        .replace(";", "\\;")
        .replace(",", "\\,")
        .replace("\n", "\\n")
}

/** Folds a content line to at most 75 octets per physical line, never splitting a character. */
private fun foldIcs(line: String): String {
    if (line.toByteArray(Charsets.UTF_8).size <= 75) return line
    val result = StringBuilder()
    var bytes = 0
    var limit = 75
    var index = 0
    while (index < line.length) {
        val point = line.codePointAt(index)
        val size = String(Character.toChars(point)).toByteArray(Charsets.UTF_8).size
        if (bytes + size > limit) {
            result.append("\r\n ")
            bytes = 0
            limit = 74
        }
        result.appendCodePoint(point)
        bytes += size
        index += Character.charCount(point)
    }
    return result.toString()
}

private fun dateStamp(year: Int, month: Int, day: Int) = "%04d%02d%02d".format(Locale.US, year, month, day)

private fun localStamp(year: Int, month: Int, day: Int, minute: Int) =
    "${dateStamp(year, month, day)}T%02d%02d00".format(Locale.US, minute / 60, minute % 60)

private fun utcStamp(millis: Long): String {
    val zoned = java.time.Instant.ofEpochMilli(millis).atZone(ZoneId.of("UTC"))
    return "%04d%02d%02dT%02d%02d%02dZ".format(
        Locale.US, zoned.year, zoned.monthValue, zoned.dayOfMonth, zoned.hour, zoned.minute, zoned.second,
    )
}

private fun untilStamp(year: Int, month: Int, day: Int): String =
    utcStamp(zonedMillis(year, month, day, 23 * 60 + 59) + 59_000L)
