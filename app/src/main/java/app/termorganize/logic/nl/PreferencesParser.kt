// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
// Deterministic stand-in for the Apple Intelligence preferences survey. The draft,
// grounding cues, and applied() rules follow ScheduleAssistant.swift.

package app.termorganize.logic.nl

import app.termorganize.core.model.DaySet
import app.termorganize.logic.schedule.BlockedTime
import app.termorganize.logic.schedule.BreakPreference
import app.termorganize.logic.schedule.DayLayout
import app.termorganize.logic.schedule.FormatPreference
import app.termorganize.logic.schedule.LunchBreak
import app.termorganize.logic.schedule.PreferenceStrength
import app.termorganize.logic.schedule.SchedulePreferences
import app.termorganize.logic.schedule.SeatPolicy
import app.termorganize.logic.schedule.TimeBand
import app.termorganize.logic.schedule.TimeLimit
import app.termorganize.logic.schedule.TimePreference
import java.util.Locale

enum class DraftWeekday(val day: DaySet) {
    SUNDAY(DaySet.SUNDAY), MONDAY(DaySet.MONDAY), TUESDAY(DaySet.TUESDAY), WEDNESDAY(DaySet.WEDNESDAY),
    THURSDAY(DaySet.THURSDAY), FRIDAY(DaySet.FRIDAY), SATURDAY(DaySet.SATURDAY),
}

enum class DraftTime(val band: TimeBand) {
    EARLY_MORNING(TimeBand.EARLY_MORNING), MORNING(TimeBand.MORNING), MIDDAY(TimeBand.MIDDAY),
    AFTERNOON(TimeBand.AFTERNOON), EVENING(TimeBand.EVENING), NIGHT(TimeBand.NIGHT),
}

enum class DraftLayout { FEWER_DAYS, SPREAD_OUT }
enum class DraftBreaks { AVOID_BACK_TO_BACK, TIME_TO_WALK }
enum class DraftFormat { IN_PERSON, ONLINE, HYBRID }
enum class DraftSeats { OPEN_SEATS_ONLY, WAITLIST_OK }

data class DraftBlockedTime(val label: String, val days: List<DraftWeekday>, val start: String, val end: String)

data class SchedulePreferencesDraft(
    val preferredTimes: List<DraftTime> = emptyList(),
    val avoidedTimes: List<DraftTime> = emptyList(),
    val earliestStart: String? = null,
    val latestEnd: String? = null,
    val timeLimitsAreFlexible: Boolean? = null,
    val daysOff: List<DraftWeekday> = emptyList(),
    val daysOffAreRequired: Boolean? = null,
    val layout: DraftLayout? = null,
    val maxClassesPerDay: Int? = null,
    val maxHoursPerDay: Int? = null,
    val breaks: DraftBreaks? = null,
    val wantsLunchBreak: Boolean? = null,
    val blockedTimes: List<DraftBlockedTime> = emptyList(),
    val format: DraftFormat? = null,
    val seats: DraftSeats? = null,
    // Evidence from the weekday match after timed shifts have been removed.
    internal val hasAllDayWork: Boolean = false,
) {
    val isEmpty: Boolean
        get() = preferredTimes.isEmpty() && avoidedTimes.isEmpty() && earliestStart == null && latestEnd == null &&
            daysOff.isEmpty() && layout == null && maxClassesPerDay == null && maxHoursPerDay == null &&
            breaks == null && wantsLunchBreak != true && blockedTimes.isEmpty() && format == null && seats == null

    val filledCount: Int
        get() {
            var n = 0
            if (preferredTimes.isNotEmpty()) n++
            if (avoidedTimes.isNotEmpty()) n++
            if (earliestStart != null) n++
            if (latestEnd != null) n++
            if (daysOff.isNotEmpty()) n++
            if (layout != null) n++
            if (maxClassesPerDay != null || maxHoursPerDay != null) n++
            if (breaks != null) n++
            if (wantsLunchBreak == true) n++
            n += blockedTimes.size
            if (format != null) n++
            if (seats != null) n++
            return n
        }

    fun applied(base: SchedulePreferences): SchedulePreferences {
        var p = base
        val times = p.timeOfDay.toMutableMap()
        preferredTimes.forEach { times[it.band] = TimePreference.PREFER }
        avoidedTimes.forEach { times[it.band] = TimePreference.AVOID }
        p = p.copy(timeOfDay = times)
        val strength = if (timeLimitsAreFlexible == true) PreferenceStrength.PREFERRED else PreferenceStrength.REQUIRED
        minutes(earliestStart)?.takeIf { it < 24 * 60 }?.let { p = p.copy(earliestStart = TimeLimit(it, strength)) }
        minutes(latestEnd)?.takeIf { it > (p.earliestStart?.minutes ?: 0) }?.let { p = p.copy(latestEnd = TimeLimit(it, strength)) }
        if (daysOff.isNotEmpty()) {
            val days = daysOff.fold(DaySet(0)) { acc, day -> acc.union(day.day) }
            p = p.copy(daysOff = days, daysOffStrength = if (daysOffAreRequired == true) PreferenceStrength.REQUIRED else PreferenceStrength.PREFERRED)
        }
        p = when (layout) {
            DraftLayout.FEWER_DAYS -> p.copy(dayLayout = DayLayout.FEWER_DAYS)
            DraftLayout.SPREAD_OUT -> p.copy(dayLayout = DayLayout.SPREAD_OUT)
            null -> p
        }
        if (maxClassesPerDay != null && maxClassesPerDay in 1..8) p = p.copy(maxClassesPerDay = maxClassesPerDay)
        if (maxHoursPerDay != null && maxHoursPerDay in 1..12) p = p.copy(maxMinutesPerDay = maxHoursPerDay * 60)
        p = when (breaks) {
            DraftBreaks.AVOID_BACK_TO_BACK -> p.copy(breaks = BreakPreference.AVOID_BACK_TO_BACK)
            DraftBreaks.TIME_TO_WALK -> p.copy(breaks = BreakPreference.AT_LEAST, minimumBreakMinutes = 15, minimumBreakStrength = PreferenceStrength.PREFERRED)
            null -> p
        }
        if (wantsLunchBreak == true && p.lunch == null) p = p.copy(lunch = LunchBreak())
        val blocks = p.blockedTimes.toMutableList()
        for (block in blockedTimes.take(MAX_BLOCKED_TIMES)) {
            val start = minutes(block.start) ?: continue
            var end = minutes(block.end) ?: continue
            if (end <= start && end < 12 * 60 && end + 12 * 60 <= 24 * 60) end += 12 * 60
            val days = block.days.fold(DaySet(0)) { acc, day -> acc.union(day.day) }
            val candidate = BlockedTime(label = block.label, days = days, start = start, end = end)
            if (!candidate.isValid) continue
            val label = candidate.label.trim().lowercase(Locale.US)
            val duplicate = blocks.any { it.label.lowercase(Locale.US) == label && it.days == candidate.days && it.start == candidate.start && it.end == candidate.end }
            if (!duplicate) blocks += candidate
        }
        p = p.copy(blockedTimes = blocks)
        p = when (format) {
            DraftFormat.IN_PERSON -> p.copy(format = FormatPreference.IN_PERSON)
            DraftFormat.ONLINE -> p.copy(format = FormatPreference.ONLINE)
            DraftFormat.HYBRID -> p.copy(format = FormatPreference.HYBRID)
            null -> p
        }
        p = when (seats) {
            DraftSeats.OPEN_SEATS_ONLY -> p.copy(seats = SeatPolicy.OPEN_ONLY)
            DraftSeats.WAITLIST_OK -> p.copy(seats = SeatPolicy.WAITLIST_OK)
            null -> p
        }
        return p.normalized()
    }

    fun grounded(description: String): SchedulePreferencesDraft {
        if (!ScheduleAssistant.isEnglish(description)) return this
        val text = " ${description.lowercase(Locale.US)} "
        fun mentions(cues: List<String>) = cues.any { it in text }
        var copy = this
        if (!mentions(Cues.format)) copy = copy.copy(format = null)
        if (!mentions(Cues.seats)) copy = copy.copy(seats = null)
        if (!mentions(Cues.breaks)) copy = copy.copy(breaks = null)
        if (!mentions(Cues.lunch)) copy = copy.copy(wantsLunchBreak = null)
        if (!mentions(Cues.layout)) copy = copy.copy(layout = null)
        val perDay = mentions(Cues.perDay) && hasQuantity(text)
        if (!(perDay && "class" in text)) copy = copy.copy(maxClassesPerDay = null)
        if (!(perDay && "hour" in text)) copy = copy.copy(maxHoursPerDay = null)
        val clauses = clauses(text)
        fun has(cues: List<String>, clause: String) = cues.any { it in clause }
        val limitClauses = clauses.filter { has(Cues.timeLimit, it) }
        val offClauses = clauses.filter { has(Cues.weekday, it) && has(Cues.off, it) }
        return copy.copy(
            timeLimitsAreFlexible = limitClauses.isNotEmpty() && limitClauses.all { has(Cues.soft, it) && !has(Cues.firm, it) },
            daysOffAreRequired = hasAllDayWork || offClauses.any { has(Cues.firm, it) || has(Cues.noClassesOn, it) },
        )
    }

    companion object {
        const val MAX_BLOCKED_TIMES = 8

        fun minutes(text: String?): Int? {
            if (text == null) return null
            var s = text.lowercase(Locale.US).filter { !it.isWhitespace() && it != '.' }
            when (s) {
                "noon" -> return 12 * 60
                "midnight" -> return 24 * 60
            }
            var meridiem: Boolean? = null
            if (s.endsWith("am")) { meridiem = false; s = s.dropLast(2) }
            else if (s.endsWith("pm")) { meridiem = true; s = s.dropLast(2) }
            if (s.isEmpty()) return null
            val hour: Int
            var minute = 0
            val colon = s.indexOf(':')
            if (colon >= 0) {
                hour = s.substring(0, colon).toIntOrNull() ?: return null
                minute = s.substring(colon + 1).toIntOrNull() ?: return null
            } else if (s.length in 3..4 && s.all { it.isDigit() }) {
                val number = s.toInt()
                hour = number / 100
                minute = number % 100
            } else {
                hour = s.toIntOrNull() ?: return null
            }
            if (hour !in 0..24 || minute !in 0..59) return null
            var h = hour
            if (meridiem != null) {
                if (h !in 1..12) return null
                if (meridiem && h < 12) h += 12
                if (!meridiem && h == 12) h = 0
            }
            val total = h * 60 + minute
            return if (total <= 24 * 60) total else null
        }

        private fun hasQuantity(text: String): Boolean {
            if (text.any { it.isDigit() }) return true
            return listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "twelve", "couple", "no more than", "at most", "max").any { it in text }
        }

        private fun clauses(text: String): List<String> {
            var parts = listOf(text)
            for (separator in listOf(",", ";", ".", "\n", " and ", " but ")) {
                parts = parts.flatMap { it.split(separator) }
            }
            return parts.map { it.trim() }.filter { it.isNotEmpty() }
        }
    }
}

private object Cues {
    val format = listOf("online", "remote", "virtual", "zoom", "in person", "in-person", "on campus", "on-campus", "hybrid", "face to face", "face-to-face")
    val seats = listOf("seat", "waitlist", "wait list", "wait-list", "capacity", "full class", "full section", "open section", "open class", "closed class")
    val breaks = listOf("back to back", "back-to-back", "walk", "between class", "between building", "break between", "gap", "rush", "far apart", "time to get", "travel")
    val lunch = listOf("lunch", "meal", " eat ")
    val perDay = listOf("per day", "a day", "each day", "every day", "in a day", "in one day", "daily", "same day")
    val layout = listOf("few days", "fewer days", "fewest days", "spread", "evenly", "compact", "long weekend", "bunch", "pack ", "cram", "consolidat", "every day", "each day", "all week", "days a week", "days per week", "days on campus")
    val timeLimit = listOf("before", "after", "earlier than", "later than", "start", "finish", "end by", "done by", "out by", "no classes", "nothing")
    val weekday = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    val off = listOf(" off", "free", "no class", "without class", "skip", "nothing on")
    val noClassesOn = listOf("no class on", "no classes on", "nothing on")
    val firm = listOf("must", "have to", "has to", "need to", "i need", "can't", "can’t", "cannot", "can not", "no way", "never", "always", "required", "i work", "my job", "my shift", "shifts", "only available")
    val soft = listOf("ideally", "prefer", "if possible", "if i can", "if it's possible", "would like", "i'd like", "i’d like", "id like", "rather", "hopefully", "try to", "nice if", "would be nice", "wish")
}

object PreferencesParser {
    fun parse(description: String, base: SchedulePreferences = SchedulePreferences()): SchedulePreferences {
        val draft = interpret(description).grounded(description)
        return draft.applied(base)
    }

    /** What the description says, before [SchedulePreferencesDraft.grounded] checks it against the student's words. */
    fun interpret(description: String): SchedulePreferencesDraft = SentenceReader(description).read()
}

/**
 * The on-device model is not available on Android. These messages are the same ones the survey
 * shows when a description cannot be used; [PreferencesParser] is what actually reads a sentence.
 */
object ScheduleAssistant {
    /**
     * The longest description read in one pass. Swift's `maxDescriptionLength` counts characters as people
     * see them; this counts UTF-16 code units, so an emoji uses at least two.
     */
    const val MAX_DESCRIPTION_LENGTH = 1_500

    /**
     * Trims what Swift's `whitespacesAndNewlines` trims. Kotlin's own `trim()` differs at the edges: it
     * also removes U+001C to U+001F, and it keeps U+0085 and U+200B. Both keep U+0000.
     */
    fun trimmed(description: String): String = description.trim { it in SWIFT_WHITESPACE }

    /** [Failure.DescriptionTooLong] when a [trimmed] description is over [MAX_DESCRIPTION_LENGTH], else null. */
    fun lengthFailure(description: String): Failure? =
        if (description.length > MAX_DESCRIPTION_LENGTH) Failure.DescriptionTooLong else null

    private val SWIFT_WHITESPACE: Set<Char> =
        (('\u0009'..'\u000D') + '\u0020' + '\u0085' + '\u00A0' + '\u1680' + ('\u2000'..'\u200B') +
            '\u2028' + '\u2029' + '\u202F' + '\u205F' + '\u3000').toSet()

    /**
     * A name such as "caf\u00E9" doesn't make a sentence foreign, so text with other letters is still
     * English when enough of its words are ones that only English uses.
     */
    fun isEnglish(text: String): Boolean {
        if (text.none { it.isLetter() && it.code > 127 }) return true
        val words = text.lowercase(Locale.US).split(Regex("[^\\p{L}'\u2019]+")).filter { it.isNotEmpty() }
        val english = words.count { it in ENGLISH_WORDS }
        return english >= 2 && english * 4 >= words.size
    }

    private val ENGLISH_WORDS = setOf(
        "i", "i'd", "i\u2019d", "i'm", "i\u2019m", "the", "and", "or", "but", "my", "with", "want", "need", "like", "have", "must", "off", "free", "not",
        "before", "after", "nothing", "class", "classes", "work", "day", "days", "ideally", "prefer", "avoid", "done", "by", "at", "most", "than",
        "morning", "mornings", "afternoon", "afternoons", "evening", "evenings", "night", "nights", "lunch",
        "monday", "mondays", "tuesday", "tuesdays", "wednesday", "wednesdays", "thursday", "thursdays", "friday", "fridays",
        "saturday", "saturdays", "sunday", "sundays",
    )

    enum class Availability(val note: String?) {
        AVAILABLE(null),
        DEVICE_NOT_ELIGIBLE("Apple Intelligence isn\u2019t available on this device, but the survey below still works."),
        NOT_ENABLED("Turn on Apple Intelligence in Settings to describe your week in your own words. The survey below works without it."),
        NOT_READY("Apple Intelligence isn\u2019t ready yet. Try again later; the survey below works in the meantime."),
        UNSUPPORTED_LANGUAGE("Apple Intelligence doesn\u2019t support your language yet, but the survey below still works."),
        UNAVAILABLE("Apple Intelligence isn\u2019t available right now, but the survey below still works."),
    }

    sealed class Failure {
        data object EmptyDescription : Failure()
        data object DescriptionTooLong : Failure()
        data object Guardrail : Failure()
        data object ContextTooLarge : Failure()
        data object UnsupportedLanguage : Failure()
        data object Busy : Failure()
        data object TimedOut : Failure()
        data object NothingFound : Failure()
        data class Failed(val detail: String) : Failure()
        data class Unavailable(val availability: Availability) : Failure()

        val message: String
            get() = when (this) {
                is Unavailable -> availability.note ?: "Apple Intelligence isn\u2019t available right now."
                EmptyDescription -> "Describe the schedule you want first."
                DescriptionTooLong -> "That\u2019s a lot to read at once. Try describing the most important things in a few sentences."
                Guardrail -> "Apple Intelligence couldn\u2019t use that description. Try rephrasing it, or fill in the survey yourself."
                ContextTooLarge -> "That description is too long for Apple Intelligence. Shorten it, or fill in the survey yourself."
                UnsupportedLanguage -> "Apple Intelligence can\u2019t read that language yet. Try English, or fill in the survey yourself."
                Busy -> "Apple Intelligence is busy right now. Try again in a moment."
                TimedOut -> "Apple Intelligence took too long. Try a shorter description, or fill in the survey yourself."
                NothingFound -> "Couldn\u2019t find any schedule wishes in that. Try mentioning times, days or commitments, like \u201cno classes before 10\u201d or \u201cwork Tuesdays 1\u20135\u201d."
                is Failed -> "Something went wrong reading that. Try again, or fill in the survey yourself."
            }
    }
}
