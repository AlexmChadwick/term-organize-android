// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.TermCatalog
import app.termorganize.core.model.VariableCredits
import app.termorganize.logic.search.CatalogIndex

/** A plan-wide selection identifies a section only if this row has no siblings. */
internal fun SchedulePlan.creditSection(row: PlanCourse, index: CatalogIndex?): CourseSection? {
    if (index == null || index.term.code != termCode) return null
    val pin = row.manualCRN
    if (pin != null) return index.section(pin)?.takeIf { it.courseKey == row.key }
    if (selectedCRNs.isEmpty() || courses.count { it.key == row.key } != 1) return null
    return selectedCRNs.asSequence().mapNotNull(index::section).singleOrNull { it.courseKey == row.key }
}

/**
 * Chosen credits move with the matching row. A catalog refresh clamps a saved value into the
 * new range and does not put the default back. A saved zero is an attempt that earned nothing,
 * so it stays zero and never lines up with a credited row for the same course.
 */
object CreditSync {
    fun setDegreeCredits(data: UserData, planId: String, courseId: String, credits: Double): UserData {
        val degree = data.degreePlans.firstOrNull { it.id == planId } ?: return data
        var touched: Pair<DegreePlanTerm, DegreePlanCourse>? = null
        val updated = degree.copy(
            completed = degree.completed.map { if (it.id == courseId) it.withChosen(credits) else it },
            terms = degree.terms.map { term ->
                val index = term.courses.indexOfFirst { it.id == courseId }
                if (index < 0) return@map term
                val courses = term.courses.toMutableList()
                courses[index] = courses[index].withChosen(credits)
                touched = term to courses[index]
                term.copy(courses = courses)
            },
        )
        val plans = touched?.let { (before, row) -> pushDegreeRow(data.plans, before, row) } ?: data.plans
        return data.copy(
            degreePlans = data.degreePlans.map { if (it.id == planId) updated else it },
            plans = plans,
        )
    }

    fun setScheduleCredits(data: UserData, planId: String, index: Int, credits: Double): UserData {
        val schedule = data.plans.firstOrNull { it.id == planId } ?: return data
        if (index !in schedule.courses.indices) return data
        val courses = schedule.courses.toMutableList()
        courses[index] = courses[index].withChosen(credits)
        val updated = schedule.copy(courses = courses)
        return data.copy(
            plans = data.plans.map { if (it.id == planId) updated else it },
            degreePlans = data.degreePlans.map { applyScheduleRow(it, schedule, index, courses[index]) },
        )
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
            var changed = false
            val courses = plan.courses.map { row ->
                val next = clampSchedule(row, byKey[row.key])
                if (next != row) changed = true
                next
            }
            if (!changed) plan else {
                plansChanged = true
                plan.copy(courses = courses)
            }
        }
        var degreesChanged = false
        val degrees = data.degreePlans.map { degree ->
            var changed = false
            val terms = degree.terms.map termLoop@{ term ->
                // A CRN belongs to one Banner term, even when two summer sessions overlap.
                if (term.degreePlanBannerCode != catalog.term.code) return@termLoop term
                var termChanged = false
                val courses = term.courses.map { row ->
                    val section = row.manualCRN?.let { byCRN[it] }?.takeIf { it.courseKey == row.key }
                    val choice = VariableCredits.sectionChoice(section, row.credits)
                    val next = if (choice != null) {
                        row.copy(credits = choice.credits, creditLow = choice.low, creditHigh = choice.high)
                    } else {
                        clampDegree(row, row.key?.let { byKey[it] })
                    }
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

    private fun pushDegreeRow(plans: List<SchedulePlan>, term: DegreePlanTerm, source: DegreePlanCourse): List<SchedulePlan> {
        val code = term.degreePlanBannerCode
        val degreeIndex = term.courses.indexOfFirst { it.id == source.id }
        return plans.map { plan ->
            if (plan.termCode != code) return@map plan
            val index = aligned(plan.courses, term.courses).firstOrNull { it.second == degreeIndex }?.first
                ?: return@map plan
            val courses = plan.courses.toMutableList()
            courses[index] = courses[index].copy(
                credits = source.credits,
                creditLow = source.creditLow,
                creditHigh = source.creditHigh,
            )
            plan.copy(courses = courses)
        }
    }

    private fun applyScheduleRow(
        degree: DegreePlan, schedule: SchedulePlan, scheduleIndex: Int, source: PlanCourse,
    ): DegreePlan {
        val termIndex = degree.terms.indexOfFirst { it.degreePlanBannerCode == schedule.termCode }
        if (termIndex < 0) return degree
        val term = degree.terms[termIndex]
        val index = aligned(schedule.courses, term.courses).firstOrNull { it.first == scheduleIndex }?.second
            ?: return degree
        val chosen = source.credits ?: return degree
        val courses = term.courses.toMutableList()
        val row = courses[index]
        courses[index] = row.copy(
            creditLow = row.creditLow ?: source.creditLow,
            creditHigh = row.creditHigh ?: source.creditHigh,
        ).withChosen(chosen)
        val terms = degree.terms.toMutableList()
        terms[termIndex] = term.copy(courses = courses)
        return degree.copy(terms = terms)
    }

    /** Pairs rows as they stood before an edit, so changing a row to or from zero still reaches its partner. */
    private fun aligned(schedule: List<PlanCourse>, degree: List<DegreePlanCourse>): List<Pair<Int, Int>> {
        val used = HashSet<Int>()
        val pairs = mutableListOf<Pair<Int, Int>>()
        for ((degreeIndex, row) in degree.withIndex()) {
            val key = row.key ?: continue
            val scheduleIndex = schedule.indices.firstOrNull { index ->
                index !in used && schedule[index].key == key && schedule[index].manualCRN == row.manualCRN &&
                    (schedule[index].credits == 0.0) == (row.credits == 0.0)
            } ?: continue
            used += scheduleIndex
            pairs += scheduleIndex to degreeIndex
        }
        return pairs
    }

    private fun DegreePlanCourse.withChosen(credits: Double): DegreePlanCourse {
        val low = creditLow
        val high = creditHigh
        val chosen = if (low != null && high != null && isVariableCredit) VariableCredits.keepingZero(credits, low, high) else credits
        return if (chosen == this.credits) this else copy(credits = chosen)
    }

    private fun PlanCourse.withChosen(credits: Double): PlanCourse {
        val low = creditLow
        val high = creditHigh
        val chosen = if (low != null && high != null && isVariableCredit) VariableCredits.keepingZero(credits, low, high) else credits
        return if (chosen == this.credits) this else copy(credits = chosen)
    }

    private fun clampSchedule(row: PlanCourse, course: Course?): PlanCourse {
        if (course == null || !course.isVariableCredit) {
            if (course != null && row.isVariableCredit) {
                return row.copy(credits = if (row.credits == 0.0) 0.0 else course.minCredits, creditLow = null, creditHigh = null)
            }
            return row
        }
        val (low, high) = VariableCredits.ordered(course.minCredits, course.maxCredits)
        val chosen = row.credits?.let { VariableCredits.keepingZero(it, low, high) }
            ?: VariableCredits.defaultChosen(course.creditHours, low, high)
        val next = row.copy(credits = chosen, creditLow = low, creditHigh = high)
        return if (next == row) row else next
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
