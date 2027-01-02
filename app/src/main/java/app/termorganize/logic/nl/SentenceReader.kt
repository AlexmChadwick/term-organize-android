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

    // Blanking keeps every position, so sentence ends can still be found here after a phrase was read.
    private val original = text
    private var scopes: List<DayScope> = emptyList()

    fun read(): SchedulePreferencesDraft {
        val blocked = readBlockedTimes().toMutableList()
        scopes = readScopes()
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

    private class Item(val value: String, val start: Int, val end: Int, val polarity: Polarity, val group: IntRange)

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
                // In "no Friday mornings, evenings preferred" the second cue opens a separate wish.
                val subject = when {
                    first == Polarity.UNSTATED || last == Polarity.UNSTATED -> group.range
                    i < tail -> start..found[tail - 1].range.last
                    else -> found[tail].range.first until end
                }
                result += Item(match.value, match.range.first, match.range.last + 1, polarity, subject)
            }
        }
        return result
    }

    // Weekday scope

    /** The part of a sentence that an opening weekday phrase covers. */
    private class DayScope(val start: Int, val end: Int, val days: List<DraftWeekday>)

    /**
     * "On Fridays, no mornings and nothing after 3" is about Fridays up to the next sentence or contrast.
     * A weekday with its own request, as in "Fridays off, nothing after 4", opens nothing.
     */
    private fun readScopes(): List<DayScope> {
        val stops = SCOPE_END.findAll(original).toList()
        val result = mutableListOf<DayScope>()
        var next = 0
        var floor = 0
        for (match in DAY_LIST.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            while (next < stops.size && stops[next].range.first < start) floor = stops[next++].range.last + 1
            val opening = OPENING_LEAD.find(before(start, floor)) ?: continue
            val clause = after(end)
            val opens = OPENING_BREAK.containsMatchIn(text.substring(end)) ||
                (opening.groupValues[1].isNotEmpty() && !OWN_REQUEST.containsMatchIn(clause) && !COMMITMENT.containsMatchIn(clause) &&
                    (CLASS_SUBJECT.containsMatchIn(clause) || LIMIT.containsMatchIn(clause)))
            if (opens) result += DayScope(end, stops.getOrNull(next)?.range?.first ?: text.length, weekdays(match.value))
        }
        return result
    }

    private fun scopeDays(position: Int): List<DraftWeekday> =
        scopes.lastOrNull { it.start <= position }?.takeIf { position < it.end }?.days.orEmpty()

    /** The draft holds only weekly wishes, so a wish for some weekdays can't be written down. */
    private fun isPartOfWeek(days: List<DraftWeekday>) = days.isNotEmpty() && !days.containsAll(WORK_WEEK)

    private fun daysIn(lead: String): List<DraftWeekday> = when {
        WEEKLY.containsMatchIn(lead) -> DraftWeekday.entries
        DAY_FREE.containsMatchIn(lead) -> emptyList()
        else -> weekdays(lead)
    }

    // Weekly commitments

    private fun readBlockedTimes(): List<DraftBlockedTime> {
        val result = mutableListOf<DraftBlockedTime>()
        val reads = mutableListOf<IntRange>()
        var previousEnd = -1
        var previousLabel: String? = null
        var previousWork = false
        // Where the course words that opened a run of timed days begin.
        var courseStart = -1
        var cursor = 0
        while (true) {
            val match = BLOCK.find(text, cursor) ?: break
            val start = match.range.first
            val end = match.range.last + 1
            cursor = end
            if (AND_RANGE.containsMatchIn(match.value) && "between" !in match.value) continue
            val daysFirst = match.groupValues[1].isNotEmpty()
            val dayText = if (daysFirst) match.groupValues[1] else match.groupValues[6]
            val (startToken, endToken) = if (daysFirst) match.groupValues[2] to match.groupValues[3] else match.groupValues[4] to match.groupValues[5]
            val lead = before(start, maxOf(0, previousEnd))
            val label = label(lead)
            val polarity = polarityBefore(lead)
            val carried = if (SOFT_LEAD.matches(lead) || (polarity == Polarity.UNSTATED && isCourseList(lead))) {
                precedingCourseWish(start - lead.length)
            } else Polarity.UNSTATED
            // Check the full phrase too. Trimming the label drops "in" from "in person sections".
            val aboutClasses = label.isEmpty() || CLASS_LABEL.containsMatchIn(label) || FORMAT_CLASS.containsMatchIn(lead) ||
                carried != Polarity.UNSTATED || isClassWish(lead, polarity, end)
            val refused = polarity == Polarity.UNWANTED
            val busy = BUSY.containsMatchIn(lead)
            val stated = polarity != Polarity.UNSTATED || AVAILABLE.containsMatchIn(lead) || label.isNotEmpty()
            val link = if (previousEnd >= 0) BLOCK_CONNECTOR.matchEntire(text.substring(previousEnd, start)) else null
            val continues = link != null
            if (!continues) courseStart = if (isCourseList(lead)) start - lead.length else -1
            var readTo = end
            var ownName = false
            var requestFollows = false
            val name = when {
                aboutClasses && (refused || busy) -> DEFAULT_LABEL
                !aboutClasses && !refused && !AVAILABLE.containsMatchIn(lead) -> label
                // "I want classes Tuesdays 10-2" and "no choir Tuesdays" are not commitments.
                stated -> null
                link != null && link.groupValues[1].isEmpty() -> previousLabel
                // "And then Thursdays 6-8 I have band" names its own commitment. Without a name it keeps the last one.
                else -> trailingLabel(end, daysFirst)?.let { trail ->
                    readTo = trail.end
                    ownName = true
                    requestFollows = trail.requestFollows
                    trail.name
                } ?: previousLabel.takeIf { continues }
            }
            val work = WORKING.containsMatchIn(lead) || (name != null && WORKING.containsMatchIn(name)) || (continues && !ownName && previousWork)
            val times = range(startToken, endToken)
            if (name != null && times != null) {
                result += DraftBlockedTime(name.replaceFirstChar { it.titlecase(Locale.US) }, weekdays(dayText), times.first, times.second)
                if (!refused) readTo = afterWorkDenial(readTo, work && !requestFollows)
                reads += (start - lead.length) until readTo
                cursor = readTo
            } else {
                // Remove indifferent course words with their hours so neither a band nor a format becomes a preference.
                val indifferent = carried == Polarity.INDIFFERENT || (isCourseList(lead) && polarityAfter(after(end)) == Polarity.INDIFFERENT)
                reads += (if (indifferent) start - lead.length else start) until end
                if (continues && courseStart >= 0 && polarityAfter(after(end)) == Polarity.INDIFFERENT) reads += courseStart until end
            }
            previousEnd = cursor
            previousLabel = name
            previousWork = work
        }
        reads.forEach { blank(it.first, it.last + 1) }
        return result
    }

    /** A commitment's name and where its words end. After "a job I can't leave until 5", "no Fridays" asks for the day off. */
    private class Trail(val name: String, val end: Int, val requestFollows: Boolean = false)

    /**
     * The commitment name that follows a block and where its words end, as in "from 18:00 to 20:00 on Mondays
     * I have chess club". A day-first range ending in AM or PM keeps its name across one sentence period, as in
     * "Tuesdays 6 p.m. to 8 p.m. I have choir". That sentence can't refuse anything or hold a limit, timed day,
     * daily cap, weekday, part of the day, format or class of its own.
     */
    private fun trailingLabel(end: Int, daysFirst: Boolean): Trail? {
        if (daysFirst && text.startsWith(". ", end) && MERIDIEM_END.containsMatchIn(text.substring(0, end))) {
            val sentence = text.substring(end + 1)
            val clause = sentence.substring(0, BOUNDARY.find(sentence)?.range?.first ?: sentence.length)
            if (!isRefused(clause) && OWN_SUBJECTS.none { it.containsMatchIn(clause) }) {
                NEXT_SENTENCE_LABEL.find(clause)?.let { return named(it, end + 1) }
            }
        }
        // "Is when I have choir" names choir. "Is when I have to be done by 5" and "is when I have time" name nothing.
        val whole = after(end)
        val describesTime = whole.startsWith(IS_WHEN)
        val from = if (describesTime) IS_WHEN.length - 1 else 0
        val clause = whole.substring(from)
        if (BLOCK.containsMatchIn(clause) || COUNT.containsMatchIn(clause)) return null
        val limit = LIMIT.find(clause)
        val refusal = CUES.findAll(clause).firstOrNull { it.groupValues[3].isEmpty() }
            // "Can't" is matched at "n't", so go back to the start of the word.
            ?.let { clause.lastIndexOf(' ', it.range.first) + 1 }
        if (limit == null && refusal == null) {
            val trail = TRAILING_LABEL.find(clause) ?: return null
            return if (describesTime && NOT_A_NAME.containsMatchIn(trail.groupValues[1])) null else named(trail, end + from)
        }
        return labelBeforeDetail(clause, limit, refusal, end + from)
    }

    private fun named(trail: MatchResult, base: Int): Trail? =
        label(trail.groupValues[1]).ifEmpty { null }?.let { Trail(it, base + trail.range.last + 1) }

    /**
     * Reads the name in "I have choir at 6" or "I have a job I can't skip" from the words before the limit or
     * refusal, and returns it with the end of the commitment's words. "I have to be done by 5" names nothing.
     * A request of its own, as in "I have choir no Fridays", is left to be read.
     * "I can't leave until 5" belongs to the commitment, so its time never becomes a weekly limit.
     */
    private fun labelBeforeDetail(clause: String, limit: MatchResult?, refusal: Int?, base: Int): Trail? {
        val request = NEXT_REQUEST.find(clause, 1)?.range?.first ?: clause.length
        val detail = minOf(limit?.range?.first ?: clause.length, refusal ?: clause.length)
        // "Is when I don't mind class" describes the time. It is not a name.
        if (detail == refusal && clause.startsWith(" is ")) return null
        val trail = TRAILING_LABEL.find(clause.substring(0, minOf(detail, request)))?.groupValues?.get(1) ?: return null
        if (NOT_A_NAME.containsMatchIn(trail)) return null
        val name = label(trail.replace(TIMING_VERB, "")).ifEmpty { return null }
        fun asksAfter(position: Int) = REQUEST_SUBJECTS.any { it.containsMatchIn(clause.substring(position, maxOf(position, request))) }
        val refusedLimit = refusal?.let { LIMIT.find(clause, it) }?.takeIf { it.range.first < request }
        val refused = if (refusal != null && refusedLimit != null) clause.substring(refusal, refusedLimit.range.first) else ""
        val ownLimitEnd = refusedLimit?.takeIf { holdsCommitment(refused) }?.let { it.range.last + 1 }
        val requestFollows = request > detail && ownLimitEnd != null && asksAfter(ownLimitEnd)
        val length = when {
            request <= detail -> request
            ownLimitEnd != null -> if (requestFollows) ownLimitEnd else request
            // "I have choir not before 10" asks for a weekly start. "Not until 6" can be about choir.
            refusal != null && refusedLimit != null && PLAIN_REFUSAL.matches(refused) && !refusedLimit.value.startsWith("until") &&
                !refusedLimit.value.startsWith("til") -> refusal
            refusal != null && asksAfter(refusal) -> refusal
            limit != null && asksAfter(limit.range.last + 1) -> limit.range.last + 1
            else -> request
        }
        // Keep the space before the words that are left, as a denial such as "not Mondays" starts with one.
        return Trail(name, base + clause.substring(0, length).trimEnd().length, requestFollows)
    }

    /** True for the words before a time in "can't leave until 5" or "can't skip before 5", which ask nothing about classes. */
    private fun holdsCommitment(refused: String): Boolean =
        LEAVING.containsMatchIn(refused) ||
            (HELD.containsMatchIn(refused) && !REFUSED_REQUEST.containsMatchIn(refused) && REQUEST_SUBJECTS.none { it.containsMatchIn(refused) })

    private fun isRefused(clause: String): Boolean =
        polarityBefore(clause).let { it == Polarity.UNWANTED || it == Polarity.INDIFFERENT }

    /**
     * "I want morning courses Tuesdays 9-11" asks for classes in any word order; it is not a commitment.
     * The wish can come after the courses, or from earlier in a list such as "I prefer mornings and courses online".
     */
    private fun isClassWish(lead: String, polarity: Polarity, end: Int): Boolean {
        if (polarity == Polarity.WANTED || polarity == Polarity.INDIFFERENT || SOFT_WISH.containsMatchIn(lead)) {
            val wished = CUES.findAll(lead).lastOrNull()?.let { lead.substring(it.range.last + 1) } ?: lead
            return CLASS_WORD.containsMatchIn(lead) || isCourseList(wished) || (wished.isBlank() && FORMAT.containsMatchIn(lead))
        }
        if (polarity == Polarity.UNWANTED || !isCourseList(lead)) return false
        val last = lastConnectedBlockEnd(end)
        return SOFT_WISH_AFTER.containsMatchIn(text.substring(last)) ||
            polarityAfter(after(last)) in setOf(Polarity.WANTED, Polarity.INDIFFERENT)
    }

    /** In "Tuesdays 9-11 and Thursdays 9-11 are great" the cue after the last timed day covers every day before it. */
    private fun lastConnectedBlockEnd(end: Int): Int {
        var position = end
        while (true) {
            val link = BLOCK_CONNECTOR.matchAt(text, position) ?: return position
            val block = BLOCK.matchAt(text, link.range.last + 1) ?: return position
            position = block.range.last + 1
        }
    }

    /** Only formats, parts of the day and class words, so "yoga class" and "evening shift" are not course lists. */
    private fun isCourseList(context: String): Boolean =
        COURSE_LIST.matches(context) && (FORMAT.containsMatchIn(context) || BAND.containsMatchIn(context))

    private fun precedingCourseWish(from: Int): Polarity {
        val context = text.substring(0, from)
        val floor = WISH_END.findAll(context).lastOrNull()?.let { it.range.last + 1 } ?: 0
        // A cue after a later timed day, as in "and Thursdays 1-3 are great", belongs to the courses before it.
        var trailing = Polarity.UNSTATED
        for (clause in context.substring(floor).split(LIST_BREAK).asReversed()) {
            val subject = clause.replace(BLOCK, " ").replace(WHITESPACE, " ")
            if (subject.isBlank() || SOFT_LEAD.matches(subject)) continue
            if (BLOCK.containsMatchIn(clause)) {
                // A clause that held only a timed day, as in "and on Thursdays 1-3", carries no wish of its own.
                val rest = subject.trim().split(" ").dropWhile { it in DAY_ONLY_LEADS }
                if (rest.isEmpty()) continue
                val cue = polarityAfter(rest.joinToString(" ", prefix = " "))
                if (cue != Polarity.UNSTATED && !CLASS_SUBJECT.containsMatchIn(subject)) {
                    if (cue == Polarity.UNWANTED) break
                    trailing = cue
                    continue
                }
            }
            if (COMMITMENT.containsMatchIn(subject)) break
            val course = CLASS_SUBJECT.findAll(subject).lastOrNull() ?: break
            val lead = polarityBefore(subject)
            var polarity = if (lead == Polarity.UNSTATED) polarityAfter(subject.substring(course.range.last + 1)) else lead
            if (polarity == Polarity.UNSTATED) polarity = trailing
            if (polarity == Polarity.UNWANTED) break
            if (polarity != Polarity.UNSTATED || SOFT_WISH.containsMatchIn(subject)) {
                return if (polarity == Polarity.INDIFFERENT) polarity else Polarity.WANTED
            }
            if (!isCourseList(subject)) break
        }
        return Polarity.UNSTATED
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
            val days = daysIn(lead).ifEmpty { scopeDays(start) }
            when (polarityBefore(lead)) {
                Polarity.INDIFFERENT -> Unit
                Polarity.UNWANTED -> blocked += DraftBlockedTime(DEFAULT_LABEL, days.ifEmpty { DraftWeekday.entries }, times.first, times.second)
                else -> if (!isPartOfWeek(days)) {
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

    private class Limit(
        val start: Int,
        val end: Int,
        val clock: String,
        val isStart: Boolean?,
        val isCommitment: Boolean,
        var days: List<DraftWeekday>,
        /** The weekday comes after the time, as in "nothing after 4 on Fridays". */
        val dayLast: Boolean,
        /** This limit only adds a time to the one before it, as in "or after 4". */
        val connected: Boolean,
        val joined: Boolean,
        val joinedByComma: Boolean,
    )

    private fun readLimits() {
        val limits = mutableListOf<Limit>()
        var unwanted = false
        for (match in LIMIT.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            val floor = limits.lastOrNull()?.end ?: 0
            val between = text.substring(floor, start)
            val sameScope = limits.isNotEmpty() && !SCOPE_END.containsMatchIn(original.substring(floor, start))
            val connected = sameScope && CONNECTOR.matches(between)
            val lead = before(start, floor)
            val polarity = polarityBefore(lead)
            val commitment = COMMITMENT.containsMatchIn(lead)
            // "Nothing before 10 or after 4" shares negation. "And done by 4" shares only the days.
            if (!connected) unwanted = polarity == Polarity.UNWANTED || commitment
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
            val lastDays = if (WEEKLY_AFTER.containsMatchIn(text.substring(end))) DraftWeekday.entries else weekdays(match.groupValues[3])
            val days = (lastDays + daysIn(lead)).ifEmpty { scopeDays(start) }
            val join = if (sameScope) LIMIT_JOIN.find(between) else null
            limits += Limit(
                start = if (isPartOfWeek(days)) start - lead.length else start,
                end = end,
                clock = match.groupValues[2],
                isStart = isStart,
                isCommitment = commitment,
                days = days,
                dayLast = lastDays.isNotEmpty(),
                connected = connected,
                joined = join != null && !OTHER_SUBJECT.containsMatchIn(" " + join.groupValues[2]) && !commitment,
                joinedByComma = join != null && join.groupValues[1].isEmpty(),
            )
        }
        shareDays(limits)
        for (limit in limits) {
            // A limit for one day can't be told from a limit for the whole week in the draft, so it is left out.
            if (isPartOfWeek(limit.days)) continue
            if (limit.isStart == true && earliest == null) earliest = clock(limit.clock, 1..5)
            if (limit.isStart == false && latest == null) latest = clock(limit.clock, 1..11)
        }
        limits.forEach { blank(it.start, it.end) }
    }

    /**
     * Gives a limit without weekdays those of the limit it is joined to: "nothing before 10, nothing after 4
     * on Fridays" is about Fridays twice. A start never takes its days from another start, nor a finish from
     * another finish, and a limit that names its own days keeps them.
     */
    private fun shareDays(limits: List<Limit>) {
        for (i in 1..limits.lastIndex) if (limits[i].days.isEmpty() && limits[i].connected) limits[i].days = limits[i - 1].days
        var last: Limit? = null
        for (i in limits.lastIndex - 1 downTo 0) {
            val next = limits[i + 1]
            if (next.dayLast) last = next
            val source = last
            if (source == null || !next.joined || next.isStart == null || next.isStart == limits[i].isStart) last = null
            else if (limits[i].days.isEmpty()) limits[i].days = source.days
            else last = null
        }
        for (i in 1..limits.lastIndex) {
            val previous = limits[i - 1]
            if (limits[i].days.isNotEmpty() || !limits[i].joined || previous.isStart == null || previous.isStart == limits[i].isStart) continue
            // "Nothing before 10 on Fridays, nothing after 4" starts a new weekly request at the comma.
            if (!previous.isCommitment && !(previous.dayLast && limits[i].joinedByComma)) limits[i].days = previous.days
        }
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
            // A weekday can also be inside the list, as in "no mornings on Fridays or evenings".
            val group = item.group
            if (DAY_TOKEN.containsMatchIn(text.substring(group))) continue
            if (DAY_BEFORE.containsMatchIn(text.substring(0, group.first)) || DAY_AFTER.containsMatchIn(text.substring(group.last + 1))) continue
            if (isPartOfWeek(scopeDays(group.first))) continue
            if (before(group.first).let { EXCEPT.containsMatchIn(it) && DAY_TOKEN.containsMatchIn(it) }) continue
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
                // A band that only continues a weekday-qualified clause is about those weekdays, and the
                // draft holds only weekly wishes, so it adds nothing. The end of a refused list is no wish either.
                Polarity.UNSTATED -> if (!continuesWeekdayClause(group.first) && !endsRefusedList(group)) preferred += time
                else -> preferred += time
            }
        }
    }

    /** True when the clause before [position] qualifies a band with weekdays and this band only continues it. */
    private fun continuesWeekdayClause(position: Int): Boolean = WEEKDAY_BAND_LINK.containsMatchIn(clauseBefore(position))

    /**
     * True when "or" or "nor" joins a band to a refusal, as in "no mornings on Fridays, small classes, or evenings".
     * "And", or a list of bands, continues only a refusal of other times: "no Fridays, online classes and evenings"
     * asks for evenings. Words such as "ideally" and "so" open a new wish that lasts until the next refusal, so
     * "no mornings, ideally online classes and evenings" asks for evenings too.
     */
    private fun endsRefusedList(group: IntRange): Boolean {
        val clause = clauseBefore(group.first)
        if (SOFT_WISH.containsMatchIn(before(group.first))) return false
        if (BOUNDARY.findAll(clause).lastOrNull()?.value == " so ") return false
        val refusalEnd = (CUES.findAll(clause).filter { it.groupValues[2].isNotEmpty() } + REFUSED_SETTING.findAll(clause))
            .maxOfOrNull { it.range.last + 1 } ?: 0
        if (WISH_OPENER.containsMatchIn(clause.substring(refusalEnd))) return false
        val refusals = clause.replace(REFUSED_SETTING, "")
        if (polarityBefore(refusals) != Polarity.UNWANTED) return false
        if (ALTERNATIVE_LINK.containsMatchIn(clause)) return true
        if (!LIST_LINK.containsMatchIn(clause) && !CONJUNCTION.containsMatchIn(text.substring(group))) return false
        return !SOFT_WISH_AFTER.containsMatchIn(text.substring(group.last + 1)) && refusesBand(refusals)
    }

    private fun refusesBand(clause: String): Boolean {
        val cues = CUES.findAll(clause).toList()
        return cues.withIndex().any { (i, cue) ->
            cue.groupValues[2].isNotEmpty() &&
                BAND.containsMatchIn(clause.substring(cue.range.last + 1, cues.getOrNull(i + 1)?.range?.first ?: clause.length))
        }
    }

    private fun clauseBefore(position: Int): String {
        val prefix = text.substring(0, position)
        val floor = SCOPE_END.findAll(prefix).lastOrNull()?.range?.last?.plus(1) ?: 0
        return prefix.substring(floor)
    }

    // Days off

    private fun readDaysOff(): Pair<List<DraftWeekday>, Boolean> {
        val result = linkedSetOf<DraftWeekday>()
        var hasAllDayWork = false
        var cursor = 0
        while (true) {
            val match = DAY_LIST.find(text, cursor) ?: break
            val start = match.range.first
            val end = match.range.last + 1
            val lead = before(start)
            cursor = if (COMMITMENT.containsMatchIn(lead)) afterWorkDenial(end, WORKING.containsMatchIn(lead)) else end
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

    /**
     * Reads every "but not Mondays" that follows a work list or shift. "No Mondays" and "can't Mondays" deny
     * a job too, but after another commitment they ask for the day off.
     */
    private fun afterWorkDenial(end: Int, isWork: Boolean): Int {
        val denial = if (isWork) WORK_DENIAL else COMMITMENT_DENIAL
        var position = end
        while (true) {
            val match = denial.matchAt(text, position) ?: return position
            val days = match.groups[1] ?: return position
            val shift = BLOCK.matchAt(text, days.range.first)
            position = match.range.last + 1
            // "Not Mondays, Saturdays 2-4" resumes at the comma. "Or" and "nor" continue the denial.
            val comma = days.value.lastIndexOf(',')
            val resumes = comma >= 0 && !ALTERNATIVE.containsMatchIn(days.value.substring(comma + 1))
            if (resumes && (shift != null || OFF_AFTER.containsMatchIn(text.substring(position)))) {
                return days.range.first + comma
            }
            if (shift != null) position = shift.range.last + 1
        }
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
            var s = description
                .replace(Regex("[\u2018\u2019\u02BC]"), "'")
                .replace(Regex("[\u2010-\u2015\u2212]"), "-")
                .replace(Regex("""\s*[\n\r]+\s*"""), "; ")
                .replace(WHITESPACE, " ")
                // A dotted range continues into "Daily", "Every day" or "Each Monday" when the sentence ends there.
                // "Every Friday should be free", "Daily max of 3 classes" and "Every Friday, done by 3" stand alone
                // when the range before them is already a full request. "Every Friday, please" ends the sentence,
                // also before a semicolon or a new line.
                .replace(DOTTED_REPEAT) {
                    val (classes, range, letter, pause) = it.destructured
                    if (classes.isNotEmpty() && pause.isNotEmpty()) it.value else classes + range + letter + "m"
                }
                // A capital can start another sentence ("10 a.m. Done by 5", "10 a.m. I work Mondays") or continue
                // a shift ("5 p.m. Mondays"). A period before "I" stays a sentence end; readBlockedTimes looks
                // past it for a trailing commitment name.
                .replace(Regex("""([aApP])\. ?[mM]\.(?= ?([A-Za-z]*))""")) {
                    val (letter, next) = it.destructured
                    val endsSentence = next.firstOrNull()?.isUpperCase() == true && !DAY_TOKEN.matches(next.lowercase(Locale.US))
                    letter + if (endsSentence) "m." else "m"
                }
                .lowercase(Locale.US)
            s = s.replace(Regex("""\b(do|does|did|ca|wo|would|is|are|should)nt\b"""), "$1n't")
                .replace(NUMBER_WORD) { (NUMBERS.indexOf(it.value) + 1).toString() }
                .replace(Regex("""\ba couple(?: of)?(?= (?:class|hour))"""), "2")
                .replace(Regex("""(\d)\s*([ap])\.?\s?m\b"""), "$1$2m")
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

        /** A clock still written with dots, as normalize sees it before the meridiem periods are settled. */
        private const val DOTTED_CLOCK = """(?:\d{1,2}(?::\d{2})?(?:\s*[aApP]\.? ?[mM]\.?)?|[nN]oon|[mM]idnight)"""
        private const val DOTTED_RANGE = """$DOTTED_CLOCK\s*(?:-|to|until|till|til|through|and)\s*$DOTTED_CLOCK\s*"""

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
        private const val REPEATS = """(?:(?:[eE]very|[eE]ach) +(?:[dD]ay|(?i:$DAYS))|[dD]aily)"""
        private const val SOFTENERS = """preferred|preferably|ideally|please|hopefully|if possible"""
        private const val COURTESY = """(?i:$SOFTENERS|thanks|thank you)"""
        /** The comma or space before each courtesy can match in only one way, so a long run of them stays fast. */
        private const val COURTESIES = """(?:(?:\s*,\s*|\s+)$COURTESY\b)"""
        private const val REPEAT_END = """(?:$COURTESIES+\s*,?\s*;|$COURTESIES*\s*,?\s*(?:[.!?()]|$)|\s*([,;])|\s+(?:and|or|nor|but|except|plus|then|so|because|since|while|though|although|yet|unless)\b)"""
        internal val DOTTED_REPEAT = Regex(
            """((?i:\b(?:class(?:es)?|nothing|anything) (?:(?:from|between) )?)?)($DOTTED_RANGE)([aApP])\. ?[mM]\.""" +
                """(?= ?$REPEATS$REPEAT_END)""",
        )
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
        private const val REFUSED_SETTINGS = """\bno (?:$FORMATS|back[- ]to[- ]back|full|waitlist\w*)"""
        private const val INDIFFERENT = """(?:n't|\bnot|\bnever) (?:really )?(?:mind|care|need|hate|avoid|opposed)|n't (?:want|have|need) to avoid|\bno (?:need|problem|issue|preference|objection)|doesn't matter|\b(?:fine|ok|okay|cool|good) with|\bopen to|\bno more than|\bat most|\bnot only|$REFUSED_SETTINGS"""
        private val REFUSED_SETTING = Regex(REFUSED_SETTINGS)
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
        private val BLOCK = Regex("""($DAYS|every day|each day|daily)(?:,| at)? $RANGE|\b$RANGE (?:on |every |each )?($DAYS|every day|each day|daily)(?! (?:off|free)\b)""")
        private val AND_RANGE = Regex("""$CLOCK\s+and\s+$CLOCK""")
        private val CONNECTOR = Regex("""\s*,?\s*(?:(?:and|or|nor|&)\s+)?(?:(?:classes|class|anything|on|from)\s+){0,12}""")
        /** Joins two timed days. Group 1 holds "then" or "also". */
        private val BLOCK_CONNECTOR = Regex("""\s*,?\s*(?:(?:and|or|nor|&)\s+)?((?:(?:then|also)\s+){0,2})(?:(?:classes|class|anything|on|from)\s+){0,12}""")
        private val TRAILING_LABEL = Regex("""^ (?:(?:i have|i've got|i got|for|is|there's|i'm at) |(?=i work\b|(?:$JOBS)\b))([a-z][a-z' -]*)""")
        private val NEXT_SENTENCE_LABEL = Regex("""^ (?:(?:i have|i've got|i got|i'm at) |(?=i work\b))([a-z][a-z' -]*)""")
        /** A second request in the same clause, as in "I have choir I have to be done by 5". */
        private val NEXT_REQUEST = Regex(
            """ (?:i (?:have to|need to|want to|must|should)|(?:be )?done|(?<!n't |cannot |not |never )(?:i )?(?:(?:finish|end|leave|leaving) by|(?:start|begin) after))\b""",
        )
        private const val IS_WHEN = " is when "
        /** Nothing but the refusal itself stands before the time, as in "not before 10" and "no later than 5". */
        private val PLAIN_REFUSAL = Regex("""(?:no|not|never) """)
        private val LEAVING = Regex("""^\S+ (?:[a-z']+ ){0,4}?(?:leave|leaving|(?:get|go|be) (?:off|out|away|home|free))\b""")
        private val HELD = Regex("""^\S+ \S""")
        /** Words that make a refusal with a time a request about classes, as in "can't start before 10". */
        private val REFUSED_REQUEST = Regex("""\b(?:start|begin|finish|end|done|want|like|do|take|have|attend)\b""")
        /** The start of a name in "I have to leave by 4", "I have classes until 5" and "I have off until 5". */
        private val NOT_A_NAME = Regex(
            """^to (?:.* )?(?:(?:start|begin|finish|end|leav|arriv|wrap|stay)\w*|done|out|over|home|campus)\b|\bclasses\b|^(?:to (?:be |go |get )?)?(?:(?:in|at|to|a|my|the) ){0,3}class\s*$|""" +
                """^when\b|^(?:(?:the|a|my|some|more|only|best|most) ){0,3}(?:time|window|energy)\b|\b(?:off|free)\b|^(?:anything|nothing|everything)\b""",
        )
        private val TIMING_VERB = Regex("""(?:^|\s+)(?:that )?(?:start|begin|finish|end)(?:s|es|ing|ning)?\s*$""")
        private val MERIDIEM_END = Regex("""[ap]m$""")
        private val CLASS_LABEL = Regex("""^(?:class|courses?|sections?|anything|nothing)$|\bclasses\b""")
        private val CLASS_WORD = Regex("""\b(?:class(?:es)?|courses?|sections?)\b""")
        private val FORMAT_CLASS = Regex("""\b(?:$FORMATS) (?:class(?:es)?|courses?|sections?)(?: on| every| each)?\s*$""")
        private val SOFT_LEAD = Regex("""\s*(?:$SOFTENERS)(?: on| every| each)?\s*""")
        private val SOFT_WISH = Regex("""\b(?:$SOFTENERS)\b""")
        private val SOFT_WISH_AFTER = Regex("""^(?: (?:$SOFTENERS)\b|, ?(?:$SOFTENERS)\s*(?:[,;.!?]|$))""")
        /** Opens a new wish after a refusal. In "no mornings please, small classes" the softener ends the refusal instead. */
        private val WISH_OPENER = Regex(
            """(?:(?:,| and) (?:$SOFTENERS)|\b(?:ideally|preferably|hopefully)) (?!(?:and|or|nor)\b|(?:on |every )?$DAY)| so (?!(?:early|late|much|many|long|that)\b)""",
        )
        private val DAY_ONLY_LEADS = setOf("on", "every", "each", "also", "then")
        private val COURSE_LIST = Regex("""\s*(?>(?:$FORMATS|$BANDS|class(?:es)?|courses?|sections?|$SOFTENERS|and|or|nor|also|either|both|some|any|all|only|just|in|on|at|during|the|an?)\b[\s/&]*){1,16}""")
        private val WISH_END = Regex("""$SCOPE_ENDS| (?:because|since|so|unless)\b""")
        private val LIST_BREAK = Regex(""",| (?:and|or|nor|plus|then|&) """)
        private val BUSY = Regex("""\b(?:busy|unavailable|not (?:free|available)|n't (?:free|available|make))\b""")
        private val AVAILABLE = Regex("""\b(?:free|available|open)\b""")
        private val LABEL_FILLER = setOf(
            "i", "i'm", "i've", "i'll", "i'd", "am", "have", "had", "got", "get", "go", "to", "my", "the", "a", "an", "there's", "there", "is", "are", "be",
            "meets", "meet", "runs", "on", "every", "each", "from", "at", "also", "with", "will", "usually", "always", "in", "it's", "weekly", "need", "must",
            "do", "no", "not", "nothing", "never", "can't", "cannot", "don't", "won't", "want", "wanting", "any", "avoid", "prefer", "like", "love", "only",
            "please", "busy", "unavailable", "available", "free", "open", "make", "for", "or", "and", "then", "&", "would", "ideally", "rather", "between", "just",
        )
        private val WINDOW = Regex("""(?:\b(?:between|from) )?\b($CLOCK)\s*(?:-|to|until|till|and)\s*($CLOCK)$NOT_A_COUNT""")
        private val WINDOW_SUBJECT = Regex("""\b(?:class(?:es)?|schedule|available|free|only|campus|nothing|anything|everything)\b""")

        // Weekday scope

        private const val SCOPE_ENDS = """[;!?]|\.(?!\d)| (?:but|though|although|yet|however|while|whereas|otherwise)\b"""
        private val SCOPE_END = Regex(SCOPE_ENDS)
        private val OPENING_LEAD = Regex("""^\s*(?:(?:and|also|so|then|$SOFTENERS) ){0,4}(?:(on|for|every|each) )?(?:(?:my|the|all) )?\s*$""")
        private val OPENING_BREAK = Regex("""^\s*(?:[,:]|- )""")
        private val OWN_REQUEST = Regex("""\b(?:off|free)\b""")
        private val CLASS_SUBJECT = Regex("""\b(?:class(?:es)?|courses?|sections?|nothing|anything|$FORMATS)\b|$BANDS""")
        private const val WHOLE_WEEK = """(?:(?:every|each|any) day|(?:all|most|other) days|daily|all week|(?:the )?rest of the week)\b"""
        private val WEEKLY = Regex("""\b$WHOLE_WEEK""")
        private val WEEKLY_AFTER = Regex("""^ (?:on )?$WHOLE_WEEK""")

        // Limits

        private val LIMIT = Regex("""\b(before|prior to|earlier than|after|later than|past|until|till|til|by|at|from|around) (?:(?:about|around|like|at least|before|after) )?($CLOCK)$NOT_A_COUNT((?: on| every)? $DAYS(?! (?:off|free)\b))?""")
        private val STARTS = Regex("""\b(?:start|begin)\w*\b""")
        private val ENDS = Regex("""\b(?:done|finish\w*|end|ends|ending|ended)\b""")
        private val LEAVES = Regex("""\b(?:done|finish\w*|end|ends|ending|ended|out|over|home|leave|leaving|wrapped|free|off)\b""")
        private val LIMIT_JOIN = Regex("""^(?: (?:$SOFTENERS))?\s*,?\s*((?:(?:and|or|nor|&|plus|then) ){0,2})(.*)$""")
        private val OTHER_SUBJECT = Regex("""[,;.!?()]| (?:but|and|so|because|since|while|although|though|yet|plus|then|unless) |\b(?:lunch|off|free on|$FORMATS)\b|$BANDS""")
        private val DAY_FREE = Regex("""$DAY (?:off|free)\b""")

        // Daily limits

        private val COUNT = Regex("""(?<![\d.:])\b(\d{1,2})(?: (?:or fewer|or less|max(?:imum)?))? (?:(?!credit|hour|hr|day|(?:of|or|and|no|not|never|without|avoid|avoiding|skip|hate)\b)[a-z-]+ |hour-long )?(class(?:es)?|hours?|hrs?)\b(?!-| (?:class|long))""")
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
        private const val BANDS = """(?<!good )\b(?:early[- ]mornings?|early(?= (?:(?:and|or) [a-z]+ )?(?:class|start|section))|(?:late |mid-?)?mornings?|midday|mid-day|noon|(?:late )?(?:afternoons?|evenings?|nights?))\b"""
        private const val LIST_SEPARATOR = """(?: (?:class(?:es)?|courses?|sections?))?(?:\s*,\s*(?:(?:and|or|nor)\s+)?|\s+(?:and|or|nor|&)\s+|\s*/\s*)(?:(?:in|on|the|any|my|at|during)\s+){0,12}"""
        private const val BAND_DAY = """(?: (?:class(?:es)?|courses?|sections?))?(?: on| every)? $DAY(?! (?:off|free)\b)"""
        private const val BAND_DAYS = """(?: (?:class(?:es)?|courses?|sections?))?(?: on| every)? $DAYS(?! (?:off|free)\b)"""
        private val BAND = Regex(BANDS)
        private val BAND_LIST = Regex("""$BANDS(?:(?:$LIST_SEPARATOR|$BAND_DAYS (?:or|nor) (?:(?:in|on|the|any|my|at|during)\s+){0,12})$BANDS){0,12}""")
        private val BAND_AFTER = Regex("""^ $BANDS""")
        private val DAY_BEFORE = Regex("""$DAY $""")
        private val DAY_AFTER = Regex("""^$BAND_DAY""")
        private val ALTERNATIVE_LINK = Regex("""\b(?:or|nor)\s+(?:(?:in|on|the|any|my|at|during)\s+){0,12}$""")
        private val LIST_LINK = Regex("""\b(?:and|or|nor)\s+(?:(?:in|on|the|any|my|at|during)\s+){0,12}$""")
        /** A band tied to weekdays, as in "mornings on Fridays, or in the " or "Friday mornings, ". */
        private val WEEKDAY_BAND_LINK = Regex(
            """(?:$BANDS$BAND_DAYS|$DAY $BANDS(?: (?:class(?:es)?|courses?|sections?))?)""" +
                """(?:\s*,\s*(?:(?:and|or|nor|&)\s+)?|\s+(?:and|or|nor|&)\s+)(?:(?:in|on|the|any|my|at|during)\s+){0,12}$""",
        )

        // Days off

        private val OFF_AFTER = Regex("""^(?: (?:class(?:es)?|completely|totally|entirely|all|to be|kept|should be|must be|have to be|need to be|are|is|as|my|days?)){0,8}(?: (?:off|free|class-free|without class(?:es)?)\b)|^,? (?:so |and |because )?i(?:'d| would)?(?: (?:really|need|want|like|must|have|to)){0,8} (?:them|it|that day|those days|that|those) (?:off|free)\b""")
        private val OFF_NOT_NEEDED = Regex("""^ (?:(?:is|are) )?(?:n't|not|isn't|aren't) (?:needed|necessary|required|important|a must)\b""")
        private val PLAIN_NO = Regex("""\bno\s*$""")
        private val BUSY_BEFORE = Regex("""\b(?:busy|unavailable|not (?:free|available)|n't (?:free|available))(?: on| every)?\s*$""")
        private val FREE_PERSON = Regex("""(?:\bi'm|\bi am|\bonly|\bam) (?:\w+ )?free(?: on| every)?\s*$""")
        private val OFF_BEFORE = Regex("""\b(?:off|free)(?: on| every| each)?\s*$""")
        private val WORK_BEFORE = Regex("""\bi (?:also |always |usually |have to )?work(?: all day)?(?: on| every)?\s*$""")
        private val NO_CLASSES_BEFORE = Regex("""(?:n't|\b(?:no|not|never|cannot|nothing|without|avoid|skip|hate|dislike))(?: (?:class|classes|courses|sections|anything|on|any|have|having|want|to|do|be|like|go|come|make|take|attend|in|the|my|school|campus|scheduled)){0,8}\s*$""")
        private val WORKING = Regex("""\b(?:work(?:ing)?|job|shifts?)\b""", RegexOption.IGNORE_CASE)
        private const val DENIAL_LEAD = """(?:(?:but|and|or|just|though|although|yet|also) ){0,4}(?:i |i'm )?"""
        private const val DENIAL = """(?:do |will )?not|never|don't|won't"""
        private val ALTERNATIVE = Regex("""\b(?:or|nor)\b""")
        // "No Monday classes" and "no Monday mornings" are about classes, so they deny nothing.
        private const val DENIED_DAYS = """ (?:on |any |my )?($DAYS)(?! (?:(?:$FORMATS|$BANDS) ){0,2}(?:class(?:es)?|courses?|sections?)\b| $BANDS)"""
        private val COMMITMENT_DENIAL = Regex("""\)?(?:\s*[,;(-]\s*|\s+)$DENIAL_LEAD(?:$DENIAL)$DENIED_DAYS""")
        // A new line is read as ";", and "no Mondays" on its own line is a wish.
        private val WORK_DENIAL = Regex("""\)?(?:(?:\s*[,(-]\s*|\s+)$DENIAL_LEAD(?:$DENIAL|no|none|cannot|can't)|;\s*$DENIAL_LEAD(?:$DENIAL))$DENIED_DAYS""")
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

        /** A sentence naming any of these says something of its own, so it names no earlier time block. */
        private val OWN_SUBJECTS = listOf(LIMIT, BLOCK, COUNT, DAY_TOKEN, BAND, FORMAT, CLASS_WORD, OWN_REQUEST)

        /** Words after a commitment's name that ask for something else, as in "I have choir no Fridays". */
        private val REQUEST_SUBJECTS = listOf(DAY_TOKEN, CLASS_SUBJECT, OWN_REQUEST, WAITLIST, LUNCH, BACK_TO_BACK, TIME_TO_WALK)
    }
}
