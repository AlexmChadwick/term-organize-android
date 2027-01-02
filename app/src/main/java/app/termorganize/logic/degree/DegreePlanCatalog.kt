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
    /** The semester's index, or the newest readable index for suggestions and prerequisites. */
    val reference: CatalogIndex? = null,
    val isMerged: Boolean = false,
    /** Exact listing for an add by code, separate from the semester's search results. */
    val listedByCode: Course? = null,
)

/** Term metadata and on-demand access to local Northeastern catalogs, newest first. */
class DegreePlanCatalogSnapshot(
    val terms: List<Term> = emptyList(),
    private val localCodes: List<String> = emptyList(),
    private val loadIndex: (String) -> CatalogIndex? = { null },
    private val lookup: (String, CourseKey) -> Course? = { code, key -> loadIndex(code)?.course(key) },
    /** An index that only has to answer a text search; see [CatalogIndex.searchOnly]. */
    private val loadSearchIndex: (String) -> CatalogIndex? = loadIndex,
    /** Throws when the search is no longer wanted. Called before each catalog. */
    private val checkpoint: () -> Unit = {},
) {
    /**
     * The Northeastern term on Banner that is this semester, if it has been posted. Summer
     * sessions also match the combined summer term; the exact season wins.
     */
    fun bannerTermFor(semester: DegreePlanTerm): Term? {
        val matches = terms.filter { it.college == Term.College.NEU && semester.matches(it) }
        return matches.firstOrNull { PlanSeason.fromTerm(it.season) == semester.season } ?: matches.firstOrNull()
    }

    fun indexForSemester(semester: DegreePlanTerm): CatalogIndex? =
        bannerTermFor(semester)?.code?.takeIf { it in localCodes }?.let(loadIndex)

    fun searchForAdding(query: SearchQuery, semester: DegreePlanTerm): AddCourseResults {
        val own = indexForSemester(semester)
        val key = AddCourseSearch.codeKey(query.text)
        if (own != null) {
            if (query.text.isBlank()) return AddCourseResults(reference = own)
            val results = SearchEngine.search(query, own).results
            val listed = if (results.isEmpty() && key != null) {
                own.course(key) ?: localCodes.firstNotNullOfOrNull { code ->
                    checkpoint()
                    if (code == own.term.code) null else lookup(code, key)
                }
            } else null
            return AddCourseResults(results, own, listedByCode = listed)
        }

        // The dialog needs the reference in full. Older catalogs only need to be searched.
        var reference: CatalogIndex? = null
        var listed: Course? = null
        val hits = mutableListOf<List<SearchResult>>()
        for (code in localCodes) {
            checkpoint()
            val index = (if (reference == null) loadIndex(code) else loadSearchIndex(code)) ?: continue
            if (reference == null) reference = index
            if (query.text.isBlank()) break
            if (listed == null && key != null) listed = index.course(key)
            hits.add(SearchEngine.search(query, index).results)
        }
        val merged = AddCourseSearch.merge(hits)
        return AddCourseResults(merged, reference, isMerged = true, listedByCode = listed.takeIf { merged.isEmpty() })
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
