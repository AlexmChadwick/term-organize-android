// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.TermCatalog
import app.termorganize.core.model.VariableCredits
import app.termorganize.logic.search.CatalogIndex

/** A plan-wide selection identifies a section only if this row has no siblings. */
internal fun SchedulePlan.creditSection(row: PlanCourse, index: CatalogIndex?): CourseSection? {
    if (index == null || index.term.code != termCode) return null
    return creditSection(row, index::section)
}

/** The same section, found with a lookup that already belongs to this plan's term. */
private fun SchedulePlan.creditSection(row: PlanCourse, section: (String) -> CourseSection?): CourseSection? {
    val pin = row.manualCRN
    if (pin != null) return section(pin)?.takeIf { it.courseKey == row.key }
    if (selectedCRNs.isEmpty() || courses.count { it.key == row.key } != 1) return null
    return selectedCRNs.asSequence().mapNotNull(section).singleOrNull { it.courseKey == row.key }
}

/** A generated selection prefers its section but can claim an unpinned row. A manual pin is strict. */
internal fun PlanCourse.matchingCRNs(section: CourseSection?): List<String?> {
    val pin = manualCRN
    return if (pin == null && section != null) listOf(section.crn, null) else listOf(pin)
}

/** A section replaces a zero default that it excludes. A zero outside the old range records an attempt. */
internal fun PlanCourse.sectionChoice(section: CourseSection?): VariableCredits.Seed? =
    VariableCredits.sectionChoice(section, credits, keepZero = zeroIsExplicit)

/** Keeps a chosen zero chosen when a new range would make it look like a seeded default. */
internal fun DegreePlanCourse.keepingExplicitZero(from: DegreePlanCourse): DegreePlanCourse =
    if (credits == 0.0 && from.zeroIsExplicit && !zeroIsExplicit) copy(explicitZero = true) else this

/**
 * The range a degree row can be edited in, or null when its hours are fixed or not known.
 * A pinned section's own limits come first, then those of the generated section on the paired
 * row in [schedules]. The course's range applies when the section lists none.
 */
internal fun DegreePlan.creditRange(
    row: DegreePlanCourse, index: CatalogIndex?, schedules: List<SchedulePlan> = emptyList(),
): Pair<Double, Double>? {
    val pin = row.manualCRN
    // A CRN means nothing in another term's catalog.
    val open = index?.takeIf { catalog ->
        pin == null || terms.any { term ->
            term.degreePlanBannerCode == catalog.term.code && term.courses.any { it.id == row.id }
        }
    }
    val section = if (pin != null) {
        open?.section(pin)?.takeIf { it.courseKey == row.key }
    } else {
        terms.firstNotNullOfOrNull { term ->
            open?.takeIf { it.term.code == term.degreePlanBannerCode }
                ?.let { CreditSync.generatedSection(schedules, term, row.id, it::section) }
        }?.second
    }
    val choice = VariableCredits.sectionChoice(section, row.credits)
    val listed = row.key?.let { open?.course(it) }?.takeIf { it.isVariableCredit }
    val low = if (choice != null) choice.low else row.creditLow ?: listed?.minCredits
    val high = if (choice != null) choice.high else row.creditHigh ?: listed?.maxCredits
    return if (low != null && high != null && VariableCredits.isVariable(low, high)) low to high else null
}

/**
 * Chosen credits move with the matching row. A catalog refresh clamps a choice into the
 * new range. An explicit zero stays zero and never lines up with a credited row.
 */
object CreditSync {
    /** [catalogIndex] returns the catalog of a Banner term, or null when it is not loaded. */
    fun setDegreeCredits(
        data: UserData, planId: String, courseId: String, credits: Double,
        catalogIndex: (String) -> CatalogIndex? = { null },
    ): UserData {
        val degree = data.degreePlans.firstOrNull { it.id == planId } ?: return data
        var touched: Pair<DegreePlanTerm, DegreePlanCourse>? = null
        val updated = degree.copy(
            completed = degree.completed.map { if (it.id == courseId) it.with(chosen(it.hours, credits)) else it },
            terms = degree.terms.map { term ->
                val index = term.courses.indexOfFirst { it.id == courseId }
                if (index < 0) return@map term
                val row = term.courses[index]
                val code = term.degreePlanBannerCode
                val generated = catalogIndex(code)?.takeIf { it.term.code == code }
                    ?.let { generatedSection(data.plans, term, courseId, it::section) }?.second
                val next = row.with(row.limits(term, catalogIndex, credits, generated) ?: chosen(row.hours, credits))
                touched = term to next
                term.copy(courses = term.courses.toMutableList().also { it[index] = next })
            },
        )
        val plans = touched?.let { (before, row) -> pushDegreeRow(data.plans, before, row, catalogIndex) } ?: data.plans
        return data.copy(
            degreePlans = data.degreePlans.map { if (it.id == planId) updated else it },
            plans = plans,
        )
    }

    /** [catalogIndex] returns the catalog of a Banner term, or null when it is not loaded. */
    fun setScheduleCredits(
        data: UserData, planId: String, index: Int, credits: Double,
        catalogIndex: (String) -> CatalogIndex? = { null },
    ): UserData {
        val schedule = data.plans.firstOrNull { it.id == planId } ?: return data
        val row = schedule.courses.getOrNull(index) ?: return data
        val next = row.with(schedule.limits(row, catalogIndex, credits) ?: chosen(row.hours, credits))
        val updated = schedule.copy(courses = schedule.courses.toMutableList().also { it[index] = next })
        return data.copy(
            plans = data.plans.map { if (it.id == planId) updated else it },
            degreePlans = data.degreePlans.map { applyScheduleRow(it, schedule, index, next, catalogIndex) },
        )
    }

    /** Gives every row of a schedule the limits of its own section, or of its course when the section lists none. */
    fun withSectionLimits(plan: SchedulePlan, index: CatalogIndex?): SchedulePlan {
        if (index == null || index.term.code != plan.termCode) return plan
        return clampPlan(plan, index::course, index::section)
    }

    /**
     * Applies a change of sections to a schedule and gives its rows the new limits. Rows are paired
     * as they stood before the change. Each paired unpinned degree row keeps its own hours inside the
     * new limits, and a chosen zero stays.
     */
    fun changeSections(
        data: UserData, planId: String, index: CatalogIndex?, change: (SchedulePlan) -> SchedulePlan,
    ): UserData {
        val before = data.plans.firstOrNull { it.id == planId } ?: return data
        val after = withSectionLimits(change(before), index)
        val plans = data.plans.map { if (it.id == planId) after else it }
        if (index == null || index.term.code != before.termCode) return data.copy(plans = plans)
        val degrees = data.degreePlans.map { followSections(it, data.plans, before, after, index) }
        return data.copy(plans = plans, degreePlans = degrees)
    }

    /** [plans], [before] and [after] differ only in sections, so the schedule rows keep their positions. */
    private fun followSections(
        degree: DegreePlan, plans: List<SchedulePlan>, before: SchedulePlan, after: SchedulePlan, index: CatalogIndex,
    ): DegreePlan {
        val termIndex = degree.terms.indexOfFirst { it.degreePlanBannerCode == before.termCode }
        if (termIndex < 0) return degree
        val term = degree.terms[termIndex]
        // A row keeps the limits of a schedule that comes before this one, primary first.
        val taken = inTermOrder(plans, before.termCode).takeWhile { it.id != before.id }
            .flatMap { sectionPairs(it, term.courses, index::section) }
            .map { it.second }.toSet()
        val courses = term.courses.toMutableList()
        for ((from, to) in sectionPairs(before, term.courses, index::section)) {
            if (to in taken || courses[to].manualCRN != null) continue
            val section = after.creditSection(after.courses[from], index)
            if (before.creditSection(before.courses[from], index)?.crn == section?.crn) continue
            courses[to] = courses[to].movedTo(section, before.courses[from], index)
        }
        if (courses == term.courses) return degree
        val terms = degree.terms.toMutableList()
        terms[termIndex] = term.copy(courses = courses)
        return degree.copy(terms = terms)
    }

    /**
     * Applies a change to which schedules exist or which one is primary. A degree row that is now
     * supplied by a different section keeps its own hours inside that section's limits.
     */
    fun changeSchedules(
        data: UserData, index: CatalogIndex?, change: (List<SchedulePlan>) -> List<SchedulePlan>,
    ): UserData {
        val plans = change(data.plans)
        if (index == null) return data.copy(plans = plans)
        val degrees = data.degreePlans.map { degree ->
            val terms = degree.terms.map { term ->
                if (term.degreePlanBannerCode != index.term.code) return@map term
                val before = suppliers(data.plans, term, index::section)
                val after = suppliers(plans, term, index::section)
                val courses = term.courses.mapIndexed { at, row ->
                    val next = after[at]
                    if (row.manualCRN != null || before[at]?.section?.crn == next?.section?.crn) row
                    else row.movedTo(next?.section, next?.row, index)
                }
                if (courses == term.courses) term else term.copy(courses = courses)
            }
            if (terms == degree.terms) degree else degree.copy(terms = terms)
        }
        return data.copy(plans = plans, degreePlans = degrees)
    }

    /** The row's own hours inside the limits of [section], or of its course when the section lists none. */
    private fun DegreePlanCourse.movedTo(
        section: CourseSection?, source: PlanCourse?, index: CatalogIndex,
    ): DegreePlanCourse {
        val keepZero = zeroIsExplicit || source?.zeroIsExplicit == true
        val choice = VariableCredits.sectionChoice(section, credits, keepZero)
        val next = if (choice != null) {
            copy(credits = choice.credits, creditLow = choice.low, creditHigh = choice.high)
        } else {
            clampDegree(this, key?.let(index::course))
        }
        return next.keepingExplicitZero(this)
    }

    private fun inTermOrder(plans: List<SchedulePlan>, termCode: String): List<SchedulePlan> =
        plans.filter { it.termCode == termCode }.sortedByDescending { it.isPrimary }

    /** The schedule row paired with a degree row, and its section when one is known. */
    private data class Supplier(val row: PlanCourse, val section: CourseSection?)

    /** The supplier of each paired degree row, by position. The primary schedule wins when several match. */
    private fun suppliers(
        plans: List<SchedulePlan>, term: DegreePlanTerm, section: (String) -> CourseSection?,
    ): Map<Int, Supplier> {
        val found = HashMap<Int, Supplier>()
        for (plan in inTermOrder(plans, term.degreePlanBannerCode)) {
            for ((from, to) in sectionPairs(plan, term.courses, section)) {
                if (to !in found) found[to] = Supplier(plan.courses[from], plan.creditSection(plan.courses[from], section))
            }
        }
        return found
    }

    /**
     * [aligned], then each unpaired pinned schedule row takes a free unpinned degree row of its course,
     * so clearing a section chosen by hand still reaches the row that took its hours.
     */
    private fun sectionPairs(
        schedule: SchedulePlan, degree: List<DegreePlanCourse>, section: (String) -> CourseSection?,
    ): List<Pair<Int, Int>> {
        val pairs = aligned(schedule, degree, section).toMutableList()
        for ((scheduleIndex, row) in schedule.courses.withIndex()) {
            if (row.manualCRN == null || pairs.any { it.first == scheduleIndex }) continue
            val degreeIndex = degree.indices.firstOrNull { i ->
                pairs.none { it.second == i } && degree[i].key == row.key && degree[i].manualCRN == null &&
                    (degree[i].credits == 0.0) == (row.credits == 0.0)
            } ?: continue
            pairs += scheduleIndex to degreeIndex
        }
        return pairs
    }

    /**
     * Fills a missing choice with the Banner default and clamps a saved choice into the catalog range.
     * Returns the same instance when nothing changes.
     */
    fun clampSaved(data: UserData, catalog: TermCatalog): UserData {
        val byKey = catalog.courses.associateBy { it.key }
        val byCRN by lazy { catalog.sections.associateBy { it.crn } }
        var plansChanged = false
        val plans = data.plans.map { plan ->
            if (plan.termCode != catalog.term.code) return@map plan
            val next = clampPlan(plan, { byKey[it] }, { byCRN[it] })
            if (next !== plan) plansChanged = true
            next
        }
        var degreesChanged = false
        val degrees = data.degreePlans.map { degree ->
            var changed = false
            val terms = degree.terms.map termLoop@{ term ->
                // A CRN belongs to one Banner term, even when two summer sessions overlap.
                if (term.degreePlanBannerCode != catalog.term.code) return@termLoop term
                var termChanged = false
                val courses = term.courses.map { row ->
                    val pinned = row.manualCRN?.let { byCRN[it] }?.takeIf { it.courseKey == row.key }
                    // Pairs against the saved schedules, as they stood before this refresh.
                    val generated = generatedSection(data.plans, term, row.id) { byCRN[it] }
                    val keepZero = generated == null || row.zeroIsExplicit || generated.first.zeroIsExplicit
                    val choice = VariableCredits.sectionChoice(pinned ?: generated?.second, row.credits, keepZero)
                    val next = if (choice != null) {
                        row.copy(credits = choice.credits, creditLow = choice.low, creditHigh = choice.high)
                    } else {
                        clampDegree(row, row.key?.let { byKey[it] })
                    }.keepingExplicitZero(row)
                    if (next != row) termChanged = true
                    next
                }
                if (!termChanged) term else {
                    changed = true
                    term.copy(courses = courses)
                }
            }
            if (!changed) degree else {
                degreesChanged = true
                degree.copy(terms = terms)
            }
        }
        if (!plansChanged && !degreesChanged) return data
        return data.copy(plans = plans, degreePlans = degrees)
    }

    private fun clampPlan(
        plan: SchedulePlan, course: (CourseKey) -> Course?, section: (String) -> CourseSection?,
    ): SchedulePlan {
        val courses = plan.courses.map { clampSchedule(it, course(it.key), plan.creditSection(it, section)) }
        return if (courses == plan.courses) plan else plan.copy(courses = courses)
    }

    private fun pushDegreeRow(
        plans: List<SchedulePlan>, term: DegreePlanTerm, source: DegreePlanCourse, catalogIndex: (String) -> CatalogIndex?,
    ): List<SchedulePlan> {
        val code = term.degreePlanBannerCode
        val degreeIndex = term.courses.indexOfFirst { it.id == source.id }
        return plans.map { plan ->
            if (plan.termCode != code) return@map plan
            val index = aligned(plan, term.courses, lookup(catalogIndex, code)).firstOrNull { it.second == degreeIndex }?.first
                ?: return@map plan
            val row = plan.courses[index]
            val limits = plan.limits(row, catalogIndex, source.credits)
            val next = row.with(limits ?: mirrored(row.hours, source.hours, source.credits, row.manualCRN != null))
            plan.copy(courses = plan.courses.toMutableList().also { it[index] = next })
        }
    }

    private fun applyScheduleRow(
        degree: DegreePlan, schedule: SchedulePlan, scheduleIndex: Int, source: PlanCourse,
        catalogIndex: (String) -> CatalogIndex?,
    ): DegreePlan {
        val termIndex = degree.terms.indexOfFirst { it.degreePlanBannerCode == schedule.termCode }
        if (termIndex < 0) return degree
        val term = degree.terms[termIndex]
        val section = lookup(catalogIndex, schedule.termCode)
        val index = aligned(schedule, term.courses, section).firstOrNull { it.first == scheduleIndex }?.second
            ?: return degree
        val credits = source.credits ?: return degree
        val row = term.courses[index]
        val generated = section?.takeIf { row.manualCRN == null }?.let { schedule.creditSection(source, it) }
        val limits = row.limits(term, catalogIndex, credits, generated)
        val next = row.with(limits ?: mirrored(row.hours, source.hours, credits, row.manualCRN != null))
        val terms = degree.terms.toMutableList()
        terms[termIndex] = term.copy(courses = term.courses.toMutableList().also { it[index] = next })
        return degree.copy(terms = terms)
    }

    /** Section lookup in the catalog of a Banner term, or null when that catalog is not loaded. */
    private fun lookup(catalogIndex: (String) -> CatalogIndex?, code: String): ((String) -> CourseSection?)? =
        catalogIndex(code)?.takeIf { it.term.code == code }?.let { it::section }

    /**
     * The schedule row and generated section that supply limits to an unpinned degree row, without
     * pinning it. [section] looks up the term's catalog. The primary schedule wins when several match,
     * and null is returned when the row that wins is pinned.
     */
    internal fun generatedSection(
        plans: List<SchedulePlan>, term: DegreePlanTerm, courseId: String, section: (String) -> CourseSection?,
    ): Pair<PlanCourse, CourseSection>? {
        val at = term.courses.indexOfFirst { it.id == courseId }
        if (at < 0 || term.courses[at].manualCRN != null) return null
        val supplier = suppliers(plans, term, section)[at]?.takeIf { it.row.manualCRN == null } ?: return null
        return supplier.section?.let { supplier.row to it }
    }

    /** Pairs rows as they stood before an edit, so changing a row to or from zero still reaches its partner. */
    private fun aligned(
        schedule: SchedulePlan, degree: List<DegreePlanCourse>, section: ((String) -> CourseSection?)?,
    ): List<Pair<Int, Int>> {
        val used = HashSet<Int>()
        val pairs = mutableListOf<Pair<Int, Int>>()
        for ((scheduleIndex, row) in schedule.courses.withIndex()) {
            val crns = row.matchingCRNs(section?.let { schedule.creditSection(row, it) })
            val degreeIndex = crns.firstNotNullOfOrNull { crn ->
                degree.indices.firstOrNull { i ->
                    i !in used && degree[i].key == row.key && degree[i].manualCRN == crn &&
                        (degree[i].credits == 0.0) == (row.credits == 0.0)
                }
            } ?: continue
            used += degreeIndex
            pairs += scheduleIndex to degreeIndex
        }
        return pairs
    }

    /** A row's saved hours and range, whichever kind of row holds them. */
    private data class Hours(val credits: Double?, val low: Double?, val high: Double?) {
        val isVariable: Boolean get() = VariableCredits.isVariable(low, high)
    }

    private val PlanCourse.hours get() = Hours(credits, creditLow, creditHigh)
    private val DegreePlanCourse.hours get() = Hours(credits, creditLow, creditHigh)

    private fun PlanCourse.with(hours: Hours) =
        copy(credits = hours.credits, creditLow = hours.low, creditHigh = hours.high, explicitZero = hours.credits == 0.0)

    private fun DegreePlanCourse.with(hours: Hours) =
        copy(
            credits = hours.credits ?: credits, creditLow = hours.low, creditHigh = hours.high,
            explicitZero = (hours.credits ?: credits) == 0.0,
        )

    /** [credits] inside the limits the catalog lists for a row. Null when the catalog does not settle it. */
    private fun listed(section: CourseSection?, course: Course?, credits: Double): Hours? {
        val seed = VariableCredits.sectionChoice(section, credits)
            ?: course?.takeIf { it.isVariableCredit }?.let { VariableCredits.seedChosen(it, credits) }
        return seed?.let { Hours(it.credits, it.low, it.high) }
    }

    private fun SchedulePlan.limits(row: PlanCourse, catalogIndex: (String) -> CatalogIndex?, credits: Double): Hours? {
        val index = catalogIndex(termCode)?.takeIf { it.term.code == termCode }
        return listed(creditSection(row, index), index?.course(row.key), credits)
    }

    private fun DegreePlanCourse.limits(
        term: DegreePlanTerm, catalogIndex: (String) -> CatalogIndex?, credits: Double, generated: CourseSection?,
    ): Hours? {
        val code = term.degreePlanBannerCode
        val index = catalogIndex(code)?.takeIf { it.term.code == code }
        val section = manualCRN?.let { index?.section(it) }?.takeIf { it.courseKey == key } ?: generated
        return listed(section, key?.let { index?.course(it) }, credits)
    }

    /** [credits] inside the range the row already has. */
    private fun chosen(row: Hours, credits: Double): Hours {
        val (_, low, high) = row
        if (low == null || high == null || !row.isVariable) return row.copy(credits = credits)
        return row.copy(credits = VariableCredits.keepingZero(credits, low, high))
    }

    /** Hours for the partner of an edited row when its term's catalog is not loaded. */
    private fun mirrored(row: Hours, source: Hours, credits: Double, isPinned: Boolean): Hours = when {
        row.isVariable -> chosen(row, credits)
        // A pinned row without a range may be a fixed section, so it never takes a range from its partner.
        isPinned && row.credits != null -> if (credits == 0.0 || row.credits == 0.0) row.copy(credits = credits) else row
        else -> chosen(source, credits)
    }

    /** Limits for a schedule row. A fixed course with no saved choice stays without one. */
    internal fun clampSchedule(row: PlanCourse, course: Course?, section: CourseSection?): PlanCourse {
        val choice = row.sectionChoice(section)
        if (choice != null) {
            val isFixed = choice.low == null && course?.isVariableCredit != true
            if (isFixed && row.credits == null && !row.isVariableCredit) return row
            return row.copy(credits = choice.credits, creditLow = choice.low, creditHigh = choice.high)
        }
        if (course == null || !course.isVariableCredit) {
            if (course != null && row.isVariableCredit) {
                return row.copy(credits = if (row.credits == 0.0) 0.0 else course.minCredits, creditLow = null, creditHigh = null)
            }
            return row
        }
        val (low, high) = VariableCredits.ordered(course.minCredits, course.maxCredits)
        val chosen = row.credits?.let { VariableCredits.keepingZero(it, low, high) }
            ?: VariableCredits.defaultChosen(course.creditHours, low, high)
        return row.copy(credits = chosen, creditLow = low, creditHigh = high)
    }

    private fun clampDegree(row: DegreePlanCourse, course: Course?): DegreePlanCourse {
        if (course == null || !course.isVariableCredit) {
            if (course != null && row.isVariableCredit) {
                return row.copy(credits = if (row.credits == 0.0) 0.0 else course.minCredits, creditLow = null, creditHigh = null)
            }
            return row
        }
        val (low, high) = VariableCredits.ordered(course.minCredits, course.maxCredits)
        val chosen = VariableCredits.keepingZero(row.credits, low, high)
        val next = row.copy(credits = chosen, creditLow = low, creditHigh = high)
        return if (next == row) row else next
    }
}
