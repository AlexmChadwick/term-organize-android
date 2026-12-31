// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.logic.degree.AddCourseSearch
import app.termorganize.logic.search.CourseStats
import app.termorganize.logic.search.SearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers merge ordering and code parsing from Swift's `AddCourseSearchTests`. */
class AddCourseSearchTests {
    private fun result(subject: String, number: String, title: String, score: Double) = SearchResult(
        course = Course(subject, number, title, minCredits = 4.0, maxCredits = 4.0, detailsLoaded = true),
        stats = CourseStats(),
        score = score,
    )

    @Test fun mergeKeepsTheNewestCopy() {
        val newer = listOf(result("CS", "3000", "New", 1.0))
        val older = listOf(result("CS", "3000", "Old", 5.0), result("CS", "3520", "PL", 1.0))
        val merged = AddCourseSearch.merge(listOf(newer, older))
        assertEquals(2, merged.size)
        assertEquals("New", merged.first { it.course.number == "3000" }.course.title)
        assertTrue(merged.any { it.course.number == "3520" })
    }

    @Test fun mergeOrdersByScoreThenNewestCatalog() {
        val newer = listOf(result("CS", "1000", "A", 2.0))
        val older = listOf(result("CS", "2000", "B", 2.0), result("CS", "3000", "C", 9.0))
        val merged = AddCourseSearch.merge(listOf(newer, older))
        assertEquals(listOf("3000", "1000", "2000"), merged.map { it.course.number })
    }

    @Test fun mergeOfNothingIsEmpty() {
        assertTrue(AddCourseSearch.merge(emptyList()).isEmpty())
        assertTrue(AddCourseSearch.merge(listOf(emptyList(), emptyList())).isEmpty())
    }

    @Test fun codeParsesWithOrWithoutSpace() {
        assertEquals(CourseKey("CS", "3520"), AddCourseSearch.codeKey("CS 3520"))
        assertEquals(CourseKey("CS", "3520"), AddCourseSearch.codeKey("  cs3520 "))
        assertEquals(CourseKey("CS", "3520"), AddCourseSearch.codeKey("cs-3520"))
    }

    @Test fun codeRejectsTitlesAndNonNumericNumbers() {
        assertNull(AddCourseSearch.codeKey(""))
        assertNull(AddCourseSearch.codeKey("algorithms"))
        assertNull(AddCourseSearch.codeKey("CS"))
        assertNull(AddCourseSearch.codeKey("CS 35X0"))
        assertNull(AddCourseSearch.codeKey("CS ABC"))
        assertNull(AddCourseSearch.codeKey("data structures"))
    }
}
