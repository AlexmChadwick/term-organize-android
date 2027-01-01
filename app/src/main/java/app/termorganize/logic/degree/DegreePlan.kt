// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseEquivalences
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.CreditFormatter
import app.termorganize.core.model.Requisite
import app.termorganize.core.model.Term
import app.termorganize.core.model.VariableCredits
import app.termorganize.logic.search.CatalogIndex
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

class DegreePlanImportException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { UNREADABLE, NOT_A_DEGREE_PLAN }
}

data class DegreePlanParseResult(val plan: DegreePlan, val skippedLines: List<String>)

object DegreePlanFormat {
    val separator: String = "-".repeat(115)
    const val TITLE_LENGTH = 30

    fun parse(text: String, fileName: String? = null): DegreePlanParseResult {
        var plan = DegreePlan(name = "", importedFrom = fileName)
        val skipped = mutableListOf<String>()
        var sawStructure = false
        var section = Section.HEADER
        for (raw in text.split('\n')) {
            val line = normalize(raw)
            if (line.isEmpty() || line == "-" || line == "•") continue
            val printed = headerValue(line, "Printed:")
            if (printed != null) {
                plan = plan.copy(printedAt = parsePrintedDate(printed))
                continue
            }
            val studentId = headerValue(line, "StudentID:") ?: headerValue(line, "Student ID:")
            if (studentId != null) {
                plan = plan.copy(studentID = studentId.ifBlank { null })
                continue
            }
            val student = headerValue(line, "Student:")
            if (student != null) {
                plan = plan.copy(studentName = student.ifBlank { null })
                continue
            }
            val planName = headerValue(line, "Degree Audit Plan Name:") ?: headerValue(line, "Plan Name:")
            if (planName != null) {
                plan = plan.copy(name = planName)
                sawStructure = true
                continue
            }
            val program = headerValue(line, "Program:")
            if (program != null) {
                plan = plan.copy(program = program.ifBlank { null })
                continue
            }
            if (line.lowercase(Locale.US).startsWith("completed courses")) {
                section = Section.COMPLETED
                sawStructure = true
                continue
            }
            if (isSeparator(line)) {
                section = Section.BETWEEN
                continue
            }
            val term = parseTermHeader(line)
            if (term != null) {
                plan = plan.copy(terms = plan.terms + term)
                section = Section.TERM
                sawStructure = true
                continue
            }
            val course = parseCourseLine(line)
            if (course != null) {
                plan = when (section) {
                    Section.TERM, Section.BETWEEN -> {
                        if (section == Section.BETWEEN && plan.terms.isEmpty()) plan.copy(completed = plan.completed + course)
                        else {
                            val terms = plan.terms.toMutableList()
                            val last = terms.removeAt(terms.lastIndex)
                            terms += last.copy(courses = last.courses + course)
                            plan.copy(terms = terms)
                        }
                    }
                    Section.HEADER, Section.COMPLETED -> plan.copy(completed = plan.completed + course)
                }
                continue
            }
            skipped += line
        }
        if (!sawStructure || (plan.completed.isEmpty() && plan.terms.isEmpty() && plan.name.isEmpty())) {
            throw DegreePlanImportException(
                DegreePlanImportException.Kind.NOT_A_DEGREE_PLAN,
                "This doesn't look like a degree audit plan. In the degree audit planner, open your plan and choose View Plan, then import the PDF it creates.",
            )
        }
        if (plan.name.isEmpty()) plan = plan.copy(name = "Imported Plan")
        return DegreePlanParseResult(plan.sorted(), skipped)
    }

    private enum class Section { HEADER, COMPLETED, TERM, BETWEEN }

    fun parseTermHeader(line: String): DegreePlanTerm? {
        val match = Regex("""^(.+?)\s+(\d{4})\s*\(\s*\d+(?:\.\d+)?\s*Hours?\s*\)$""", RegexOption.IGNORE_CASE).matchEntire(line) ?: return null
        val season = PlanSeason.fromExportName(match.groupValues[1]) ?: return null
        val year = match.groupValues[2].toIntOrNull() ?: return null
        return DegreePlanTerm(season = season, year = year)
    }

    fun parseCourseLine(line: String): DegreePlanCourse? {
        val match = Regex("""^(.+?)\s*\(\s*(\d+(?:\.\d+)?)\s*Hours?\s*\)\s*(.*)$""", RegexOption.IGNORE_CASE).matchEntire(line) ?: return null
        val credits = match.groupValues[2].toDoubleOrNull() ?: return null
        val code = match.groupValues[1].trim()
        val title = match.groupValues[3].trim()
        parseCourseCode(code)?.let { return DegreePlanCourse.of(it, title, credits) }
        if (code.length > 40 || code.contains(":")) return null
        return DegreePlanCourse.of(null, title, credits, label = code)
    }

    fun parseCourseCode(code: String): CourseKey? {
        val match = Regex("""([A-Z]{2,5})\s*(\d{4}[A-Z]?)""").matchEntire(code.uppercase(Locale.US)) ?: return null
        return CourseKey(match.groupValues[1], match.groupValues[2])
    }

    fun normalize(line: String): String {
        val scalars = StringBuilder()
        for (ch in line) {
            val type = Character.getType(ch).toByte()
            when (type) {
                Character.CONTROL, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> scalars.append(' ')
                Character.FORMAT -> Unit
                else -> scalars.append(ch)
            }
        }
        var text = scalars.toString().replace(Regex(" {2,}"), " ").trim()
        val bullets = setOf('-', '•', '\u2013', '\u2014')
        if (text.isNotEmpty() && text[0] in bullets && !isSeparator(text)) {
            text = text.dropWhile { it in bullets }.trim()
        }
        return text
    }

    private fun headerValue(line: String, label: String): String? {
        if (!line.lowercase(Locale.US).startsWith(label.lowercase(Locale.US))) return null
        return line.drop(label.length).trim()
    }

    private fun isSeparator(line: String) = line.length >= 10 && line.all { it == '-' || it == '_' || it == '=' }

    fun parsePrintedDate(value: String): Long? {
        val zone = ZoneId.of("America/New_York")
        val patterns = listOf("MM/dd/yyyy HH:mm", "MM/dd/yyyy h:mm a", "MM/dd/yyyy")
        for (pattern in patterns) {
            val formatter = DateTimeFormatter.ofPattern(pattern, Locale.US)
            try {
                if (pattern == "MM/dd/yyyy") {
                    return LocalDate.parse(value, formatter).atStartOfDay(zone).toInstant().toEpochMilli()
                }
                return LocalDateTime.parse(value, formatter).atZone(zone).toInstant().toEpochMilli()
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun hours(credits: Double): String {
        val number = String.format(Locale.US, "%.1f", credits)
        return "($number ${if (credits == 1.0) "Hour" else "Hours"})"
    }

    fun exportCode(course: DegreePlanCourse): String {
        val key = course.key ?: return course.label
        val subject = if (key.subject.length < 4) key.subject.padEnd(4, ' ') else key.subject
        return subject + key.number
    }

    fun exportTitle(title: String) = title.take(TITLE_LENGTH)

    fun courseLine(course: DegreePlanCourse) = "${exportCode(course)} ${hours(course.credits)} ${exportTitle(course.title)}"

    fun termHeader(term: DegreePlanTerm): String {
        val gap = if (' ' in term.season.exportName) " " else "  "
        return "${term.season.exportName}$gap${term.year} ${hours(term.credits)} "
    }

    fun printedLine(epochMillis: Long): String {
        val formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy HH:mm", Locale.US).withZone(ZoneId.of("America/New_York"))
        return "Printed:  ${formatter.format(Instant.ofEpochMilli(epochMillis))}"
    }

    fun headerLines(plan: DegreePlan, printedAt: Long, includeStudent: Boolean = false): List<String> {
        val lines = mutableListOf(printedLine(printedAt))
        if (includeStudent) {
            lines += "Student:  ${plan.studentName ?: ""}"
            lines += "StudentID:  ${plan.studentID ?: ""}"
        }
        lines += "Degree Audit Plan Name:\t${plan.name}"
        lines += "Program:\t\t${plan.program ?: ""}"
        return lines
    }

    fun bodyLines(plan: DegreePlan): List<Pair<Int, String>> {
        val lines = mutableListOf(1 to "Completed Courses:  ")
        plan.completed.forEach { lines += 2 to courseLine(it) }
        for (term in plan.terms) {
            lines += 1 to separator
            lines += 1 to termHeader(term)
            term.courses.forEach { lines += 2 to courseLine(it) }
        }
        return lines
    }

    fun text(plan: DegreePlan, printedAt: Long = System.currentTimeMillis(), includeStudent: Boolean = false): String {
        val header = headerLines(plan, printedAt, includeStudent)
        val body = bodyLines(plan).map { "  ".repeat(it.first) + it.second }
        return (header + body).joinToString("\n")
    }
}

object DegreeCourseRepeats {
    fun countsSeparately(
        title: String, credits: Double, otherTitle: String, otherCredits: Double,
        crn: String? = null, otherCRN: String? = null,
    ): Boolean {
        if (credits <= 0 || otherCredits <= 0) return false
        val left = crn?.trim()?.ifEmpty { null }
        val right = otherCRN?.trim()?.ifEmpty { null }
        if (left != null || right != null) return left != null && right != null && left != right
        val first = normalizedTitle(title)
        val second = normalizedTitle(otherTitle)
        if (first.isNotEmpty() && second.isNotEmpty() && first != second) return true
        return "topic" in first || "topic" in second
    }

    fun countsSeparately(a: DegreePlanCourse, b: DegreePlanCourse): Boolean =
        countsSeparately(a.title, a.credits, b.title, b.credits, a.crn, b.crn)

    fun countsSeparately(a: DegreeAudit.CourseUse, b: DegreeAudit.CourseUse): Boolean =
        countsSeparately(a.title, a.credits, b.title, b.credits, a.crn, b.crn)

    private fun normalizedTitle(title: String): String =
        title.lowercase(Locale.US).replace("&", " and ").filter { it.isLetterOrDigit() }
}

/** Banner's course catalog either doesn't know a course, or knows it (with or without prerequisites). */
sealed class RequisiteAnswer {
    data class Known(val requisite: Requisite?) : RequisiteAnswer()
    data object Unknown : RequisiteAnswer()
}

object DegreePlanAnalysis {
    sealed class PrerequisiteStatus {
        data object Met : PrerequisiteStatus()
        data class Missing(val text: String) : PrerequisiteStatus()
        data object Unknown : PrerequisiteStatus()
        val isMissing get() = this is Missing
    }

    /** Course numbers that can satisfy a prerequisite. Attempts that earned nothing are left out. */
    fun coursesBefore(
        termIndex: Int,
        plan: DegreePlan,
        offeredForZero: (CourseKey) -> Boolean = { false },
    ): Set<CourseKey> {
        val keys = plan.satisfyingCompletedKeys(offeredForZero).toMutableSet()
        for (term in plan.terms.take(maxOf(0, termIndex))) keys += DegreePlan.satisfyingKeys(term.courses, offeredForZero)
        return keys
    }

    fun status(requisite: Requisite?, satisfied: Set<CourseKey>, equivalences: CourseEquivalences = CourseEquivalences.none): PrerequisiteStatus {
        if (requisite == null) return PrerequisiteStatus.Met
        val missing = unmetSummary(requisite, satisfied, equivalences) ?: return PrerequisiteStatus.Met
        return PrerequisiteStatus.Missing(missing)
    }

    fun unmetSummary(requisite: Requisite, satisfied: Set<CourseKey>, equivalences: CourseEquivalences = CourseEquivalences.none): String? =
        unmet(requisite, equivalences.expanding(satisfied))

    private fun unmet(requisite: Requisite, satisfied: Set<CourseKey>): String? = when (requisite) {
        is Requisite.CourseReq -> if (requisite.key in satisfied) null else requisite.key.description
        is Requisite.TestReq -> null
        is Requisite.And -> {
            val parts = unique(requisite.items.mapNotNull { unmet(it, satisfied) })
            when (parts.size) {
                0 -> null
                1 -> parts.first()
                2, 3 -> parts.joinToString(" and ") { parenthesizedIfCompound(it) }
                else -> parts.take(2).joinToString(", ") { parenthesizedIfCompound(it) } + " and ${parts.size - 2} more"
            }
        }
        is Requisite.Or -> {
            if (requisite.items.any { unmet(it, satisfied) == null }) null
            else {
                val courses = requisite.items.mapNotNull { (it as? Requisite.CourseReq)?.key }
                if (courses.size == requisite.items.size) {
                    val names = unique(courses.map { it.description })
                    if (names.size <= 3) names.joinToString(" or ")
                    else "${names[0]}, ${names[1]} or ${names.size - 2} others"
                } else {
                    val best = requisite.items.minByOrNull { count(it, satisfied) }
                    val text = best?.let { unmet(it, satisfied) } ?: requisite.summary
                    "${parenthesizedIfCompound(text)} or another option"
                }
            }
        }
    }

    fun missingCount(requisite: Requisite, satisfied: Set<CourseKey>, equivalences: CourseEquivalences = CourseEquivalences.none): Int =
        count(requisite, equivalences.expanding(satisfied))

    private fun count(requisite: Requisite, satisfied: Set<CourseKey>): Int = when (requisite) {
        is Requisite.CourseReq -> if (requisite.key in satisfied) 0 else 1
        is Requisite.TestReq -> 0
        is Requisite.And -> requisite.items.sumOf { count(it, satisfied) }
        is Requisite.Or -> requisite.items.minOfOrNull { count(it, satisfied) } ?: 0
    }

    private fun parenthesizedIfCompound(text: String) =
        if (" or " in text || " and " in text || text.endsWith(" more")) "($text)" else text

    private fun unique(texts: List<String>): List<String> {
        val seen = HashSet<String>()
        return texts.filter { seen.add(it) }
    }

    /**
     * Prerequisites of a planned course. A listed course with details uses the catalog.
     * Otherwise [lookup] answers [RequisiteAnswer.Known] (including a null requisite) or
     * [RequisiteAnswer.Unknown]. Declared equivalences always count. [offeredForZero] adds courses
     * known to carry no credit beyond the ones [catalog] lists.
     */
    fun prerequisiteStatus(
        key: CourseKey,
        termIndex: Int,
        plan: DegreePlan,
        catalog: app.termorganize.logic.search.CatalogIndex?,
        lookup: ((CourseKey) -> RequisiteAnswer)? = null,
        equivalences: CourseEquivalences = CourseEquivalences.none,
        offeredForZero: (CourseKey) -> Boolean = { false },
    ): PrerequisiteStatus {
        val taken = coursesBefore(termIndex, plan) {
            catalog?.course(it)?.isOfferedForZeroCredit == true || offeredForZero(it)
        }
        val counting = equivalences.merging(plan.declaredEquivalences)
        val listed = catalog?.course(key)
        if (listed != null && listed.detailsLoaded) return status(listed.prereqs, taken, counting)
        if (lookup != null) {
            when (val known = lookup(key)) {
                is RequisiteAnswer.Known -> return status(known.requisite, taken, counting)
                RequisiteAnswer.Unknown -> Unit
            }
        }
        return PrerequisiteStatus.Unknown
    }

    /** Courses a requisite names that were not taken, covered by an equivalent that was. */
    fun coveringEquivalents(requisite: Requisite, taken: Set<CourseKey>, equivalences: CourseEquivalences): Map<CourseKey, CourseKey> {
        val covering = LinkedHashMap<CourseKey, CourseKey>()
        for (key in requisite.referencedCourses) {
            if (key in taken) continue
            val equivalent = equivalences.satisfier(key, taken) ?: continue
            covering[key] = equivalent
        }
        return covering
    }

    fun duplicateHeader(count: Int, hasUncredited: Boolean = false): String {
        return repeatNotice(count, if (hasUncredited) "Copies with credit count. Attempts with no credit do not." else "Each copy still counts.")
    }

    private fun repeatNotice(count: Int, counting: String): String {
        val noun = if (count == 1) "1 course appears" else "$count courses appear"
        return "$noun more than once in this plan. $counting"
    }

    /**
     * The plan's duplicate warning, or null when nothing repeats. Courses [offeredForZero] credit
     * are finished work, so they are not described as attempts.
     */
    fun duplicateHeader(plan: DegreePlan, offeredForZero: (CourseKey) -> Boolean = { false }): String? {
        val rows = warnedRows(plan)
        val count = rows.mapNotNull { it.key }.distinct().size
        if (count == 0) return null
        val attempts = rows.any { it.isUncreditedAttempt(offeredForZero) }
        if (attempts || rows.none(::carriesNoCredit)) return duplicateHeader(count, attempts)
        val counting = when {
            !rows.all(::carriesNoCredit) -> "Each copy with credit still counts."
            count == 1 -> "This course carries no credit."
            else -> "These courses carry no credit."
        }
        return repeatNotice(count, counting)
    }

    /** Co-ops are left out because they are recognized without credit. */
    private fun carriesNoCredit(course: DegreePlanCourse): Boolean = course.credits <= 0 && !course.isCoop

    fun addingAgain(termName: String): String =
        "Already in $termName. Adding it again keeps both copies."

    /**
     * Where a course number already sits, so the add form can name it.
     * A planned term wins over completed work. Completed copies use the Completed section name.
     */
    fun existingCopyTerm(plan: DegreePlan, key: CourseKey): String? {
        val term = plan.terms.firstOrNull { term -> term.courses.any { it.key == key } }
        if (term != null) return term.shortName
        if (plan.completed.any { it.key == key }) return "Completed"
        return null
    }

    fun addingAgainNotice(plan: DegreePlan, key: CourseKey): String? =
        existingCopyTerm(plan, key)?.let(::addingAgain)

    /**
     * Rows that repeat a course number without counting separately.
     * Positive-credit rows need distinct CRNs or, if both unpinned, different titles or topics.
     * The same CRN twice, or two seminars with no CRN, are warned.
     * Completed and planned rows are compared with each other.
     */
    fun duplicatedRowIds(plan: DegreePlan): Set<String> = warnedRows(plan).map { it.id }.toSet()

    fun duplicateKeys(plan: DegreePlan): Set<CourseKey> = warnedRows(plan).mapNotNull { it.key }.toSet()

    /**
     * Non-blocking warning for one duplicated row, or null when the row is not
     * duplicated. Covers completed-vs-completed, completed-vs-planned, and planned-vs-planned.
     * A row for a course [offeredForZero] credit is not called an attempt.
     */
    fun duplicateRowNote(
        plan: DegreePlan,
        course: DegreePlanCourse,
        termName: String? = null,
        offeredForZero: (CourseKey) -> Boolean = { false },
    ): String? {
        val key = course.key ?: return null
        if (course.id !in duplicatedRowIds(plan)) return null
        fun repeats(item: DegreePlanCourse): Boolean =
            item.id != course.id && item.key == key && !DegreeCourseRepeats.countsSeparately(item, course)
        fun holds(courses: List<DegreePlanCourse>): Boolean = courses.any(::repeats)
        val others = planRows(plan).filter(::repeats)
        val counting = when {
            course.isUncreditedAttempt(offeredForZero) -> "This attempt has no credit and does not count."
            carriesNoCredit(course) -> if (others.all(::carriesNoCredit)) "This course carries no credit." else "This copy carries no credit."
            others.none(::carriesNoCredit) -> "Each copy still counts."
            others.all { it.isUncreditedAttempt(offeredForZero) } -> "Only this copy has credit and counts."
            others.all(::carriesNoCredit) -> "Only this copy has credit."
            else -> "Each copy with credit still counts."
        }
        if (plan.completed.any { it.id == course.id }) {
            val planned = plan.terms.filter { holds(it.courses) }
            return if (planned.isNotEmpty()) {
                "Also planned in ${planned.joinToString(", ") { it.shortName }}. $counting"
            } else {
                "Listed more than once in completed courses. $counting"
            }
        }
        if (holds(plan.completed)) return "Already in your completed courses. $counting"
        val ownTerm = plan.terms.firstOrNull { term -> term.courses.any { it.id == course.id } }
        if (ownTerm != null && holds(ownTerm.courses)) {
            return "Listed more than once in ${termName ?: ownTerm.shortName}. $counting"
        }
        val otherTerms = plan.terms.filter { it.id != ownTerm?.id && holds(it.courses) }
        if (otherTerms.isNotEmpty()) {
            return "Also planned in ${otherTerms.joinToString(", ") { it.shortName }}. $counting"
        }
        return null
    }

    /** First copy keeps the course code. Later copies are "CS 4973 (2)", including warned ones. */
    fun courseCopyLabel(plan: DegreePlan, course: DegreePlanCourse): String {
        val key = course.key ?: return course.label.ifBlank { "Course" }
        val id = key.description
        val copies = planRows(plan).filter { it.key == key }
        val index = copies.indexOfFirst { it.id == course.id }
        return if (index > 0) "$id (${index + 1})" else id
    }

    /**
     * Hours for the add form. Null [text] means the field was never edited, so it starts at the
     * course's own hours, or 4 for a course the catalog does not list. Blank also uses the course's
     * hours. Zero is a real answer. Returns null when the text is not a usable number of hours, or
     * is a value a variable-credit course does not offer, so the form never saves a different one.
     */
    fun draftCredits(text: String?, listed: Course?): Double? {
        val usual = listed?.let { VariableCredits.seed(it, it.minCredits).credits }
        if (text == null) return usual ?: 4.0
        if (text.isBlank()) return usual
        val hours = text.trim().toDoubleOrNull() ?: return null
        if (!hours.isFinite() || hours < 0) return null
        if (hours == 0.0) return 0.0
        return hours.takeIf { VariableCredits.seedChosen(listed, it).credits == it }
    }

    /** Text under the Hours field: the choices for a variable-credit course, what blank saves, or how to fix the entry. */
    fun draftCreditsHint(listed: Course?, unusable: Boolean = false): String? {
        val accepted = when {
            listed != null && listed.isVariableCredit -> "${VariableCredits.choices(listed.minCredits, listed.maxCredits)}."
            unusable -> "Enter hours as a number, zero or more."
            else -> null
        }
        val blank = listed?.let { "Blank uses ${CreditFormatter.number(VariableCredits.seed(it, it.minCredits).credits)}." }
        return listOfNotNull(accepted, blank).joinToString(" ").ifEmpty { null }
    }

    /**
     * Builds a degree-plan row from form inputs, keeping the catalog title when [title] is blank
     * so the "topic" duplicate exemption still applies to special-topics courses.
     * [enteredCredits] of zero is kept even when the course has a higher minimum.
     */
    fun courseFromDraft(
        code: String,
        title: String,
        enteredCredits: Double,
        listed: Course? = null,
        explicitZero: Boolean = enteredCredits == 0.0,
    ): DegreePlanCourse {
        val parsedKey = CourseKey.parse(code)
        val seeded = VariableCredits.seedChosen(listed, enteredCredits)
        val fallbackLabel = parsedKey?.description ?: code.trim()
        val resolvedTitle = title.trim().ifBlank { listed?.title?.takeIf { it.isNotBlank() } ?: fallbackLabel }
        return DegreePlanCourse.of(
            parsedKey,
            resolvedTitle,
            seeded.credits,
            fallbackLabel,
            creditLow = seeded.low,
            creditHigh = seeded.high,
        ).copy(explicitZero = seeded.credits == 0.0 && explicitZero)
    }

    private fun planRows(plan: DegreePlan): List<DegreePlanCourse> =
        plan.completed + plan.terms.flatMap { it.courses }

    private fun warnedRows(plan: DegreePlan): List<DegreePlanCourse> {
        val grouped = LinkedHashMap<CourseKey, MutableList<DegreePlanCourse>>()
        for (course in planRows(plan)) {
            val key = course.key ?: continue
            grouped.getOrPut(key) { mutableListOf() }.add(course)
        }
        val warned = ArrayList<DegreePlanCourse>()
        for (group in grouped.values) {
            if (group.size < 2) continue
            for (course in group) {
                val repeats = group.any { other ->
                    other.id != course.id && !DegreeCourseRepeats.countsSeparately(course, other)
                }
                if (repeats) warned += course
            }
        }
        return warned
    }
}

data class ScheduleAutofillSuggestion(
    val source: Source,
    val planName: String,
    val semester: String?,
    val title: String,
    val detail: String,
    val isExactTerm: Boolean,
    val courses: List<CourseKey>,
    val unavailable: List<CourseKey>,
    /** CRN already stored for each [courses] entry. Null means the row has no section. */
    val courseCRNs: List<String?> = emptyList(),
    /** Chosen credits for each [courses] entry. Null means the row has no saved choice. */
    val courseCredits: List<Double?> = emptyList(),
    val courseCreditLows: List<Double?> = emptyList(),
    val courseCreditHighs: List<Double?> = emptyList(),
    val courseExplicitZeros: List<Boolean> = emptyList(),
) {
    fun syncedRows(): List<SyncedRow> =
        courses.mapIndexed { index, key ->
            SyncedRow(
                key,
                courseCRNs.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() },
                courseCredits.getOrNull(index),
                courseCreditLows.getOrNull(index),
                courseCreditHighs.getOrNull(index),
                courseExplicitZeros.getOrNull(index) ?: (courseCredits.getOrNull(index) == 0.0),
            )
        }
    sealed class Source {
        data class Degree(val planId: String, val termId: String) : Source()
        data class Schedule(val planId: String) : Source()
    }
    val id: String
        get() = when (source) {
            is Source.Degree -> "degree-${source.planId}-${source.termId}"
            is Source.Schedule -> "schedule-${source.planId}"
        }
}

/** One degree or schedule row carried across a sync. Credits stay on that row and are not merged. */
data class SyncedRow(
    val key: CourseKey,
    val crn: String? = null,
    val credits: Double? = null,
    val creditLow: Double? = null,
    val creditHigh: Double? = null,
    val explicitZero: Boolean = credits == 0.0,
)

/** Copies schedule rows without collapsing a repeated course number or choosing a section. */
object ScheduleCourseSync {
    fun merge(plan: SchedulePlan, rows: List<SyncedRow>): SchedulePlan {
        val available = plan.courses.indices.toMutableList()
        val courses = plan.courses.toMutableList()
        var selected = plan.selectedCRNs
        var changed = false
        for (row in rows) {
            val crn = row.crn?.trim()?.takeIf { it.isNotEmpty() }
            val at = available.indexOfFirst { index -> courses[index].key == row.key && courses[index].manualCRN == crn }
            if (at >= 0) {
                val index = available.removeAt(at)
                val updated = courses[index].withSyncedCredits(row)
                if (updated != courses[index]) {
                    courses[index] = updated
                    changed = true
                }
                continue
            }
            changed = true
            val usedColors = courses.map { it.colorIndex }.toSet()
            val color = (0 until COURSE_COLOR_COUNT).firstOrNull { it !in usedColors } ?: courses.size % COURSE_COLOR_COUNT
            courses += PlanCourse(
                row.key,
                colorIndex = color,
                crn = crn,
                credits = row.credits,
                creditLow = row.creditLow,
                creditHigh = row.creditHigh,
                explicitZero = row.explicitZero,
            )
            if (crn != null && crn !in selected) selected = selected + crn
        }
        if (!changed) return plan
        return plan.copy(courses = courses.toList(), selectedCRNs = selected)
    }

    private fun PlanCourse.withSyncedCredits(row: SyncedRow): PlanCourse {
        if (row.credits == null && row.creditLow == null && row.creditHigh == null) return this
        return copy(
            credits = row.credits ?: credits,
            creditLow = row.creditLow ?: creditLow,
            creditHigh = row.creditHigh ?: creditHigh,
            explicitZero = if (row.credits == null) explicitZero else row.explicitZero,
        )
    }
}

object DegreePlanAutofill {
    fun monthIndex(term: Term): Int {
        val season = PlanSeason.fromTerm(term.season)
        return term.calendarYear * 12 + season.startMonth - 1
    }

    fun scheduleSuggestions(
        term: Term,
        degreePlans: List<DegreePlan>,
        schedulePlans: List<SchedulePlan>,
        excludingPlanID: String? = null,
        alreadyInPlan: Collection<CourseKey> = emptySet(),
        index: CatalogIndex? = null,
        alreadyCRNs: List<String?>? = null,
        currentPlan: SchedulePlan? = null,
    ): List<ScheduleAutofillSuggestion> {
        val target = monthIndex(term)
        val exact = mutableListOf<ScheduleAutofillSuggestion>()
        val closest = mutableListOf<ScheduleAutofillSuggestion>()
        val slots = currentPlan?.courses?.map { row ->
            row.key to row.matchingCRNs(currentPlan.creditSection(row, index))
        } ?: alreadyInPlan.mapIndexed { i, key ->
            val crn = alreadyCRNs?.takeIf { it.size == alreadyInPlan.size }?.get(i)?.trim()?.ifEmpty { null }
            key to listOf(crn)
        }
        fun missing(rows: List<SyncedRow>): List<SyncedRow> {
            val remaining = rows.toMutableList()
            for ((key, crns) in slots) {
                val match = crns.firstNotNullOfOrNull { crn ->
                    remaining.indexOfFirst { it.key == key && it.crn == crn }.takeIf { it >= 0 }
                }
                if (match != null) remaining.removeAt(match)
            }
            return remaining
        }
        fun split(rows: List<SyncedRow>): Pair<List<SyncedRow>, List<CourseKey>> {
            if (index == null || index.term.code != term.code) return rows to emptyList()
            val offered = mutableListOf<SyncedRow>()
            val unavailable = mutableListOf<CourseKey>()
            for (row in rows) {
                if (index.sections(row.key).isEmpty()) unavailable += row.key else offered += row
            }
            return offered to unavailable
        }
        fun suggestionFor(rows: List<SyncedRow>, build: (List<CourseKey>, List<String?>, List<Double?>, List<Double?>, List<Double?>) -> ScheduleAutofillSuggestion): ScheduleAutofillSuggestion =
            build(
                rows.map { it.key },
                rows.map { it.crn },
                rows.map { it.credits },
                rows.map { it.creditLow },
                rows.map { it.creditHigh },
            )
        val ordered = degreePlans.sortedWith(compareBy<DegreePlan> { if (it.isPrimary) 0 else 1 }.thenByDescending { it.updatedAt })
        for (plan in ordered) {
            val candidates = plan.terms.mapNotNull { planTerm ->
                val rows = missing(planTerm.courses.mapNotNull { course ->
                    course.key?.let {
                        SyncedRow(
                            it, course.manualCRN, course.credits, course.creditLow, course.creditHigh,
                            explicitZero = course.credits == 0.0 && course.zeroIsExplicit,
                        )
                    }
                })
                if (rows.isEmpty()) null else Triple(planTerm, rows, abs(planTerm.monthIndex - target))
            }
            val best = candidates.minWithOrNull(
                compareBy<Triple<DegreePlanTerm, List<SyncedRow>, Int>> { it.third }.thenByDescending { it.first.sortKey },
            ) ?: continue
            val (offered, unavailable) = split(best.second)
            if (offered.isEmpty() && unavailable.isEmpty()) continue
            val isExact = best.first.matches(term)
            val suggestion = suggestionFor(offered) { keys, crns, credits, lows, highs ->
                ScheduleAutofillSuggestion(
                    ScheduleAutofillSuggestion.Source.Degree(plan.id, best.first.id),
                    plan.name,
                    best.first.shortName,
                    "From “${plan.name}” · ${best.first.shortName}",
                    if (isExact) "Your plan for this term" else if (best.third == 0) "Planned for this time" else "Closest semester you planned",
                    isExact,
                    keys,
                    unavailable,
                    crns,
                    credits,
                    lows,
                    highs,
                    courseExplicitZeros = offered.map { it.explicitZero },
                )
            }
            if (isExact) exact += suggestion else closest += suggestion
        }
        val copies = schedulePlans
            .filter { it.termCode == term.code && it.id != (currentPlan?.id ?: excludingPlanID) && it.courses.isNotEmpty() }
            .sortedByDescending { it.updatedAt }
            .take(2)
            .mapNotNull { plan ->
                val rows = missing(plan.courses.map {
                    SyncedRow(it.key, it.manualCRN, it.credits, it.creditLow, it.creditHigh, it.explicitZero)
                })
                if (rows.isEmpty()) null
                else suggestionFor(rows) { keys, crns, credits, lows, highs ->
                    ScheduleAutofillSuggestion(
                        ScheduleAutofillSuggestion.Source.Schedule(plan.id),
                        plan.name, null, "Copy “${plan.name}”",
                        if (plan.isPrimary) "Your schedule for this term" else "Another schedule for this term",
                        true, keys, emptyList(), crns, credits, lows, highs,
                        courseExplicitZeros = rows.map { it.explicitZero },
                    )
                }
            }
        return exact + copies + closest
    }

    private fun draftCredits(row: PlanCourse, course: Course?, section: CourseSection?): VariableCredits.Seed {
        row.sectionChoice(section)?.let { return it }
        if (course == null) return VariableCredits.Seed(row.credits ?: 4.0, row.creditLow, row.creditHigh)
        val chosen = row.credits
        if (chosen != null && (chosen == 0.0 || course.isVariableCredit)) {
            return VariableCredits.seedChosen(course, chosen)
        }
        return VariableCredits.seed(course, course.minCredits)
    }

    /** Primary schedules a new draft reads, for terms that have not ended, earliest first. */
    fun draftSchedules(schedulePlans: List<SchedulePlan>, now: Instant = Instant.now()): List<SchedulePlan> =
        schedulePlans.filter { plan ->
            val window = TermCalendar.window(plan.termCode)
            plan.isPrimary && plan.courses.isNotEmpty() && (window == null || !window.endInclusive.isBefore(now))
        }.sortedBy { plan ->
            val term = Term(plan.termCode, "")
            DegreePlanTerm(season = PlanSeason.fromTerm(term.season), year = term.calendarYear).sortKey
        }

    fun newDegreePlanDraft(
        name: String,
        source: DegreePlan?,
        schedulePlans: List<SchedulePlan>,
        catalogIndex: (String) -> CatalogIndex?,
        now: Instant = Instant.now(),
        offeredForZero: (CourseKey) -> Boolean = { false },
    ): DegreePlan {
        var draft = DegreePlan(name = name)
        if (source != null) {
            val copied = DegreePlanEditing.withFreshIds(source)
            draft = draft.copy(
                program = source.program,
                catalogYear = source.catalogYear,
                catalogProgramPath = source.catalogProgramPath,
                catalogProgramTitle = source.catalogProgramTitle,
                concentrationID = source.concentrationID,
                substitutions = copied.substitutions.map { it.copy(id = UUID.randomUUID().toString()) },
                courseEquivalences = source.courseEquivalences.map { it.copy(id = UUID.randomUUID().toString()) },
                completed = copied.completed,
                terms = copied.terms,
            )
        }
        val completed = draft.completed.toMutableList()
        // Within each section match, claim a planned row before a completed one.
        // A completed row claimed by one term is not available to a later term.
        val unclaimed = (draft.terms.flatMap { it.courses } + completed).map { it.id }.toMutableSet()
        for (plan in draftSchedules(schedulePlans, now)) {
            val term = Term(plan.termCode, "")
            val season = PlanSeason.fromTerm(term.season)
            val index = catalogIndex(plan.termCode)
            fun isPastAttempt(course: DegreePlanCourse) =
                course.isUncreditedAttempt { index?.course(it)?.isOfferedForZeroCredit == true || offeredForZero(it) }
            val terms = draft.terms.toMutableList()
            val existing = terms.indexOfFirst { it.season == season && it.year == term.calendarYear }
            val position = if (existing >= 0) existing else {
                terms += DegreePlanTerm(season = season, year = term.calendarYear)
                terms.lastIndex
            }
            val added = terms[position].courses.toMutableList()
            for (row in plan.courses) {
                val section = plan.creditSection(row, index)
                val crns = row.matchingCRNs(section)
                val course = index?.course(row.key)
                val credits = draftCredits(row, course, section)
                val match = crns.firstNotNullOfOrNull { crn ->
                    fun matches(course: DegreePlanCourse) =
                        course.id in unclaimed && course.key == row.key && course.manualCRN == crn
                    // Prefer an existing attempt for an explicit zero. A retake must not replace it.
                    val attempt = if (row.credits == 0.0) added.indexOfFirst { matches(it) && isPastAttempt(it) } else -1
                    val planned = if (attempt >= 0) attempt else added.indexOfFirst { matches(it) && !isPastAttempt(it) }
                    if (planned >= 0) return@firstNotNullOfOrNull added to planned
                    val done = completed.indexOfFirst {
                        matches(it) && !isPastAttempt(it) && (row.credits != 0.0 || it.credits == 0.0)
                    }
                    if (done >= 0) completed to done else null
                }
                if (match != null) {
                    val (target, at) = match
                    val claimed = target[at]
                    unclaimed.remove(claimed.id)
                    val choice = when {
                        row.credits != null -> credits
                        target === added -> VariableCredits.sectionChoice(section, claimed.credits)
                        else -> null
                    }
                    val keepRange = choice == null || (course == null && section == null && choice.low == null)
                    val next = claimed.copy(
                        credits = choice?.credits ?: claimed.credits,
                        creditLow = if (keepRange) claimed.creditLow else choice?.low,
                        creditHigh = if (keepRange) claimed.creditHigh else choice?.high,
                    ).keepingExplicitZero(claimed)
                    val recorded = next.credits == 0.0 && row.credits != null && row.zeroIsExplicit
                    target[at] = if (recorded) next.copy(explicitZero = true) else next
                    continue
                }
                added += DegreePlanCourse.of(
                    row.key,
                    DegreePlanFormat.exportTitle(course?.title ?: row.key.description),
                    credits.credits,
                    // A generated section can change. Only a manual pin belongs on a degree row.
                    crn = row.manualCRN,
                    creditLow = credits.low,
                    creditHigh = credits.high,
                ).copy(explicitZero = credits.credits == 0.0 && row.credits != null && row.zeroIsExplicit)
            }
            terms[position] = terms[position].copy(courses = added)
            draft = draft.copy(terms = terms)
        }
        return draft.copy(completed = completed).sorted()
    }

    fun nextSemesters(plan: DegreePlan, count: Int = 4, now: Instant = Instant.now()): List<DegreePlanTerm> {
        val order = listOf(PlanSeason.SPRING, PlanSeason.SUMMER_A, PlanSeason.SUMMER_B, PlanSeason.FALL)
        val date = now.atZone(TermCalendar.newYork)
        var year = date.year
        var seasonIndex = when (date.monthValue) {
            in 1..4 -> 0
            in 5..6 -> 1
            in 7..8 -> 2
            else -> 3
        }
        plan.terms.lastOrNull()?.let { last ->
            val i = order.indexOf(last.season)
            if (i >= 0) {
                year = last.year
                seasonIndex = i + 1
            }
        }
        val existing = plan.terms.map { "${it.season}-${it.year}" }.toSet()
        val result = mutableListOf<DegreePlanTerm>()
        while (result.size < count) {
            if (seasonIndex >= order.size) {
                seasonIndex = 0
                year += 1
            }
            val candidate = DegreePlanTerm(season = order[seasonIndex], year = year)
            if ("${candidate.season}-${candidate.year}" !in existing) result += candidate
            seasonIndex += 1
        }
        return result
    }
}
