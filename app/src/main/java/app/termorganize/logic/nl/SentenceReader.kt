// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
// Reads a description into the draft that the on-device model fills in on Apple platforms.
// It follows the field guides and instructions in ScheduleAssistant.swift.

package app.termorganize.logic.nl

import java.util.Locale

/**
 * Reads one description. Each subject is found together with the words around it in the same clause,
 * and those words decide whether the student wants it, wants to avoid it, or does not mind.
 * Phrases that have been read are blanked out, so "nothing after noon" is not also a wish about midday.
 */
internal class SentenceReader(description: String) {
    private var text = normalize(description)

    fun read(): SchedulePreferencesDraft {
        val blocked = readBlockedTimes().toMutableList()
        readWindows(blocked)
        readLimits()
        val (maxClasses, maxHours) = readDailyCaps()
        val preferred = linkedSetOf<DraftTime>()
        val avoided = linkedSetOf<DraftTime>()
        readPersonas(preferred, avoided)
        readBands(preferred, avoided)
        val layout = readLayout()
        val (daysOff, hasAllDayWork) = readDaysOff()
        return SchedulePreferencesDraft(
            preferredTimes = preferred.toList(),
            avoidedTimes = avoided.toList(),
            earliestStart = earliest,
            latestEnd = latest,
            daysOff = daysOff,
            hasAllDayWork = hasAllDayWork,
            layout = layout,
            maxClassesPerDay = maxClasses,
            maxHoursPerDay = maxHours,
            breaks = readBreaks(),
            wantsLunchBreak = if (wantsLunch()) true else null,
            blockedTimes = blocked,
            format = readFormat(),
            seats = readSeats(),
        )
    }

    // Clauses and polarity

    private enum class Polarity { WANTED, UNWANTED, INDIFFERENT, UNSTATED }

    private fun before(start: Int, floor: Int = 0): String {
        val context = text.substring(floor, start)
        val boundary = BOUNDARY.findAll(context).lastOrNull() ?: return context
        return context.substring(boundary.range.last + 1)
    }

    private fun after(end: Int, ceiling: Int = text.length): String {
        val context = text.substring(end, ceiling)
        val boundary = BOUNDARY.find(context) ?: return context
        return context.substring(0, boundary.range.first)
    }

    private fun blank(start: Int, end: Int) {
        text = text.replaceRange(start, end, ";".repeat(end - start))
    }

    /** The last cue before a subject decides: "I hate evenings, I like mornings". */
    private fun polarityBefore(context: String): Polarity {
        EXCEPT.find(context)?.let {
            return if (polarityBefore(context.substring(0, it.range.first)) == Polarity.UNWANTED) Polarity.WANTED else Polarity.UNWANTED
        }
        val cue = CUES.findAll(context).lastOrNull() ?: return Polarity.UNSTATED
        return when {
            cue.groupValues[1].isNotEmpty() -> Polarity.INDIFFERENT
            cue.groupValues[2].isNotEmpty() -> Polarity.UNWANTED
            else -> Polarity.WANTED
        }
    }

    private fun polarityAfter(context: String): Polarity = when {
        AFTER_INDIFFERENT.containsMatchIn(context) -> Polarity.INDIFFERENT
        AFTER_UNWANTED.containsMatchIn(context) -> Polarity.UNWANTED
        AFTER_WANTED.containsMatchIn(context) -> Polarity.WANTED
        else -> Polarity.UNSTATED
    }

    private class Item(val value: String, val start: Int, val end: Int, val polarity: Polarity)

    /**
     * Finds coordinated lists such as "mornings, evenings, or nights" and gives every item the polarity
     * of the whole list. In "no mornings, afternoons preferred" the words after the list belong to its end.
     */
    private fun items(list: Regex, item: Regex, commaCarries: Boolean = true): List<Item> {
        val groups = list.findAll(text).toList()
        val result = mutableListOf<Item>()
        groups.forEachIndexed { index, group ->
            val start = group.range.first
            val end = group.range.last + 1
            val previousEnd = if (index == 0) 0 else groups[index - 1].range.last + 1
            val nextStart = if (index == groups.lastIndex) text.length else groups[index + 1].range.first
            val lead = before(start, previousEnd)
            var first = polarityBefore(lead)
            if (COMMITMENT.containsMatchIn(lead)) first = if (first == Polarity.UNWANTED) Polarity.INDIFFERENT else Polarity.UNWANTED
            if (first == Polarity.UNSTATED && VERB_START.containsMatchIn(lead)) first = polarityBefore(before(maxOf(0, start - lead.length - " and ".length)))
            val last = polarityAfter(after(end, nextStart))
            val found = item.findAll(text, start).takeWhile { it.range.last < end }.toList()
            // "No evenings, mornings and afternoons are best": the words after a list reach back to its last plain comma.
            val tail = found.indices.lastOrNull { it > 0 && PLAIN_COMMA.matches(text.substring(found[it - 1].range.last + 1, found[it].range.first)) }
                ?: found.lastIndex
            val carries = commaCarries || CONJUNCTION.containsMatchIn(group.value)
            found.forEachIndexed { i, match ->
                val polarity = when {
                    first == Polarity.UNSTATED -> last
                    last == Polarity.UNSTATED -> if (carries || i == 0) first else Polarity.UNSTATED
                    found.size > 1 -> if (i >= tail) last else first
                    first == Polarity.WANTED && last == Polarity.UNWANTED -> last
                    else -> first
                }
                result += Item(match.value, match.range.first, match.range.last + 1, polarity)
            }
        }
        return result
    }

    // Weekly commitments

    private fun readBlockedTimes(): List<DraftBlockedTime> {
        val result = mutableListOf<DraftBlockedTime>()
        val reads = mutableListOf<IntRange>()
        var previousEnd = -1
        var previousLabel: String? = null
        for (match in BLOCK.findAll(text)) {
            val daysFirst = match.groupValues[1].isNotEmpty()
            val dayText = if (daysFirst) match.groupValues[1] else match.groupValues[6]
            val (startToken, endToken) = if (daysFirst) match.groupValues[2] to match.groupValues[3] else match.groupValues[4] to match.groupValues[5]
            if (AND_RANGE.containsMatchIn(match.value) && "between" !in match.value) continue
            val start = match.range.first
            val end = match.range.last + 1
            val lead = before(start, maxOf(0, previousEnd))
            val label = label(lead)
            val polarity = polarityBefore(lead)
            // Check the full phrase too. Trimming the label drops "in" from "in person sections".
            // A wish cue plus a class noun is a class request in any modifier order, not a commitment.
            val aboutClasses = label.isEmpty() || CLASS_LABEL.containsMatchIn(label) || FORMAT_CLASS.containsMatchIn(lead) ||
                (polarity == Polarity.WANTED && CLASS_WORD.containsMatchIn(lead))
            val refused = polarity == Polarity.UNWANTED
            val busy = BUSY.containsMatchIn(lead)
            val stated = polarity != Polarity.UNSTATED || AVAILABLE.containsMatchIn(lead) || label.isNotEmpty()
            var readTo = end
            val name = when {
                aboutClasses && (refused || busy) -> DEFAULT_LABEL
                !aboutClasses && !refused && !AVAILABLE.containsMatchIn(lead) -> label
                // "I want classes Tuesdays 10-2" and "no choir Tuesdays" are not commitments.
                stated -> null
                previousEnd >= 0 && CONNECTOR.matches(text.substring(previousEnd, start)) -> previousLabel
                else -> TRAILING_LABEL.find(after(end))?.let { trail ->
                    readTo = end + trail.range.last + 1
                    label(trail.groupValues[1]).ifEmpty { null }
                }
            }
            val times = range(startToken, endToken)
            if (name != null && times != null) {
                result += DraftBlockedTime(name.replaceFirstChar { it.titlecase(Locale.US) }, weekdays(dayText), times.first, times.second)
                reads += (start - lead.length) until readTo
            } else {
                reads += start until end
            }
            previousEnd = end
            previousLabel = name
        }
        reads.forEach { blank(it.first, it.last + 1) }
        return result
    }

    /** The commitment's name: the last few words before its days, without "I have", "my" and the like. */
    private fun label(context: String): String =
        context.trim().split(WHITESPACE).filter { it.isNotEmpty() }
            .dropWhile { it in LABEL_FILLER }.dropLastWhile { it in LABEL_FILLER }
            .takeLast(4).dropWhile { it in LABEL_FILLER }.joinToString(" ")

    /** "Classes between 10 and 4" sets both limits; "no classes between 12 and 1" blocks that hour. */
    private fun readWindows(blocked: MutableList<DraftBlockedTime>) {
        for (match in WINDOW.findAll(text).toList()) {
            val start = match.range.first
            val end = match.range.last + 1
            val lead = before(start)
            if (!WINDOW_SUBJECT.containsMatchIn(lead) || COMMITMENT.containsMatchIn(lead) || LUNCH.containsMatchIn(lead)) continue
            val times = range(match.groupValues[1], match.groupValues[2]) ?: continue
            when (polarityBefore(lead)) {
                Polarity.INDIFFERENT -> Unit
                Polarity.UNWANTED -> blocked += DraftBlockedTime(DEFAULT_LABEL, DraftWeekday.entries, times.first, times.second)
                else -> {
                    if (earliest == null) earliest = times.first
                    if (latest == null) latest = times.second
                }
            }
            blank(start, end)
        }
    }

    // Start and finish limits

    private var earliest: String? = null
    private var latest: String? = null

    // Connected limits share both negation and weekday scope, even when the day comes last.
    private class LimitGroup(val unwanted: Boolean, var daySpecific: Boolean = false)
    private class Limit(val start: Int, val end: Int, val clock: String, val isStart: Boolean?, val group: LimitGroup, val days: List<DraftWeekday>)

    private fun readLimits() {
        val limits = mutableListOf<Limit>()
        for (match in LIMIT.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            val floor = limits.lastOrNull()?.end ?: 0
            val previous = limits.lastOrNull()?.takeIf { CONNECTOR.matches(text.substring(it.end, start)) }
            val lead = before(start, floor)
            val polarity = polarityBefore(lead)
            val commitment = COMMITMENT.containsMatchIn(lead)
            val group = previous?.group ?: LimitGroup(polarity == Polarity.UNWANTED || commitment)
            val unwanted = group.unwanted
            val starts = STARTS.containsMatchIn(lead)
            val ends = ENDS.containsMatchIn(lead)
            val isStart: Boolean? = when {
                polarity == Polarity.INDIFFERENT || (commitment && polarity == Polarity.UNWANTED) -> null
                else -> when (match.groupValues[1]) {
                    "before", "prior to", "earlier than" -> if (unwanted) (if (ends) null else true) else if (starts) null else false
                    "after", "later than" -> if (unwanted) (if (starts) null else false) else if (ends) null else true
                    "past" -> if (unwanted && !starts) false else null
                    "until", "till", "til" -> if (unwanted) true else if (WINDOW_SUBJECT.containsMatchIn(lead)) false else null
                    "by" -> if (!unwanted && LEAVES.containsMatchIn(lead)) false else null
                    else -> if (unwanted) null else if (starts) true else if (ends) false else null
                }
            }
            val ownDays = weekdays(match.groupValues[3]) + if (DAY_FREE.containsMatchIn(lead)) emptyList() else weekdays(lead)
            // An opening weekday phrase carries across its comma, and a coordinated limit inherits the
            // weekday scope of the limit it follows: "On Fridays, nothing after 3".
            val carried = if (ownDays.isEmpty()) carriedDays(floor, start, lead) else emptyList()
            val inherited = if (ownDays.isEmpty() && carried.isEmpty()) {
                limits.lastOrNull()?.takeIf { SCOPE_CONNECTOR.matches(text.substring(it.end, start)) }?.days.orEmpty()
            } else emptyList()
            val days = ownDays + carried + inherited
            // A limit for one day can't be told from a limit for the whole week in the draft, so it is left out.
            val oneDay = days.isNotEmpty() && !days.containsAll(WORK_WEEK)
            if (oneDay) group.daySpecific = true
            val from = if (oneDay) start - lead.length else start
            limits += Limit(from, end, match.groupValues[2], isStart, group, days)
        }
        for (limit in limits) {
            if (limit.group.daySpecific) continue
            if (limit.isStart == true && earliest == null) earliest = clock(limit.clock, 1..5)
            if (limit.isStart == false && latest == null) latest = clock(limit.clock, 1..11)
        }
        limits.forEach { blank(it.start, it.end) }
    }

    /**
     * An opening weekday phrase carries across its comma to the limits that follow, so "On Fridays,
     * nothing after 3" is Friday only. A weekday that belongs to its own request, as in "Fridays off,
     * nothing after 4", does not carry, and neither does one across a new sentence or a "but" clause.
     */
    private fun carriedDays(floor: Int, start: Int, lead: String): List<DraftWeekday> {
        if (DAY_TOKEN.containsMatchIn(lead)) return emptyList()
        val context = text.substring(floor, start)
        val boundary = BOUNDARY.findAll(context).lastOrNull() ?: return emptyList()
        if (boundary.value != ",") return emptyList()
        val opening = context.substring(0, boundary.range.first)
        val segment = if (OPENING_DAYS.matches(opening)) opening
            else BOUNDARY.findAll(opening).lastOrNull()?.let { opening.substring(it.range.last + 1) } ?: opening
        return if (OPENING_DAYS.matches(segment)) weekdays(segment) else emptyList()
    }

    // Daily limits

    private class Cap(val count: Int?, val isHours: Boolean, val daily: Boolean, val connectedToPrevious: Boolean)

    private fun readDailyCaps(): Pair<Int?, Int?> {
        val matches = COUNT.findAll(text).toList()
        val caps = mutableListOf<Cap>()
        // Bound each search by the adjacent counts so long lists never rescan the prefix or suffix.
        for ((index, match) in matches.withIndex()) {
            val start = match.range.first
            val end = match.range.last + 1
            val previousEnd = matches.getOrNull(index - 1)?.range?.last?.plus(1) ?: 0
            val nextStart = matches.getOrNull(index + 1)?.range?.first ?: text.length
            val previous = caps.lastOrNull()?.takeIf { CAP_CONNECTOR.matches(text.substring(previousEnd, start)) }
            val lead = before(start, previousEnd)
            val clause = after(end, nextStart)
            val isHours = match.groupValues[2].startsWith("h")
            val number = match.groupValues[1].toIntOrNull()
            val atMost = AT_MOST.containsMatchIn(lead) || CAP_AFTER.containsMatchIn(match.value + clause) || (previous?.count != null && lead.isBlank())
            val fewerThan = FEWER_THAN.containsMatchIn(lead)
            val refused = AT_LEAST.containsMatchIn(lead) || CAP_COMMITMENT.containsMatchIn(lead) || OTHER_PERIOD.containsMatchIn(clause) ||
                (!atMost && !fewerThan && polarityBefore(lead) in setOf(Polarity.UNWANTED, Polarity.INDIFFERENT)) ||
                (isHours && (OTHER_HOURS.containsMatchIn(clause) || !(atMost || fewerThan || OF_CLASS.containsMatchIn(clause))))
            val count = number?.takeUnless { refused }?.let { if (fewerThan && !isHours) it - 1 else it }
            caps += Cap(count, isHours, PER_DAY.containsMatchIn(clause) || PER_DAY.containsMatchIn(lead), previous != null)
        }
        // Carry "a day" back through a list once. The first usable count of each kind wins.
        var carryDaily = false
        var classes: Int? = null
        var hours: Int? = null
        for (cap in caps.asReversed()) {
            val daily = cap.daily || carryDaily
            carryDaily = daily && cap.connectedToPrevious
            if (!daily || cap.count == null) continue
            if (cap.isHours) hours = cap.count else classes = cap.count
        }
        return classes to hours
    }

    // Parts of the day

    private fun readPersonas(preferred: MutableSet<DraftTime>, avoided: MutableSet<DraftTime>) {
        for (persona in items(PERSONA, PERSONA)) {
            val early = "owl" !in persona.value && "night" !in persona.value && "evening" !in persona.value
            val own = if (early) listOf(DraftTime.EARLY_MORNING, DraftTime.MORNING) else listOf(DraftTime.AFTERNOON, DraftTime.EVENING, DraftTime.NIGHT)
            val other = if (early) listOf(DraftTime.EVENING, DraftTime.NIGHT) else listOf(DraftTime.EARLY_MORNING, DraftTime.MORNING)
            when (persona.polarity) {
                Polarity.UNWANTED -> avoided += if (early) own else listOf(DraftTime.NIGHT)
                Polarity.INDIFFERENT -> Unit
                else -> { preferred += own; avoided += other }
            }
        }
        PERSONA.findAll(text).toList().forEach { blank(it.range.first, it.range.last + 1) }
    }

    private fun readBands(preferred: MutableSet<DraftTime>, avoided: MutableSet<DraftTime>) {
        for (item in items(BAND_LIST, BAND)) {
            // "No Friday afternoons" says nothing about the other afternoons.
            if (DAY_BEFORE.containsMatchIn(text.substring(0, item.start)) || DAY_AFTER.containsMatchIn(text.substring(item.end))) continue
            if (before(item.start).let { EXCEPT.containsMatchIn(it) && DAY_TOKEN.containsMatchIn(it) }) continue
            val time = when {
                item.value.startsWith("early") -> DraftTime.EARLY_MORNING
                "morning" in item.value -> DraftTime.MORNING
                "afternoon" in item.value -> DraftTime.AFTERNOON
                "evening" in item.value -> DraftTime.EVENING
                "night" in item.value -> DraftTime.NIGHT
                else -> DraftTime.MIDDAY
            }
            if (time == DraftTime.MIDDAY && LUNCH.containsMatchIn(before(item.start) + after(item.end))) continue
            when (item.polarity) {
                Polarity.UNWANTED -> avoided += time
                Polarity.INDIFFERENT -> Unit
                else -> preferred += time
            }
        }
    }

    // Days off

    private fun readDaysOff(): Pair<List<DraftWeekday>, Boolean> {
        val result = linkedSetOf<DraftWeekday>()
        var hasAllDayWork = false
        for (match in DAY_LIST.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            val context = text.substring(0, start)
            val boundary = BOUNDARY.findAll(context).lastOrNull()
            val lead = boundary?.let { context.substring(it.range.last + 1) } ?: context
            // A bare "not" after a work statement denies work that day: "I work Fridays, not Mondays".
            if (deniesWork(lead, context, boundary)) continue
            val rest = text.substring(end)
            if (BAND_AFTER.containsMatchIn(rest) || EXCEPT_AFTER.containsMatchIn(rest)) continue
            var days = weekdays(match.value)
            if (days.containsAll(WORK_WEEK)) continue
            val polarity = polarityBefore(lead)
            val off = OFF_AFTER.find(rest)
            val work = WORK_BEFORE.containsMatchIn(lead) && polarity != Polarity.UNWANTED
            val wanted = when {
                off != null && OFF_NOT_NEEDED.containsMatchIn(rest.substring(off.range.last + 1)) -> false
                off != null -> when (polarity) {
                    Polarity.INDIFFERENT -> false
                    Polarity.UNWANTED -> days.size > 1 && PLAIN_NO.containsMatchIn(lead)
                    else -> true
                }
                BUSY_BEFORE.containsMatchIn(lead) -> true
                FREE_PERSON.containsMatchIn(lead) -> false
                OFF_BEFORE.containsMatchIn(lead) -> polarity != Polarity.UNWANTED && polarity != Polarity.INDIFFERENT
                work -> true
                EXCEPT.containsMatchIn(lead) -> polarity == Polarity.UNWANTED
                else -> NO_CLASSES_BEFORE.containsMatchIn(lead) && polarity == Polarity.UNWANTED
            }
            if (!wanted) continue
            if (off == null && days.size > 1 && polarityAfter(after(end)) in setOf(Polarity.INDIFFERENT, Polarity.WANTED)) days = days.dropLast(1)
            if (work) hasAllDayWork = true
            result += days
        }
        if (LONG_WEEKEND.findAll(text).any { isWished(it) }) result += DraftWeekday.FRIDAY
        return result.toList() to hasAllDayWork
    }

    /** "I work Fridays, not Mondays" denies work on Monday; it does not ask for Monday off. */
    private fun deniesWork(lead: String, context: String, boundary: MatchResult?): Boolean {
        val words = lead.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        val last = words.lastOrNull() ?: return false
        if (last !in DENIAL_WORDS) return false
        val prefix = lead.trim().removeSuffix(last).trim()
        val workContext = if (prefix.isNotEmpty()) prefix else {
            val prior = boundary?.let { context.substring(0, it.range.first) } ?: return false
            BOUNDARY.findAll(prior).lastOrNull()?.let { prior.substring(it.range.last + 1) } ?: prior
        }
        return COMMITMENT.containsMatchIn(workContext)
    }

    // Single choices

    private fun polarity(match: MatchResult): Polarity {
        val first = polarityBefore(before(match.range.first))
        return if (first == Polarity.UNSTATED) polarityAfter(after(match.range.last + 1)) else first
    }

    private fun isWished(match: MatchResult) = polarity(match).let { it == Polarity.WANTED || it == Polarity.UNSTATED }

    private fun readLayout(): DraftLayout? = when {
        FEWER_DAYS.findAll(text).any { isWished(it) } -> DraftLayout.FEWER_DAYS
        SPREAD_OUT.findAll(text).any { isWished(it) } -> DraftLayout.SPREAD_OUT
        else -> null
    }

    private fun readBreaks(): DraftBreaks? = when {
        BACK_TO_BACK.findAll(text).any { polarity(it) == Polarity.UNWANTED } -> DraftBreaks.AVOID_BACK_TO_BACK
        TIME_TO_WALK.findAll(text).any { isWished(it) || NOT_ENOUGH.containsMatchIn(before(it.range.first)) } -> DraftBreaks.TIME_TO_WALK
        HURRY.findAll(text).any { polarity(it) == Polarity.UNWANTED } -> DraftBreaks.TIME_TO_WALK
        else -> null
    }

    private fun wantsLunch(): Boolean = LUNCH.findAll(text).any { match ->
        val lead = before(match.range.first)
        KEEP_LUNCH.containsMatchIn(lead) || (isWished(match) && !LUNCH_NOT_NEEDED.containsMatchIn(after(match.range.last + 1)))
    }

    /** The draft holds one format, so a pair is narrowed to the one that ranks the unnamed format last. */
    private fun readFormat(): DraftFormat? {
        val wanted = mutableSetOf<DraftFormat>()
        val unwanted = mutableSetOf<DraftFormat>()
        for (item in items(FORMAT_LIST, FORMAT, commaCarries = false)) {
            val format = when {
                item.value == "hybrid" -> DraftFormat.HYBRID
                ONLINE.matches(item.value) -> DraftFormat.ONLINE
                else -> DraftFormat.IN_PERSON
            }
            // "Fewer days on campus" and "I work remotely" aren't about how classes are taught.
            if (NOT_A_FORMAT.containsMatchIn(before(item.start)) || JOB_AFTER.containsMatchIn(text.substring(item.end))) continue
            when (item.polarity) {
                Polarity.UNWANTED -> unwanted += format
                Polarity.INDIFFERENT -> Unit
                else -> wanted += format
            }
        }
        val rest = (if (wanted.isEmpty() && unwanted.isNotEmpty()) DraftFormat.entries.toSet() else wanted) - unwanted
        return when {
            rest.size == 1 -> rest.single()
            rest.size == 2 && DraftFormat.HYBRID in rest -> (rest - DraftFormat.HYBRID).single()
            else -> null
        }
    }

    private fun readSeats(): DraftSeats? {
        val waitlists = WAITLIST.findAll(text).map { polarity(it) }.toList()
        return when {
            waitlists.any { it != Polarity.UNWANTED } && Polarity.UNWANTED !in waitlists -> DraftSeats.WAITLIST_OK
            waitlists.isNotEmpty() || OPEN_SEATS.findAll(text).any { isWished(it) } -> DraftSeats.OPEN_SEATS_ONLY
            FULL_CLASSES.findAll(text).any { polarity(it) == Polarity.UNWANTED } -> DraftSeats.OPEN_SEATS_ONLY
            else -> null
        }
    }

    companion object {
        private const val DEFAULT_LABEL = "Blocked time"

        // Written forms

        private val NUMBERS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
        private val NUMBER_WORD = Regex("""\b(${NUMBERS.joinToString("|")})\b""")
        private val WHITESPACE = Regex("""\s+""")

        /** One spelling for dashes, apostrophes, numbers and clock times, in lower case. */
        internal fun normalize(description: String): String {
            var s = description.lowercase(Locale.US)
                .replace(Regex("[\u2018\u2019\u02BC]"), "'")
                .replace(Regex("[\u2010-\u2015\u2212]"), "-")
                .replace(Regex("""\s*[\n\r]+\s*"""), "; ")
                .replace(WHITESPACE, " ")
            s = s.replace(Regex("""\b(do|does|did|ca|wo|would|is|are|should)nt\b"""), "$1n't")
                .replace(NUMBER_WORD) { (NUMBERS.indexOf(it.value) + 1).toString() }
                .replace(Regex("""\ba couple(?: of)?(?= (?:class|hour))"""), "2")
                .replace(Regex("""(\d)\s*([ap])\.?\s?m\b\.?"""), "$1$2m")
                .replace(Regex("""\b((?:[01]\d|2[0-4])[0-5]\d)\s*(?:hours|hrs|h)\b"""), "$1")
                .replace(Regex("""\s*o'?clock\b"""), "")
            s = s.replace(Regex("""\b(\d{1,2})(:\d{2})?(am|pm)? (?:in the (morning|afternoon|evening)|at (night))\b""")) {
                val (hour, minute, meridiem, part) = it.destructured
                val suffix = when {
                    meridiem.isNotEmpty() -> meridiem
                    hour.length == 2 && hour.startsWith("0") || (hour.toInt() !in 1..12) -> ""
                    part == "morning" -> "am"
                    else -> "pm"
                }
                hour + minute + suffix
            }
            s = s.replace(Regex("""(?:\b(?:at|from) )?\b($CLOCK) (?:or later|onwards?|and later|at the earliest)\b"""), "after $1")
                .replace(Regex("""\b($CLOCK) (?:or earlier|at the latest)\b"""), "$1")
                .replace(Regex("""\b(?:anything|any ?time|any day|everything|all) but\b"""), "avoid")
                .replace(Regex("""\b(?:nothing|none) but\b"""), "only")
                .replace(Regex(""", ?(ideally|preferably|if possible|hopefully|please) ?, ?"""), " $1 ")
            return " $s "
        }

        // Clock times

        private const val CLOCK = """(?:(?:\d{1,2}[:.]\d{2}|\d{3,4}|\d{1,2})(?:\s*(?:am|pm))?|noon|midnight)(?![\d:])"""
        private const val NOT_A_COUNT = """(?!\s*-?\s*(?:class|course|hour|hr|credit|day|min|week|section|%))"""

        private class Clock(val hour: Int, val minute: String, val meridiem: String, val is24Hour: Boolean) {
            fun at(hour: Int) = String.format(Locale.US, "%02d:%s", hour, minute)
        }

        private fun parse(token: String): Clock? {
            val s = token.trim()
            if (s == "noon") return Clock(12, "00", "pm", false)
            if (s == "midnight") return Clock(24, "00", "", true)
            val meridiem = s.takeLast(2).takeIf { it == "am" || it == "pm" }.orEmpty()
            val digits = s.removeSuffix(meridiem).trim().replace(".", ":")
            val (hour, minute) = when {
                ":" in digits -> digits.substringBefore(":") to digits.substringAfter(":")
                digits.length > 2 -> digits.dropLast(2) to digits.takeLast(2)
                else -> digits to "00"
            }
            val value = hour.toIntOrNull() ?: return null
            val fourDigits = digits.length == 4 && ':' !in digits
            val is24Hour = meridiem.isEmpty() && (fourDigits || hour.startsWith("0") || value !in 1..12)
            return Clock(value, minute, meridiem, is24Hour)
        }

        private fun Clock.with(meridiem: String) = at(if (meridiem == "pm") hour % 12 + 12 else hour % 12)

        /** Writes a time as 24-hour HH:mm. A bare hour in [afternoon] is taken as PM: "done by 5" is 17:00. */
        private fun clock(token: String, afternoon: IntRange): String? {
            val clock = parse(token) ?: return null
            return when {
                clock.meridiem.isNotEmpty() -> if (clock.hour in 1..12) clock.with(clock.meridiem) else null
                !clock.is24Hour && clock.hour in afternoon -> clock.with("pm")
                else -> clock.at(clock.hour)
            }
        }

        /** Reads "6-8pm", "11 to 2", "9-5" and "13:00-15:30", sharing AM or PM where only one side has it. */
        private fun range(startToken: String, endToken: String): Pair<String, String>? {
            val start = parse(startToken) ?: return null
            val end = parse(endToken) ?: return null
            if ((start.meridiem.isNotEmpty() && start.hour !in 1..12) || (end.meridiem.isNotEmpty() && end.hour !in 1..12)) return null
            if (start.is24Hour || end.is24Hour) {
                val from = if (start.meridiem.isEmpty()) start.at(if (startToken.trim() == "midnight") 0 else start.hour) else start.with(start.meridiem)
                return from to (if (end.meridiem.isEmpty()) end.at(end.hour) else end.with(end.meridiem))
            }
            val ascending = start.hour % 12 * 60 + start.minute.toInt() < end.hour % 12 * 60 + end.minute.toInt()
            fun flip(meridiem: String) = if (meridiem == "am") "pm" else "am"
            val from = start.meridiem.ifEmpty {
                when {
                    end.meridiem.isNotEmpty() -> if (ascending) end.meridiem else flip(end.meridiem)
                    start.hour == 12 || (ascending && start.hour in 1..7) -> "pm"
                    else -> "am"
                }
            }
            val to = end.meridiem.ifEmpty { if (ascending) from else flip(from) }
            return start.with(from) to end.with(to)
        }

        // Weekdays

        private const val DAY = """\b(?:mon(?:days?)?|tue(?:s|sdays?)?|wed(?:s|nesdays?)?|thu(?:r|rs|rsdays?)?|fri(?:days?)?|sat(?:urdays?)?|sun(?:days?)?|weekdays?|(?<!long )weekends?|mwf|tth|tuth)\b"""
        private const val DAY_SEPARATOR = """(?:\s*,\s*(?:(?:and|or|nor|&)\s+)?|\s+(?:and|or|nor|&)\s+|\s*/\s*|\s*-\s*|\s+(?:to|through|thru)\s+)(?:(?:on|my|every|any|also)\s+){0,12}"""
        private const val DAYS = """(?>$DAY(?:$DAY_SEPARATOR$DAY){0,12})"""
        private val DAY_TOKEN = Regex(DAY)
        private val DAY_LIST = Regex(DAYS)
        private val DAY_RANGE = Regex("""\s*(?:-|to|through|thru)\s*""")
        private val WORK_WEEK = listOf(DraftWeekday.MONDAY, DraftWeekday.TUESDAY, DraftWeekday.WEDNESDAY, DraftWeekday.THURSDAY, DraftWeekday.FRIDAY)

        private fun weekdays(text: String): List<DraftWeekday> {
            if (EVERY_DAY.containsMatchIn(text)) return DraftWeekday.entries
            val result = linkedSetOf<DraftWeekday>()
            var previous: MatchResult? = null
            for (token in DAY_TOKEN.findAll(text)) {
                val days = when {
                    token.value.startsWith("weekday") -> WORK_WEEK
                    token.value.startsWith("weekend") -> listOf(DraftWeekday.SATURDAY, DraftWeekday.SUNDAY)
                    token.value == "mwf" -> listOf(DraftWeekday.MONDAY, DraftWeekday.WEDNESDAY, DraftWeekday.FRIDAY)
                    token.value == "tth" || token.value == "tuth" -> listOf(DraftWeekday.TUESDAY, DraftWeekday.THURSDAY)
                    else -> listOf(DraftWeekday.entries.first { it.name.lowercase(Locale.US).startsWith(token.value.take(3)) })
                }
                val from = previous
                if (from != null && result.isNotEmpty() && DAY_RANGE.matches(text.substring(from.range.last + 1, token.range.first))) {
                    var day = result.last()
                    while (day != days.first()) {
                        day = DraftWeekday.entries[(day.ordinal + 1) % DraftWeekday.entries.size]
                        result += day
                    }
                }
                result += days
                previous = token
            }
            return result.toList()
        }

        // Polarity cues

        private val BOUNDARY = Regex("""[,;.!?()\n]| (?:but|and|so|because|since|while|although|though|yet|plus|then|unless) """)
        private val CONJUNCTION = Regex("""\b(?:and|or|nor)\b|[&/]""")
        private val PLAIN_COMMA = Regex("""(?: [a-z]+)?\s*,\s*""")
        private val VERB_START = Regex("""^\s*(?:take|have|do|go|attend|get|sit)\b""")
        private const val FORMATS = """hybrid|online|remote(?:ly)?|virtual(?:ly)?|(?:on |over )?zoom|in[- ]person|on[- ]campus|face[- ]to[- ]face"""
        private const val INDIFFERENT = """(?:n't|\bnot|\bnever) (?:really )?(?:mind|care|need|hate|avoid|opposed)|n't (?:want|have|need) to avoid|\bno (?:need|problem|issue|preference|objection)|doesn't matter|\b(?:fine|ok|okay|cool|good) with|\bopen to|\bno more than|\bat most|\bnot only|\bno (?:$FORMATS|back[- ]to[- ]back|full|waitlist\w*)"""
        private const val UNWANTED = """\brather not|(?:n't|\bnot|\bcannot|\bnever)(?: [a-z']+){0,3}? (?:want|like|love|prefer|enjoy)\b|n't\b|\b(?:not|cannot|never|no|none|nothing|nor|without|avoid(?:ing)?|hate|dislike|despise|dread|skip|bad at|instead of|rather than|than|too many|too much)\b|^\s*(?:classes )?over\b"""
        private const val WANTED = """\b(?:prefer(?:ably)?|like|love|want|enjoy|only|just|best|rather|need|favou?rite)\b"""
        private val CUES = Regex("""($INDIFFERENT)|($UNWANTED)|($WANTED)""")
        private val EXCEPT = Regex("""\b(?:except|besides|other than|apart from|aside from)(?: (?:for|in|on|the|maybe)){0,8}\s*$""")
        private val EXCEPT_AFTER = Regex("""^ (?:except|besides|other than|apart from|aside from)\b""")
        private const val SUBJECT = """^(?: (?:class(?:es)?|courses?|sections?|seats?|break|only))? """
        private const val IS = """(?:(?:are|is|would be|sound|seem|'re) )?(?:(?:also|totally|perfectly|really|just|completely|so|all|usually) )?"""
        private val AFTER_INDIFFERENT = Regex("""$SUBJECT$IS(?:fine|ok|okay|alright|acceptable|doable|tolerable|not (?:a problem|an issue|bad|needed|necessary|required|important))\b|$SUBJECT(?:aren't|isn't) (?:a problem|an issue|bad|needed|necessary|required|important)\b""")
        private val AFTER_UNWANTED = Regex("""$SUBJECT(?:${IS}(?:bad|awful|terrible|the worst|rough|hard|tough|impossible|out|a no|no good|off|free|exhausting|stressful|too much)|(?:are|is) (?:a )?(?:no|not)|aren't|isn't|(?:do|does|wo|would|ca)n't|suck|stress|exhaust)\b""")
        private val AFTER_WANTED = Regex("""$SUBJECT(?:preferred|(?:(?:are|is|would be) (?:also )?)(?:the )?(?:best|great|good|ideal|perfect|better|preferable|preferred|my favou?rite|nice)|works? (?:best|better|great|well|for me))\b|^ only\b""")

        private const val JOBS = """work|job|shifts?|practice|rehearsal|club|commute|meeting|gym|church|training"""
        private val COMMITMENT = Regex("""\bi(?:'m| am)?(?: (?:also|usually|always|have to))? work(?:ing)?\b|n't work\b|\b(?:my|have|at|with) (?:\w+ )?(?:$JOBS)\b|^\s*(?:$JOBS)\b|\bbusy\b|\bunavailable\b""")

        // Weekly commitments

        private const val RANGE = """(?:(?:from|between|at) )?($CLOCK)\s*(?:-|to|until|till|til|through|and)\s*($CLOCK)$NOT_A_COUNT"""
        private val EVERY_DAY = Regex("""^\s*(?:every day|each day|daily)\s*$""")
        private val BLOCK = Regex("""($DAYS|every day|each day|daily)(?:,| at)? $RANGE|\b$RANGE (?:on |every )?($DAYS|every day|each day|daily)(?! (?:off|free)\b)""")
        private val AND_RANGE = Regex("""$CLOCK\s+and\s+$CLOCK""")
        private val CONNECTOR = Regex("""\s*,?\s*(?:(?:and|or|nor|&)\s+)?(?:(?:classes|class|anything|on|from)\s+){0,12}""")
        private val SCOPE_CONNECTOR = Regex("""\s*,?\s*(?:and|or|nor|&)\s+(?:(?:classes|class|anything|on|from|done|finish\w*|ends?|out)\s+){0,12}""")
        private val OPENING_DAYS = Regex("""^\s*(?:(?:on|every|each)\s+)?$DAYS\s*$""")
        private val TRAILING_LABEL = Regex("""^ (?:(?:i have|i've got|i got|for|is|there's|i'm at) |(?=i work\b|(?:$JOBS)\b))([a-z][a-z' -]*)""")
        private val CLASS_LABEL = Regex("""^(?:class|courses?|sections?|anything|nothing)$|\bclasses\b""")
        private val CLASS_WORD = Regex("""\b(?:class(?:es)?|courses?|sections?)\b""")
        private val FORMAT_CLASS = Regex("""\b(?:$FORMATS) (?:class(?:es)?|courses?|sections?)(?: on| every| each)?\s*$""")
        private val BUSY = Regex("""\b(?:busy|unavailable|not (?:free|available)|n't (?:free|available|make))\b""")
        private val AVAILABLE = Regex("""\b(?:free|available|open)\b""")
        private val LABEL_FILLER = setOf(
            "i", "i'm", "i've", "i'll", "i'd", "am", "have", "had", "got", "get", "go", "to", "my", "the", "a", "an", "there's", "there", "is", "are", "be",
            "meets", "meet", "runs", "on", "every", "each", "from", "at", "also", "with", "will", "usually", "always", "in", "it's", "weekly", "need", "must",
            "do", "no", "not", "nothing", "never", "can't", "cannot", "don't", "won't", "want", "wanting", "any", "avoid", "prefer", "like", "love", "only",
            "please", "busy", "unavailable", "available", "free", "open", "make", "for", "or", "and", "would", "ideally", "rather", "between", "just",
        )
        private val WINDOW = Regex("""(?:\b(?:between|from) )?\b($CLOCK)\s*(?:-|to|until|till|and)\s*($CLOCK)$NOT_A_COUNT""")
        private val WINDOW_SUBJECT = Regex("""\b(?:class(?:es)?|schedule|available|free|only|campus|nothing|anything|everything)\b""")

        // Limits

        private val LIMIT = Regex("""\b(before|prior to|earlier than|after|later than|past|until|till|til|by|at|from|around) (?:(?:about|around|like|at least|before|after) )?($CLOCK)$NOT_A_COUNT((?: on| every)? $DAYS(?! (?:off|free)\b))?""")
        private val STARTS = Regex("""\b(?:start|begin)\w*\b""")
        private val ENDS = Regex("""\b(?:done|finish\w*|end|ends|ending|ended)\b""")
        private val LEAVES = Regex("""\b(?:done|finish\w*|end|ends|ending|ended|out|over|home|leave|wrapped|free|off)\b""")
        private val DAY_FREE = Regex("""$DAY (?:off|free)\b""")

        // Daily limits

        private val COUNT = Regex("""(?<![\d.:])\b(\d{1,2})(?: (?:or fewer|or less|max(?:imum)?))? (?:(?!credit|hour|hr|day|of\b|or\b|and\b)[a-z-]+ |hour-long )?(class(?:es)?|hours?|hrs?)\b(?!-| (?:class|long))""")
        private val AT_MOST = Regex("""\b(?:no|not|never) (?:\w+ ){0,3}?(?:more than|over)\b|(?:n't|cannot) (?:\w+ ){0,4}?(?:more than|over)\b|\b(?:at most|max(?:imum)?|up to|limit\w*|cap(?:ped)?|only|just|under)\b""")
        private val FEWER_THAN = Regex("""\b(?<!no )(?<!not )(?:fewer than|less than|under)\b""")
        private val AT_LEAST = Regex("""\b(?:at least|min(?:imum)?|no (?:less|fewer) than|not (?:less|fewer) than)\b|n't (?:\w+ ){0,3}?(?:less|fewer) than|^(?!.*(?:\bno\b|\bnot\b|n't|\bnever\b|\bcannot\b)).*\b(?:more than|over)\b""")
        private val CAP_AFTER = Regex("""\b(?:max(?:imum)?|or fewer|or less|at most|tops)\b""")
        private val CAP_COMMITMENT = Regex("""\b(?:work|commute|study|sleep|practice|shifts?)\b""")
        private val CAP_CONNECTOR = Regex("""\s*(?:of class(?:es)?)?\s*,?\s*(?:(?:and|or|&)\s+)?(?:(?:at most|max(?:imum)?|no more than|up to)\s+)?""")
        private val PER_DAY = Regex("""(?:\b(?:a|per|each|every|any|1|same) (?:single |given )?day\b(?! off)|\bdaily\b|/ ?day\b)""")
        private val OTHER_PERIOD = Regex("""^ (?:total|overall|altogether|in a row|(?:a|per|this|each|every|in the) (?:week|semester|term|quarter))\b""")
        private val OF_CLASS = Regex("""^ (?:of|in) (?:\w+ )?class""")
        private val OTHER_HOURS = Regex("""^ (?:in a row|(?:of|for|to)? ?(?:a )?(?:break|lunch|gap|work|commut|homework|study|sleep|practice|free))""")

        // Parts of the day

        private val PERSONA = Regex("""\b(?:(?:early[- ])?morning|early|night|evening) (?:person|bird|owl)\b""")
        private const val BANDS = """(?<!good )\b(?:early[- ]mornings?|early(?= (?:(?:and|or) [a-z]+ )?(?:class|start|section))|(?:late |mid-?)?mornings?|midday|mid-day|noon|afternoons?|evenings?|nights?)\b"""
        private const val LIST_SEPARATOR = """(?: (?:class(?:es)?|courses?|sections?))?(?:\s*,\s*(?:(?:and|or|nor)\s+)?|\s+(?:and|or|nor|&)\s+|\s*/\s*)(?:(?:in|on|the|any|my|at|during)\s+){0,12}"""
        private val BAND = Regex(BANDS)
        private val BAND_LIST = Regex("""$BANDS(?:$LIST_SEPARATOR$BANDS){0,12}""")
        private val BAND_AFTER = Regex("""^ $BANDS""")
        private val DAY_BEFORE = Regex("""$DAY $""")
        private val DAY_AFTER = Regex("""^(?: class(?:es)?)?(?: on| every)? $DAY(?! (?:off|free)\b)""")

        // Days off

        private val OFF_AFTER = Regex("""^(?: (?:class(?:es)?|completely|totally|entirely|all|to be|kept|should be|must be|have to be|need to be|are|is|as|my|days?)){0,8}(?: (?:off|free|class-free|without class(?:es)?)\b)|^,? (?:so |and |because )?i(?:'d| would)?(?: (?:really|need|want|like|must|have|to)){0,8} (?:them|it|that day|those days|that|those) (?:off|free)\b""")
        private val OFF_NOT_NEEDED = Regex("""^ (?:(?:is|are) )?(?:n't|not|isn't|aren't) (?:needed|necessary|required|important|a must)\b""")
        private val PLAIN_NO = Regex("""\bno\s*$""")
        private val BUSY_BEFORE = Regex("""\b(?:busy|unavailable|not (?:free|available)|n't (?:free|available))(?: on| every)?\s*$""")
        private val FREE_PERSON = Regex("""(?:\bi'm|\bi am|\bonly|\bam) (?:\w+ )?free(?: on| every)?\s*$""")
        private val OFF_BEFORE = Regex("""\b(?:off|free)(?: on| every| each)?\s*$""")
        private val WORK_BEFORE = Regex("""\bi (?:also |always |usually |have to )?work(?: all day)?(?: on| every)?\s*$""")
        private val NO_CLASSES_BEFORE = Regex("""(?:n't|\b(?:no|not|never|cannot|nothing|without|avoid|skip|hate|dislike))(?: (?:class|classes|courses|sections|anything|on|any|have|having|want|to|do|be|like|go|come|make|take|attend|in|the|my|school|campus|scheduled)){0,8}\s*$""")
        private val DENIAL_WORDS = setOf("no", "not", "never", "cannot", "none")
        private val LONG_WEEKEND = Regex("""\blong weekends?\b""")

        // Single choices

        private val FEWER_DAYS = Regex("""\b(?:few|fewer|fewest) days\b(?! off)|\bcompact\b|\blong weekends?\b|\bcram|\bpack(?:ed)?\b|\bconsolidat|\bbunch(?:ed)?\b""")
        private val SPREAD_OUT = Regex("""\bspread\b|\bevenly\b""")
        private val BACK_TO_BACK = Regex("""\bback[- ]to[- ]back\b""")
        private val TIME_TO_WALK = Regex("""\btime (?:to (?:walk|get|travel)|between)\b|\bbetween buildings?\b|\b(?:breaks?|gaps?|space) between\b""")
        private val HURRY = Regex("""\brush(?:ing)?\b|\brun(?:ning)? between\b|\bfar apart\b""")
        private val NOT_ENOUGH = Regex("""\b(?:not|n't) (?:\w+ )?enough\s*$|\b(?:rush|run|sprint)\w*\s*$""")
        private val LUNCH = Regex("""\blunch(?:es|time)?\b|\bmeals?\b(?! plan)|\beat\b""")
        private val KEEP_LUNCH = Regex("""(?:\bclass(?:es)?|\bnothing|\banything) (?:\w+ )?(?:during|at|over|through|in|around)\b|(?:n't|\b(?:not|never|no|cannot)) (?:[a-z]+ ){0,3}?(?:skip|miss|without)\b""")
        private val LUNCH_NOT_NEEDED = Regex("""^(?: (?:break|hour))? (?:is not|isn't|not) (?:needed|necessary|required|important)\b""")
        private val ONLINE = Regex("""online|remote(?:ly)?|virtual(?:ly)?|(?:on |over )?zoom""")
        private val FORMAT = Regex("""\b(?:$FORMATS)\b""")
        private val FORMAT_LIST = Regex("""\b(?:$FORMATS)\b(?:$LIST_SEPARATOR\b(?:$FORMATS)\b){0,12}""")
        private val NOT_A_FORMAT = Regex("""\b(?:days?|live|living|works?|working|jobs?|time|hours?|lunch|eat|i'm|i am|dorm)\s*$""")
        private val JOB_AFTER = Regex("""^ (?:job|work|internship|co-op|shift)\b""")
        private val WAITLIST = Regex("""\bwait[- ]?list(?:s|ed|ing)?\b""")
        private val OPEN_SEATS = Regex("""\bopen (?:seats?|sections?|class(?:es)?)\b|\bseats? (?:open|available|left)\b|\bavailable seats?\b""")
        private val FULL_CLASSES = Regex("""\b(?:full|closed) (?:class|section)(?:es|s)?\b""")
    }
}
