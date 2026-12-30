// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import java.util.Locale
import java.util.UUID

/** Edits a degree plan and returns the updated copy. */
object DegreePlanEditing {
    fun removePlannedCourse(courseId: String, plan: DegreePlan): DegreePlan =
        plan.copy(terms = plan.terms.map { term -> term.copy(courses = term.courses.filter { it.id != courseId }) })

    fun add(course: DegreePlanCourse, termId: String, plan: DegreePlan): DegreePlan {
        if (!plan.admits(course)) return plan
        val index = plan.terms.indexOfFirst { it.id == termId }
        if (index < 0) return plan
        val terms = plan.terms.toMutableList()
        terms[index] = terms[index].copy(courses = terms[index].courses + course)
        return plan.copy(terms = terms)
    }

    fun replacePlannedCourse(courseId: String, replacement: DegreePlanCourse, plan: DegreePlan): DegreePlan {
        val terms = plan.terms.map { term ->
            val position = term.courses.indexOfFirst { it.id == courseId }
            if (position < 0) term
            else term.copy(courses = term.courses.toMutableList().also { it[position] = replacement })
        }
        return plan.copy(terms = terms)
    }

    /** Moves a planned course to [position] in a semester (0 is the top). */
    fun move(courseId: String, termId: String, position: Int, plan: DegreePlan): DegreePlan {
        val destination = plan.terms.indexOfFirst { it.id == termId }
        if (destination < 0) return plan
        var index = position
        val current = plan.terms[destination].courses.indexOfFirst { it.id == courseId }
        if (current >= 0 && current < position) index -= 1
        val taken = takePlanned(courseId, plan) ?: return plan
        val terms = taken.plan.terms.toMutableList()
        val courses = terms[destination].courses.toMutableList()
        courses.add(index.coerceIn(0, courses.size), taken.course)
        terms[destination] = terms[destination].copy(courses = courses)
        return taken.plan.copy(terms = terms)
    }

    fun uniqueName(base: String, existing: List<String>): String {
        val taken = existing.map { it.trim().lowercase(Locale.US) }.toSet()
        val wanted = base.trim()
        if (wanted.lowercase(Locale.US) !in taken) return wanted
        var number = 2
        while ("$wanted $number".lowercase(Locale.US) in taken) number++
        return "$wanted $number"
    }

    fun scheduleName(semester: DegreePlanTerm, existing: List<String>): String =
        uniqueName("${semester.name} plan", existing)

    /** Points substitutions that name a row at that row's copy. [courseIds] maps old ids to new ones. */
    fun remapped(substitutions: List<RequirementSubstitution>, courseIds: Map<String, String>): List<RequirementSubstitution> =
        substitutions.map { substitution ->
            val change = substitution.change as? SubstitutionChange.CountCourse ?: return@map substitution
            val copied = change.rowId?.let { courseIds[it] } ?: return@map substitution
            substitution.copy(change = change.copy(rowId = copied))
        }

    /** The same semesters and courses under new ids, with row substitutions following their rows. */
    internal fun withFreshIds(plan: DegreePlan): DegreePlan {
        val courseIds = HashMap<String, String>()
        fun fresh(course: DegreePlanCourse): DegreePlanCourse {
            val id = UUID.randomUUID().toString()
            courseIds[course.id] = id
            return course.copy(id = id)
        }
        val completed = plan.completed.map(::fresh)
        val terms = plan.terms.map { term ->
            term.copy(id = UUID.randomUUID().toString(), courses = term.courses.map(::fresh))
        }
        return plan.copy(completed = completed, terms = terms, substitutions = remapped(plan.substitutions, courseIds))
    }

    /** Clears the student name and ID, and the imported file's name, which can contain either one. */
    fun removeStudentInfo(plan: DegreePlan): DegreePlan =
        plan.copy(studentName = null, studentID = null, importedFrom = null)

    /**
     * A copy with fresh identifiers, named "<name> copy" (numbered when that name is taken).
     * Student details stay only on the plan they were saved with.
     */
    fun duplicate(plan: DegreePlan, existingNames: List<String>): DegreePlan {
        val now = System.currentTimeMillis()
        return removeStudentInfo(withFreshIds(plan)).copy(
            id = UUID.randomUUID().toString(),
            name = uniqueName("${plan.name} copy", existingNames),
            isPrimary = false,
            printedAt = null,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun takePlanned(courseId: String, plan: DegreePlan): Taken? {
        for (index in plan.terms.indices) {
            val position = plan.terms[index].courses.indexOfFirst { it.id == courseId }
            if (position < 0) continue
            val course = plan.terms[index].courses[position]
            val terms = plan.terms.toMutableList()
            terms[index] = terms[index].copy(courses = terms[index].courses.filterIndexed { i, _ -> i != position })
            return Taken(course, plan.copy(terms = terms))
        }
        return null
    }

    private data class Taken(val course: DegreePlanCourse, val plan: DegreePlan)
}
