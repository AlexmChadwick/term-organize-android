// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.CourseKey
import app.termorganize.logic.degree.CatalogProgram
import app.termorganize.logic.degree.CatalogYear
import app.termorganize.logic.degree.DegreeAudit
import app.termorganize.logic.degree.DegreeCourseAttributes
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.ProgramCatalogParser
import app.termorganize.logic.schedule.ScheduleCourseInput
import app.termorganize.logic.schedule.ScheduleFilters
import app.termorganize.logic.schedule.ScheduleGenerator
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.SearchEngine
import app.termorganize.logic.search.SearchFilters
import app.termorganize.logic.search.SearchQuery
import app.termorganize.logic.search.SearchResponse
import app.termorganize.logic.search.SearchSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Performance benchmarks on the largest cached catalog, the bundled Fall 2026 snapshot
 * (term 202710: 3103 courses, 8472 sections, about 8 MB of JSON). Each test prints its
 * wall-clock milliseconds and asserts a generous upper bound, so a algorithmic regression
 * (a quadratic loop, a per-call regex compile) fails the suite while normal CI variance
 * does not. The bounds are multiples of the times measured on a development machine, not
 * targets; the printed numbers are the profile.
 */
class PerformanceBenchmarkTests {

    companion object {
        /** Largest cached catalog: more courses and sections than the 202730 snapshot. */
        const val LARGEST_TERM = "202710"

        // Generous ceilings for shared CI runners. Local measurements are far below these.
        const val INDEX_BUILD_BUDGET_MS = 120_000L
        const val SEARCH_BUDGET_MS = 15_000L
        const val SCHEDULE_BUDGET_MS = 60_000L
        const val AUDIT_BUDGET_MS = 60_000L

        private val catalog by lazy { LogicTests.bundledCatalog(LARGEST_TERM) }
        private val index by lazy { CatalogIndex.build(catalog) }

        private fun timed(label: String, block: () -> Unit): Long {
            val started = System.nanoTime()
            block()
            val elapsed = (System.nanoTime() - started) / 1_000_000
            println("BENCH $label: ${elapsed} ms")
            return elapsed
        }
    }

    @Test fun largestCachedCatalogIsTheFallSnapshot() {
        assertEquals(LARGEST_TERM, catalog.term.code)
        assertEquals(3103, catalog.courses.size)
        assertEquals(8472, catalog.sections.size)
        val spring = LogicTests.bundledCatalog("202730")
        assertTrue(catalog.courses.size >= spring.courses.size)
        assertTrue(catalog.sections.size >= spring.sections.size)
    }

    @Test fun indexBuildStaysWithinBudget() {
        val elapsed = timed("CatalogIndex.build ($LARGEST_TERM)") {
            val built = CatalogIndex.build(catalog)
            assertEquals(catalog.courses.size, built.searchDocuments.size)
            assertEquals(catalog.sections.size, built.sectionsByCRN.size)
            assertTrue(built.buildings.isNotEmpty())
            assertTrue(built.instructors.isNotEmpty())
        }
        assertTrue("index build took ${elapsed} ms", elapsed < INDEX_BUILD_BUDGET_MS)
    }

    @Test fun catalogSearchStaysWithinBudget() {
        val section = index.catalog.sections.first { it.crn.length == 5 && it.crn.all(Char::isDigit) }
        val queries = listOf(
            "browse empty" to SearchQuery(text = "", sort = SearchSort.COURSE_NUMBER),
            "course code" to SearchQuery(text = "CS 3000"),
            "alias" to SearchQuery(text = "orgo"),
            "title words" to SearchQuery(text = "algorithms"),
            "typo edit distance" to SearchQuery(text = "algoritms"),
            "crn" to SearchQuery(text = section.crn),
            "subject filter" to SearchQuery(text = "", filters = SearchFilters(subjects = setOf("CS"))),
            "open seats filter" to SearchQuery(text = "data", filters = SearchFilters(openSeatsOnly = true)),
        )
        for ((label, query) in queries) {
            // Warm up once, then time three runs and keep the best, so JIT noise does not fail CI.
            SearchEngine.search(query, index)
            var best = Long.MAX_VALUE
            repeat(3) {
                lateinit var response: SearchResponse
                val elapsed = timed("search $label") {
                    response = SearchEngine.search(query, index)
                }
                if (elapsed < best) best = elapsed
                // Exact CRN hits are sections, separate from the ranked course results.
                if (query.text == section.crn) {
                    assertEquals("search $label", section, response.crnMatch)
                } else {
                    assertTrue("search $label returned nothing", response.results.isNotEmpty())
                }
            }
            assertTrue("search $label took $best ms", best < SEARCH_BUDGET_MS)
        }
        // Correctness anchors on the largest catalog, so a fast but wrong search still fails.
        val code = SearchEngine.search(SearchQuery(text = "CS 3000"), index)
        assertEquals(CourseKey("CS", "3000"), code.results.first().course.key)
        val browse = SearchEngine.search(SearchQuery(text = "", sort = SearchSort.COURSE_NUMBER), index)
        assertEquals(catalog.courses.size, browse.results.size)
        val byCrn = SearchEngine.search(SearchQuery(text = section.crn), index)
        assertEquals(section.crn, byCrn.crnMatch?.crn)
        val typo = SearchEngine.search(SearchQuery(text = "algoritms"), index)
        assertTrue(typo.results.take(5).any { it.course.key == CourseKey("CS", "3000") })
    }

    @Test fun scheduleGenerationStaysWithinBudget() {
        // The five courses with the most sections stress the combination search the hardest.
        val busiest = index.catalog.courses
            .sortedByDescending { index.sections(it.key).size }
            .take(5)
        val inputs = busiest.map { course ->
            ScheduleCourseInput(course.key, true, index.sections(course.key))
        }
        assertTrue(inputs.all { it.sections.isNotEmpty() })
        val elapsed = timed("schedule generate (${inputs.size} busiest courses)") {
            val result = ScheduleGenerator.generate(inputs, ScheduleFilters())
            println("BENCH schedule totalFound=${result.totalFound} kept=${result.schedules.size} engineNanos=${result.elapsedNanos}")
            assertTrue(result.totalFound >= 0)
        }
        assertTrue("schedule generation took $elapsed ms", elapsed < SCHEDULE_BUDGET_MS)
    }

    @Test fun degreeAuditStaysWithinBudget() {
        val html = checkNotNull(javaClass.classLoader).getResource("live/bscs-requirements.html")!!.readText()
        val program = CatalogProgram(
            "Computer Science, BSCS (Boston)",
            "undergraduate/computer-information-science/computer-science/bscs/",
        )
        val requirements = ProgramCatalogParser.requirements(html, CatalogYear(2026), program)
        assertNotNull(requirements)
        // A realistic plan: fifteen completed catalog courses plus a planned semester.
        val completed = index.catalog.courses.take(15).map { course ->
            DegreePlanCourse.of(course.key, course.title, course.creditHours ?: 4.0)
        }
        val plan = DegreePlan(name = "Benchmark", completed = completed)
        val attributes = DegreeCourseAttributes(
            nupaths = completed.mapNotNull { row ->
                val key = row.key ?: return@mapNotNull null
                val paths = index.course(key)?.nupaths?.toSet() ?: return@mapNotNull null
                key to paths
            }.toMap(),
        )
        val elapsed = timed("degree audit (15 completed courses, BSCS)") {
            val audit = DegreeAudit.run(plan, requirements!!, attributes = attributes)
            println("BENCH audit satisfied=${audit.satisfiedCount} of ${audit.totalCount}")
            assertTrue(audit.totalCount > 0)
        }
        assertTrue("degree audit took $elapsed ms", elapsed < AUDIT_BUDGET_MS)
    }
}
