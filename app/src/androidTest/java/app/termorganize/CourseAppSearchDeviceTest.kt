// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
// Runs against the real Icing library, which only loads on a device or emulator.

package app.termorganize

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.termorganize.core.model.Course
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.CourseAppSearch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CourseAppSearchDeviceTest {
    private fun catalog(term: String, courses: List<Course>) = CatalogIndex.build(
        TermCatalog(
            term = Term(term, "Term $term"),
            subjects = listOf(Subject("CS", "Computer Science"), Subject("CSYE", "Computer Systems Engineering")),
            courses = courses,
        ),
    )

    @Test fun nativeSearchReturnsEveryPageAndKeepsTermsAndSubjectsApart() = runBlocking {
        val indexer = CourseAppSearch.indexer(InstrumentationRegistry.getInstrumentation().targetContext)
        suspend fun open(catalog: CatalogIndex) {
            indexer.begin(catalog)
            assertTrue("AppSearch did not index every course", indexer.index(catalog))
        }
        suspend fun codes(catalog: CatalogIndex, text: String) = indexer.search(catalog, text)?.map { it.code }

        // Test-only term codes, so a real catalog on the device is left alone.
        val many = (1000 until 1450).map { Course("CS", "$it", "Topic", attributes = listOf("NCFQ")) }
        val first = catalog("000001", many + Course("CSYE", "6225", "Cloud Computing"))
        open(first)
        assertEquals(many.map { it.code }.toSet(), codes(first, "Formal & Quantitative Reasoning")?.toSet())
        assertEquals(emptyList<String>(), codes(first, "CS 6225"))
        assertEquals(emptyList<String>(), codes(first, "cloud CS 6225"))
        assertEquals(listOf("CSYE 6225"), codes(first, "cloud"))

        val second = catalog("000002", listOf(Course("CS", "2000", "Robotics")))
        open(second)
        assertEquals(emptyList<String>(), codes(second, "cloud"))
        assertEquals(listOf("CS 2000"), codes(second, "robot"))

        val fewer = catalog("000001", many.take(5))
        open(fewer)
        assertEquals(5, codes(fewer, "FQ")?.size)
        open(catalog("000001", emptyList()))
        open(catalog("000002", emptyList()))
    }
}
