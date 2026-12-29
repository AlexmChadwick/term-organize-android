// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.offering.OfferingHistory
import java.time.Instant

/**
 * Where the plan finishes. Only the cases the feasibility wording needs are ported. The
 * audit-based estimator that finds the milestone (Swift `DegreeMilestone.find`) is not ported.
 */
sealed class DegreeMilestone {
    data object Completed : DegreeMilestone()
    data class After(val termID: String, val name: String) : DegreeMilestone()
}

/**
 * Whether a planned semester can actually be taken: every course is offered then, and the
 * courses have a conflict-free combination of sections when that term's catalog is on the
 * device.
 *
 * Offering comes from the term's own sections when its catalog is loaded (a course with no
 * sections isn’t taught that term). Otherwise it comes from [OfferingHistory], and the
 * wording says the conclusion is a prediction. A season the history can’t speak to isn’t
 * treated as unoffered. Time clashes are only reported when section data exists; sections
 * without a weekly meeting never conflict, the same rule the schedule generator uses.
 *
 * A co-op term (one that holds a co-op work experience) is also unworkable when the classes
 * beside the co-op exceed [DegreePlanLoad.coopClassCredits]. Past semesters are left alone.
 */
object DegreePlanFeasibility {
    /** Where an "isn’t offered" conclusion came from. */
    enum class OfferingBasis {
        /** The term's catalog is loaded, and the course has no sections in it. */
        CATALOG,

        /** No catalog for that term; recent terms of the same season didn't list it. */
        PREDICTION,
    }

    sealed class Kind {
        data class NotOffered(val basis: OfferingBasis) : Kind()
        data object TimeClash : Kind()
        /** Classes beside a co-op exceed the co-op load. */
        data object CoopLoad : Kind()
    }

    data class Problem(
        val id: String,
        /** The planned row, when the problem is about one course. */
        val courseID: String?,
        val course: CourseKey?,
        val kind: Kind,
        /** One line for the semester, e.g. `Predicted: CS 3386 not offered in a spring term in the last 2 years`. */
        val text: String,
    ) {
        val isPrediction: Boolean
            get() = (kind as? Kind.NotOffered)?.basis == OfferingBasis.PREDICTION
    }

    data class TermReport(
        val termID: String,
        val name: String,
        val problems: List<Problem>,
        /**
         * Courses that have to leave for the semester to work: not offered, a proven minimum
         * set to resolve a time clash (if found within budget), or the classes that put a
         * co-op term over its load.
         */
        val coursesToMove: List<String>,
    ) {
        val isInfeasible: Boolean get() = problems.isNotEmpty()
        val isPredicted: Boolean
            get() = problems.any { it.isPrediction } && problems.none { !it.isPrediction }
    }

    data class Report(val terms: List<TermReport>) {
        fun report(forTermID: String): TermReport? = terms.firstOrNull { it.termID == forTermID }

        val infeasibleTerms: List<TermReport> get() = terms.filter { it.isInfeasible }

        /**
         * The line that replaces the on-track line when a semester at or before the finish
         * can’t be taken. Null when the finish still holds, when there is no known finish, or
         * when the degree is already complete (later semesters don't change that).
         */
        fun blockedFinishLine(milestone: DegreeMilestone?, plan: DegreePlan, now: Instant = Instant.now()): String? {
            val finishID = (milestone as? DegreeMilestone.After)?.termID ?: return null
            val finish = plan.terms.firstOrNull { it.id == finishID } ?: return null
            val blocking = infeasibleTerms.mapNotNull { report ->
                val term = plan.terms.firstOrNull { it.id == report.termID } ?: return@mapNotNull null
                if (term.sortKey <= finish.sortKey && !term.degreePlanHasEnded(now)) term else null
            }
            if (blocking.isEmpty()) return null
            if (blocking.size == 1) return "${blocking[0].name} can’t be taken as planned"
            return "${blocking.size} semesters can’t be taken as planned"
        }

        /**
         * The line for the plan header. A known finish is blocked only by a semester at or
         * before it (later semesters are optional once the degree is met). With no finish yet,
         * any upcoming semester that can’t be taken is named.
         */
        fun warningLine(milestone: DegreeMilestone?, plan: DegreePlan, now: Instant = Instant.now()): String? {
            blockedFinishLine(milestone, plan, now)?.let { return it }
            if (milestone != null) return null
            val upcoming = infeasibleTerms.mapNotNull { report ->
                val term = plan.terms.firstOrNull { it.id == report.termID } ?: return@mapNotNull null
                if (term.degreePlanHasEnded(now)) null else term.name
            }
            if (upcoming.isEmpty()) return null
            if (upcoming.size == 1) return "${upcoming[0]} can’t be taken as planned"
            return "${upcoming.size} semesters can’t be taken as planned"
        }
    }

    /**
     * Sections of courses in one loaded term. A course mapped to an empty list was looked up
     * and has no sections. Courses that might move into the term belong in the map too.
     */
    data class TermSections(val byCourse: Map<CourseKey, List<CourseSection>>)

    /**
     * - Parameters:
     *   - sections: the term's catalog sections, or null when it isn’t loaded. Keys are the
     *     courses to judge; a missing course is treated as having no sections.
     */
    fun assess(
        plan: DegreePlan,
        history: OfferingHistory,
        sections: (DegreePlanTerm) -> TermSections?,
        now: Instant = Instant.now(),
        searchLimit: Int = 100_000,
    ): Report {
        val search = SectionSearch(searchLimit)
        val sorted = plan.sorted()
        val terms = ArrayList<TermReport>()
        for (term in sorted.terms) {
            if (term.degreePlanHasEnded(now) || term.courses.isEmpty()) continue
            terms += report(forTerm = term, history = history, sections = sections(term), search = search)
        }
        return Report(terms)
    }

    /** Choose the posted session before checking which catalogs are on the device. */
    internal fun sectionsFor(
        semester: DegreePlanTerm,
        terms: List<Term>,
        open: TermCatalog?,
        load: (String) -> TermCatalog?,
    ): TermSections? {
        val matches = terms.filter { it.college == Term.College.NEU && semester.matches(it) }
        val exact = matches.firstOrNull { PlanSeason.fromTerm(it.season) == semester.season }
        // Keep the generated code for offline plans with no matching term listing.
        val code = (exact ?: matches.firstOrNull())?.code ?: semester.degreePlanBannerCode
        val catalog = open?.takeIf { it.term.code == code } ?: load(code)
        return sectionMap(catalog, semester.courses.mapNotNull { it.key })
    }

    /** A missing catalog is unknown. A missing course in a loaded catalog has no sections. */
    fun sectionMap(catalog: TermCatalog?, keys: List<CourseKey>): TermSections? {
        if (catalog == null) return null
        val grouped = catalog.sections.groupBy { it.courseKey }
        val byCourse = HashMap<CourseKey, List<CourseSection>>()
        for (key in keys) byCourse[key] = grouped[key] ?: emptyList()
        return TermSections(byCourse)
    }

    /** True unless a clash is proven. Use the three outcomes below to verify a move. */
    fun hasConflictFreeCombination(groups: List<List<CourseSection>>, nodeLimit: Int = 100_000): Boolean =
        SectionSearch(nodeLimit).check(groups) != Outcome.CLASH

    private enum class Outcome { FITS, CLASH, UNKNOWN }

    /** One budget for every semester, including removal candidates and overlap explanations. */
    private class SectionSearch(private var remaining: Int) {
        private fun spend(): Boolean {
            if (remaining <= 0) return false
            remaining--
            return true
        }

        fun check(groups: List<List<CourseSection>>): Outcome {
            val ordered = groups.sortedBy { it.size }
            val chosen = ArrayList<CourseSection>()
            fun search(): Outcome {
                if (chosen.size == ordered.size) return Outcome.FITS
                choice@ for (section in ordered[chosen.size]) {
                    if (!spend()) return Outcome.UNKNOWN
                    for (previous in chosen) {
                        if (!spend()) return Outcome.UNKNOWN
                        if (previous.conflicts(section)) continue@choice
                    }
                    chosen.add(section)
                    val result = search()
                    chosen.removeAt(chosen.lastIndex)
                    if (result != Outcome.CLASH) return result
                }
                return Outcome.CLASH
            }
            return search()
        }

        /** Visit one set of row indices at a time, smallest first, breaking ties in plan order. */
        fun smallestBlockingSet(groups: List<List<CourseSection>>): List<Int> {
            for (size in 1 until groups.size) {
                val removed = IntArray(size) { it }
                while (true) {
                    if (!spend()) return emptyList()
                    val kept = groups.filterIndexed { index, _ -> index !in removed }
                    when (check(kept)) {
                        Outcome.FITS -> return removed.toList()
                        Outcome.UNKNOWN -> return emptyList()
                        Outcome.CLASH -> Unit
                    }
                    // Advance the rightmost index that can move, then reset its suffix.
                    val pivot = removed.indices.lastOrNull { removed[it] < groups.size - size + it } ?: break
                    removed[pivot]++
                    for (i in pivot + 1 until size) removed[i] = removed[i - 1] + 1
                }
            }
            return emptyList()
        }
    }

    private fun report(
        forTerm: DegreePlanTerm,
        history: OfferingHistory,
        sections: TermSections?,
        search: SectionSearch,
    ): TermReport {
        val problems = ArrayList<Problem>()
        val toMove = ArrayList<String>()
        val offered = ArrayList<Pair<String, CourseKey>>()

        for (course in forTerm.courses) {
            val key = course.key ?: continue
            if (sections != null) {
                val listed = sections.byCourse[key] ?: emptyList()
                if (listed.isEmpty()) {
                    problems += Problem(
                        id = "offered-${course.id}",
                        courseID = course.id,
                        course = key,
                        kind = Kind.NotOffered(OfferingBasis.CATALOG),
                        text = "${key.description} isn’t offered in ${forTerm.name}",
                    )
                    toMove += course.id
                } else {
                    offered += (course.id to key)
                }
            } else if (history.isLikelyOffered(key, forTerm.season) == false) {
                val summary = history.summary(key, forTerm.season)
                val rest = summary.replaceFirstChar { it.lowercase() }
                problems += Problem(
                    id = "offered-${course.id}",
                    courseID = course.id,
                    course = key,
                    kind = Kind.NotOffered(OfferingBasis.PREDICTION),
                    text = "Predicted: ${key.description} $rest",
                )
                toMove += course.id
            } else {
                offered += (course.id to key)
            }
        }

        if (sections != null && offered.size >= 2) {
            val groups = offered.map { sections.byCourse[it.second] ?: emptyList() }
            if (search.check(groups) == Outcome.CLASH) {
                val blocking = search.smallestBlockingSet(groups)
                val keys = blocking.map { offered[it].second }
                problems += Problem(
                    id = "clash-${forTerm.id}",
                    courseID = null,
                    course = null,
                    kind = Kind.TimeClash,
                    text = clashText(keys, offered, sections, search),
                )
                for (index in blocking) toMove += offered[index].first
            }
        }

        val load = coopLoadProblem(forTerm)
        if (load != null) {
            problems += load.first
            for (id in load.second) if (id !in toMove) toMove += id
        }

        return TermReport(forTerm.id, forTerm.name, problems, toMove)
    }

    /**
     * Names the course that has to move and the one it cannot sit beside. The blocking set is
     * the smallest set to remove, so a pair of courses that overlap in every section is a set
     * of one: the partner is the course that stays, not the second member of that set.
     */
    private fun clashText(
        blocking: List<CourseKey>,
        offered: List<Pair<String, CourseKey>>,
        sections: TermSections,
        search: SectionSearch,
    ): String {
        fun sectionsConflict(a: CourseKey, b: CourseKey): Boolean =
            search.check(listOf(sections.byCourse.getValue(a), sections.byCourse.getValue(b))) == Outcome.CLASH

        if (blocking.size == 1) {
            val course = blocking.first()
            val partners = offered.map { it.second }.filter { it != course && sectionsConflict(it, course) }
            val line = overlapLine(course.description, partners.map { it.description })
            if (line != null) return line
        }
        val names = blocking.map { it.description }
        val last = names.lastOrNull() ?: return "No conflict-free schedule"
        if (names.size == 1) return "No conflict-free schedule for $last"
        if (names.size == 2 && sectionsConflict(blocking[0], blocking[1])) {
            return "No conflict-free schedule: ${names[0]} overlaps ${names[1]}"
        }
        return "No conflict-free schedule for ${names.dropLast(1).joinToString(", ")} and $last"
    }

    private fun overlapLine(course: String, partners: List<String>): String? = when (partners.size) {
        0 -> null
        1 -> "No conflict-free schedule: $course overlaps ${partners[0]}"
        2 -> "No conflict-free schedule: $course overlaps ${partners[0]} and ${partners[1]}"
        else -> "No conflict-free schedule: $course overlaps ${partners.dropLast(1).joinToString(", ")} and ${partners[partners.size - 1]}"
    }

    /**
     * Classes beside the co-op, when they exceed the load a co-op term can take. The courses
     * past the cap (later rows first) are the ones to move; the co-op itself stays.
     */
    private fun coopLoadProblem(term: DegreePlanTerm): Pair<Problem, List<String>>? {
        val classes = term.courses.filter { !DegreePlanLoad.isCoop(it) }
        val academic = classes.sumOf { it.credits }
        if (!DegreePlanLoad.isCoopTerm(term) || academic <= DegreePlanLoad.coopClassCredits) return null
        var kept = 0.0
        val move = ArrayList<String>()
        for (course in classes) {
            if (kept + course.credits <= DegreePlanLoad.coopClassCredits) {
                kept += course.credits
            } else {
                move += course.id
            }
        }
        val credits = DegreePlanText.credits(academic)
        val cap = DegreePlanText.credits(DegreePlanLoad.coopClassCredits)
        val problem = Problem(
            id = "coop-${term.id}",
            courseID = null,
            course = null,
            kind = Kind.CoopLoad,
            text = "${term.name} is a co-op term with $credits of classes. A co-op term can take $cap besides the co-op.",
        )
        return problem to move
    }
}

/**
 * Credit limits the planner keeps while it moves courses around. A semester stays at or under
 * [maxCreditsPerTerm] (the same cap single-course suggestions use). A co-op term keeps the
 * co-op and at most [coopClassCredits] of other classes, which is one ordinary course.
 */
object DegreePlanLoad {
    const val maxCreditsPerTerm: Double = 20.0
    const val coopClassCredits: Double = 4.0

    private val coopTitle = Regex("co-?op\\s+(?:work\\s+)?experience|cooperative\\s+education", RegexOption.IGNORE_CASE)

    fun isCoop(course: DegreePlanCourse): Boolean {
        if (course.key?.subject == "COOP") return true
        return coopTitle.containsMatchIn(course.title)
    }

    fun isCoopTerm(term: DegreePlanTerm): Boolean = term.courses.any { isCoop(it) }

    fun classCredits(term: DegreePlanTerm): Double = term.courses.filter { !isCoop(it) }.sumOf { it.credits }
}
