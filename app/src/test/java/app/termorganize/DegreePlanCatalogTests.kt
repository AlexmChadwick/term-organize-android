// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseEquivalences
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Requisite
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanAnalysis
import app.termorganize.logic.degree.DegreePlanCatalogSnapshot
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.missingPrerequisite
import app.termorganize.logic.degree.planNote
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.SearchEngine
import app.termorganize.logic.search.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the degree-plan catalog snapshot ported from Swift's `DegreePlanCatalogSnapshot`. */
class DegreePlanCatalogTests {
    private fun course(subject: String, number: String, title: String, prereqs: Requisite? = null) =
        Course(subject, number, title, minCredits = 4.0, maxCredits = 4.0, prereqs = prereqs, detailsLoaded = true)

    private fun index(code: String, description: String, courses: List<Course>) = CatalogIndex.build(
        TermCatalog(
            term = Term(code, description),
            courses = courses,
            sections = emptyList(),
            subjects = listOf(Subject("CS", "Computer Science"), Subject("MATH", "Mathematics")),
        ),
    )

    private val spring = index(
        "202730", "Spring 2027 Semester",
        listOf(course("CS", "3000", "Algorithms"), course("MATH", "2331", "Linear Algebra")),
    )
    private val fall = index(
        "202710", "Fall 2026 Semester",
        listOf(course("CS", "3000", "Algorithms (old copy)"), course("CS", "3520", "Special Topics")),
    )

    private fun semester(season: PlanSeason, year: Int, vararg codes: String) = DegreePlanTerm(
        season = season,
        year = year,
        courses = codes.map { code ->
            val key = CourseKey.parse(code)!!
            DegreePlanCourse.of(key, code, 4.0)
        },
    )

    @Test fun bannerTermPrefersTheExactSeasonOverTheCombinedSummerTerm() {
        val terms = listOf(
            Term("202750", "Summer 2027 Semester"),
            Term("202740", "Summer 1 2027 Semester"),
        )
        val snapshot = DegreePlanCatalogSnapshot(terms = terms)
        assertEquals("202740", snapshot.bannerTermFor(semester(PlanSeason.SUMMER_A, 2027))?.code)
        assertEquals("202750", snapshot.bannerTermFor(semester(PlanSeason.SUMMER_FULL, 2027))?.code)
        assertEquals("202750", snapshot.bannerTermFor(semester(PlanSeason.SUMMER_B, 2027))?.code)
    }

    @Test fun bannerTermIgnoresOtherCollegesAndUnpostedSemesters() {
        val snapshot = DegreePlanCatalogSnapshot(
            terms = listOf(Term("202744", "Summer 1 2027 CPS Semester"), Term("202710", "Fall 2026 Semester")),
        )
        // The CPS summer term is not a Northeastern term, so a summer semester has no Banner term.
        assertNull(snapshot.bannerTermFor(semester(PlanSeason.SUMMER_A, 2027)))
        assertEquals("202710", snapshot.bannerTermFor(semester(PlanSeason.FALL, 2026))?.code)
        assertNull(snapshot.bannerTermFor(semester(PlanSeason.FALL, 2028)))
    }

    @Test fun indexForSemesterNeedsTheCatalogOnTheDevice() {
        val terms = listOf(Term("202730", "Spring 2027 Semester"), Term("202810", "Fall 2027 Semester"))
        val snapshot = DegreePlanCatalogSnapshot(terms, listOf(spring.term.code), loadIndex = { spring })
        assertEquals(spring, snapshot.indexForSemester(semester(PlanSeason.SPRING, 2027)))
        // Fall 2027 is posted on Banner but its catalog is not on the device.
        assertNull(snapshot.indexForSemester(semester(PlanSeason.FALL, 2027)))
    }

    @Test fun searchForAddingUsesTheSemestersOwnCatalogAlone() {
        val terms = listOf(Term("202730", "Spring 2027 Semester"), Term("202710", "Fall 2026 Semester"))
        val built = mutableListOf<String>()
        val lookups = mutableListOf<String>()
        val snapshot = DegreePlanCatalogSnapshot(
            terms, terms.map { it.code },
            loadIndex = { code ->
                built.add(code)
                spring
            },
            lookup = { code, key ->
                lookups.add(code)
                fall.course(key)
            },
        )
        val found = snapshot.searchForAdding(SearchQuery(text = "CS 3000"), semester(PlanSeason.SPRING, 2027))
        assertFalse(found.isMerged)
        assertEquals(listOf("Algorithms"), found.results.map { it.course.title })
        assertEquals(listOf("202730"), built)
        assertTrue(lookups.isEmpty())
        // A missing code may use the fall listing without indexing fall or widening the results.
        val topics = snapshot.searchForAdding(SearchQuery(text = "CS 3520"), semester(PlanSeason.SPRING, 2027))
        assertTrue(topics.results.isEmpty())
        assertEquals("Special Topics", topics.listedByCode?.title)
        assertEquals(listOf("202730", "202730"), built)
        assertEquals(listOf("202710"), lookups)
    }

    @Test fun searchForAddingMergesEveryCatalogWhenTheSemestersOwnIsMissing() {
        val terms = listOf(Term("202730", "Spring 2027 Semester"), Term("202710", "Fall 2026 Semester"))
        val indexes = listOf(spring, fall).associateBy { it.term.code }
        val snapshot = DegreePlanCatalogSnapshot(terms, terms.map { it.code }, loadIndex = indexes::get)
        val found = snapshot.searchForAdding(SearchQuery(text = "CS 3000"), semester(PlanSeason.FALL, 2028))
        assertTrue(found.isMerged)
        // One copy per course, and it is the newest catalog's copy.
        assertEquals(1, found.results.count { it.course.key == CourseKey("CS", "3000") })
        assertEquals("Algorithms", found.results.first { it.course.key == CourseKey("CS", "3000") }.course.title)
        val topics = snapshot.searchForAdding(SearchQuery(text = "CS 3520"), semester(PlanSeason.FALL, 2028))
        assertEquals(listOf("Special Topics"), topics.results.map { it.course.title })
    }

    @Test fun aSearchOnlyIndexAnswersTextSearchesLikeTheFullIndex() {
        val slim = fall.searchOnly()
        for (text in listOf("CS 3000", "cs3", "topics", "Computer Science", "algoritms")) {
            fun rows(index: CatalogIndex) = SearchEngine.search(SearchQuery(text = text), index).results
                .map { Triple(it.course.key, it.course.title, it.score) }
            assertEquals(text, rows(fall), rows(slim))
        }
        assertTrue(slim.courses.all { it.description.isEmpty() })
    }

    @Test fun anEmptyQueryStopsAtTheFirstReadableCatalogForSuggestions() {
        val loaded = mutableListOf<String>()
        val snapshot = DegreePlanCatalogSnapshot(
            localCodes = listOf("202810", "202730", "202710"),
            loadIndex = { code ->
                loaded.add(code)
                if (code == "202730") spring else null
            },
        )
        val found = snapshot.searchForAdding(SearchQuery(), semester(PlanSeason.FALL, 2028))
        assertEquals(listOf("202810", "202730"), loaded)
        assertEquals(spring, found.reference)
        assertTrue(found.isMerged)
        assertTrue(found.results.isEmpty())
    }

    @Test fun searchForAddingWithoutAnyCatalogIsEmptyAndMerged() {
        val snapshot = DegreePlanCatalogSnapshot()
        val found = snapshot.searchForAdding(SearchQuery(text = "CS 3000"), semester(PlanSeason.SPRING, 2027))
        assertTrue(found.isMerged)
        assertNull(found.reference)
        assertTrue(found.results.isEmpty())
    }

    @Test fun missingPrerequisiteNamesWhatIsNotTakenBeforeTheSemester() {
        val key = CourseKey("CS", "2500")
        val withPrereq = course("CS", "3500", "Fundies 2", prereqs = Requisite.CourseReq(key))
        val plan = DegreePlan(
            name = "Plan",
            terms = listOf(
                semester(PlanSeason.FALL, 2026),
                semester(PlanSeason.SPRING, 2027, "CS 3500"),
            ),
        )
        val springTerm = plan.terms[1]
        val missing = missingPrerequisite(withPrereq, plan, springTerm, CourseEquivalences.none)
        assertTrue(missing is DegreePlanAnalysis.PrerequisiteStatus.Missing)
        assertEquals("CS 2500", (missing as DegreePlanAnalysis.PrerequisiteStatus.Missing).text)

        val taken = plan.copy(terms = listOf(semester(PlanSeason.FALL, 2026, "CS 2500"), springTerm))
        assertNull(missingPrerequisite(withPrereq, taken, springTerm, CourseEquivalences.none))
        // Details not loaded: the check stays quiet, as in Swift.
        assertNull(missingPrerequisite(withPrereq.copy(detailsLoaded = false), plan, springTerm, CourseEquivalences.none))
    }

    @Test fun zeroCreditAttemptsAndCatalogLabsUseTheSameRulesAsThePlan() {
        val lab = course("CS", "2501", "Lab")
        val followUp = course("CS", "3500", "Follow up", Requisite.CourseReq(lab.key))
        val term = semester(PlanSeason.SPRING, 2027)
        val attempt = DegreePlanCourse.of(lab.key, lab.title, 0.0)
        val plan = DegreePlan(name = "Plan", completed = listOf(attempt), terms = listOf(term))
        assertTrue(missingPrerequisite(followUp, plan, term, CourseEquivalences.none) is DegreePlanAnalysis.PrerequisiteStatus.Missing)
        assertNull(missingPrerequisite(followUp, plan, term, CourseEquivalences.none) { it == lab.key })
        assertEquals("Already in your completed courses. Adding it again keeps both copies.", planNote(lab, plan, term))
    }

    @Test fun aLaterZeroCreditAttemptMattersEvenWhenTheFirstCopyEarnedCredit() {
        val course = course("CS", "3000", "Algorithms")
        val fall = semester(PlanSeason.FALL, 2026, "CS 3000")
        val spring = semester(PlanSeason.SPRING, 2027).copy(
            courses = listOf(DegreePlanCourse.of(course.key, course.title, 0.0)),
        )
        val summer = semester(PlanSeason.SUMMER_A, 2027)
        val plan = DegreePlan(name = "Plan", terms = listOf(fall, spring, summer))
        assertEquals(
            "Already planned in Fall 2026. Adding it again keeps both copies.",
            planNote(course, plan, summer),
        )
        assertEquals(
            "Already in your completed courses. Adding it again keeps both copies.",
            planNote(course, plan.copy(completed = fall.courses), summer),
        )
    }

    @Test fun planNoteNamesWhereTheCourseAlreadySits() {
        val algorithms = course("CS", "3000", "Algorithms")
        val fall2026 = semester(PlanSeason.FALL, 2026, "CS 3000")
        val spring2027 = semester(PlanSeason.SPRING, 2027, "CS 3500")
        val plan = DegreePlan(name = "Plan", terms = listOf(fall2026, spring2027))
        assertEquals(
            "Already in Fall 2026. Adding it again keeps both copies.",
            planNote(algorithms, plan, fall2026),
        )
        assertEquals(
            "Already planned in Fall 2026. Each copy still counts.",
            planNote(algorithms, plan, spring2027),
        )
        val completed = plan.copy(completed = listOf(DegreePlanCourse.of(CourseKey("CS", "3000"), "CS 3000", 4.0)))
        assertEquals(
            "Already in your completed courses. Each copy still counts.",
            planNote(algorithms, completed, spring2027),
        )
        assertNull(planNote(course("CS", "9999", "Nowhere"), plan, spring2027))
    }
}
