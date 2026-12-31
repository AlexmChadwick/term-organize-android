// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.logic.search.SearchResult

/**
 * Pure helpers behind "Add course" in a degree plan. Ported from Swift's `AddCourseSearch`:
 * search the semester's own catalog, then every loaded catalog, then allow add by code.
 */
object AddCourseSearch {
    /**
     * Merges per-catalog results, given newest catalog first, into one list.
     *
     * A course found in several catalogs appears once, as the newest catalog's copy. The list is
     * ordered by score, with ties kept in catalog order (newest first); the sort is stable, so
     * ties keep their position in the merged list.
     */
    fun merge(resultsNewestFirst: List<List<SearchResult>>): List<SearchResult> {
        val seen = HashSet<CourseKey>()
        val merged = ArrayList<SearchResult>()
        for (results in resultsNewestFirst) {
            for (result in results) {
                if (seen.add(result.course.key)) merged.add(result)
            }
        }
        return merged.sortedByDescending { it.score }
    }

    /**
     * The course code the text names when it can be added by code alone: letters, then a numeric
     * number (`CS 3520`, `cs3520`), else null.
     */
    fun codeKey(from: String): CourseKey? {
        val key = CourseKey.parse(from.trim()) ?: return null
        return if (key.number.all { it.isDigit() }) key else null
    }

    /** A code with no catalog entry defaults to four credits. */
    fun unlisted(key: CourseKey) = Course(key.subject, key.number, key.description, minCredits = 4.0, maxCredits = 4.0)
}
