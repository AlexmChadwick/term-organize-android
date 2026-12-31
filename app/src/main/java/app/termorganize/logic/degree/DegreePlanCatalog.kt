// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseEquivalences
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Term
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.SearchEngine
import app.termorganize.logic.search.SearchQuery
import app.termorganize.logic.search.SearchResult

/** The result of searching the catalogs for a course to add to a semester. */
data class AddCourseResults(
    val results: List<SearchResult> = emptyList(),
    /** True when the semester's own catalog is not on the device and every loaded catalog was searched. */
    val isMerged: Boolean = false,
)

/**
 * What the degree plan screens read from the catalogs: every Northeastern catalog on the device
 * (newest first) plus Banner's term list. Ported from Swift's `DegreePlanCatalogSnapshot`.
 */
data class DegreePlanCatalogSnapshot(
    val indexes: List<CatalogIndex> = emptyList(),
    val terms: List<Term> = emptyList(),
    val selectedTermCode: String? = null,
) {
    /** The newest index on hand, used for titles and prerequisite checks. */
    val reference: CatalogIndex? get() = indexes.firstOrNull()

    val hasData: Boolean get() = indexes.isNotEmpty()

    fun indexForTermCode(code: String): CatalogIndex? = indexes.firstOrNull { it.term.code == code }

    /**
     * The newest loaded index that lists the course with its details (courses synced without
     * details have none), else the newest that lists it at all.
     */
    fun indexContaining(key: CourseKey): CatalogIndex? =
        indexes.firstOrNull { it.course(key)?.detailsLoaded == true }
            ?: indexes.firstOrNull { it.course(key) != null }

    fun course(key: CourseKey): Course? {
        for (index in indexes) {
            index.course(key)?.let { return it }
        }
        return null
    }

    /**
     * The Northeastern term on Banner that is this semester, if it has been posted. Summer
     * sessions also match the combined summer term; the exact season wins.
     */
    fun bannerTermFor(semester: DegreePlanTerm): Term? {
        val matches = terms.filter { it.college == Term.College.NEU && semester.matches(it) }
        return matches.firstOrNull { PlanSeason.fromTerm(it.season) == semester.season } ?: matches.firstOrNull()
    }

    /** The loaded catalog of the semester's own Banner term, if it is on the device. */
    fun indexForSemester(semester: DegreePlanTerm): CatalogIndex? =
        bannerTermFor(semester)?.let { indexForTermCode(it.code) }

    /**
     * Searches for courses to add to a semester: its own term's catalog when loaded, else every
     * loaded catalog merged, newest first. [AddCourseResults.isMerged] is true for the second case.
     */
    fun searchForAdding(query: SearchQuery, semester: DegreePlanTerm): AddCourseResults {
        val own = indexForSemester(semester)
        val searched = if (own != null) listOf(own) else indexes
        val lists = searched.map { SearchEngine.search(query, it).results }
        return if (own != null) {
            AddCourseResults(lists.firstOrNull().orEmpty(), isMerged = false)
        } else {
            AddCourseResults(AddCourseSearch.merge(lists), isMerged = true)
        }
    }
}

/**
 * Warns when the plan would not have a course's prerequisites done before this semester,
 * counting courses equivalent to the ones it names. Null when the course's details are not
 * loaded or the check passes.
 */
fun missingPrerequisite(
    course: Course,
    plan: DegreePlan,
    term: DegreePlanTerm,
    equivalences: CourseEquivalences,
    offeredForZero: (CourseKey) -> Boolean = { false },
): DegreePlanAnalysis.PrerequisiteStatus? {
    if (!course.detailsLoaded) return null
    val position = plan.terms.indexOfFirst { it.id == term.id }
    if (position < 0) return null
    val status = DegreePlanAnalysis.status(
        course.prereqs,
        DegreePlanAnalysis.coursesBefore(position, plan, offeredForZero),
        equivalences,
    )
    return if (status.isMissing) status else null
}

/** A non-blocking note when the plan already has this course number. Adding still keeps another copy. */
fun planNote(course: Course, plan: DegreePlan, term: DegreePlanTerm): String? {
    val key = course.key
    if (term.courses.any { it.key == key }) {
        return "Already in ${term.name}. Adding it again keeps both copies."
    }
    val location = if (plan.completed.any { it.key == key }) {
        "Already in your completed courses."
    } else {
        val other = plan.terms.firstOrNull { it.id != term.id && it.courses.any { row -> row.key == key } }
            ?: return null
        "Already planned in ${other.name}."
    }
    val otherRows = plan.terms.asSequence().filter { it.id != term.id }.flatMap { it.courses }
    val copies = (plan.completed.asSequence() + otherRows).filter { it.key == key }
    val repeatNote = if (course.minCredits <= 0 || copies.any { it.credits <= 0 }) {
        "Adding it again keeps both copies."
    } else "Each copy still counts."
    return "$location $repeatNote"
}
