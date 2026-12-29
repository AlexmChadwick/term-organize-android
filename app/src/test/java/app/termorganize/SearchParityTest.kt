// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.CpsRestriction
import app.termorganize.core.model.DaySet
import app.termorganize.core.model.Instructor
import app.termorganize.core.model.Meeting
import app.termorganize.core.model.NUPath
import app.termorganize.core.model.RestrictionKind
import app.termorganize.core.model.SectionRestriction
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.CourseAppSearch
import app.termorganize.logic.search.CourseLevelFilter
import app.termorganize.logic.search.SearchEngine
import app.termorganize.logic.search.SearchFilters
import app.termorganize.logic.search.SearchQuery
import app.termorganize.logic.search.SearchSort
import app.termorganize.logic.search.SearchText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchParityTest {
    private val monday = DaySet(listOf(1))
    private val lecture = Meeting(monday, 600, 660)
    private val course = Course("CS", "5000", "Machine Learning", attributes = listOf("NCFQ", "NCAD"))
    private val section = CourseSection(
        "01234", "CS", "5000", seatCapacity = 20, seatsRemaining = 3,
        meetings = listOf(lecture, Meeting(DaySet(listOf(2)), 900, 960, kind = "Final Exam")),
        instructors = listOf(Instructor("Calc, Zoë")),
        restrictions = listOf(SectionRestriction(RestrictionKind.MUST, "Levels", listOf("CPS - Graduate"))),
    )
    private val filters = SearchFilters(
        courseLevel = CourseLevelFilter.GRAD, levels = setOf(5),
        nupaths = setOf(NUPath.FQ, NUPath.AD), allowedDays = monday, startsAfter = 600, endsBefore = 660,
    )

    private fun index(vararg sections: CourseSection) = CatalogIndex.build(
        TermCatalog(
            term = Term("202710", "Fall 2026"),
            subjects = listOf(Subject("CS", "Computer Science"), Subject("CHEM", "Chemistry")),
            courses = listOf(
                course, course.copy(number = "4999"), course.copy(number = "6000"),
                course.copy(number = "5100", attributes = listOf("NCFQ")),
                Course("CHEM", "1000", "Organic Chemistry"),
                Course("CS", "1100", "Program Design and Implementation 1"),
                Course("CS", "2000", "Chemistry Applications"),
            ),
            sections = sections.toList(),
        ),
    )

    @Test fun aliasesRespectSubjectCodesAndCompactNumberPrefixes() {
        val catalog = index()
        fun codes(text: String) = SearchEngine.search(SearchQuery(text), catalog).results.map { it.course.code }
        assertEquals(listOf("CHEM 1000"), codes("CHEM"))
        assertEquals(codes("organic chemistry"), codes("Orgo"))
        assertEquals(listOf("CHEM 1000"), codes("ochem"))
        assertEquals(listOf("CS 1100"), codes("fundies"))
        assertEquals(codes("CS 1"), codes("cs1"))
        assertEquals(codes("machine learning"), codes("ML"))
    }

    @Test fun fallbackExpandsAliasesWithoutRewritingSubjectsOrAddingAmpersandTokens() {
        val subjects = setOf("CHEM")
        assertEquals("chem organic chemistry", CourseAppSearch.queryText(" CHEM:Orgo ", subjects))
        assertEquals("formal quantitative reasoning", CourseAppSearch.queryText(NUPath.FQ.title, subjects))
        assertEquals("", CourseAppSearch.queryText(" - ", subjects))
    }

    @Test fun aListedSubjectAndNumberIsACourseCodeEvenWhenNoSuchCourseExists() {
        val catalog = index()
        for (text in listOf("CS 6225", "cs6225", "CS-6225", "cs")) assertTrue(text, SearchEngine.isCourseCode(text, catalog))
        for (text in listOf("CSYE 6225", "cs 6225 cloud", "cloud")) assertFalse(text, SearchEngine.isCourseCode(text, catalog))
        assertEquals(listOf(SearchEngine.CodeMention("cs", "6225")), SearchEngine.courseCodesIn("cloud, CS 6225", catalog))
        assertTrue(SearchEngine.courseCodesIn("chem lab", catalog).isEmpty())
    }

    @Test fun lettersOutsideTheBasicPlaneCountAsOneCharacter() {
        val deseret = "\uD801\uDC28"
        assertEquals(deseret, SearchText.normalize(" \uD801\uDC00! "))
        assertEquals("a $deseret b", SearchText.normalize("A-$deseret-B"))
        assertEquals(1, SearchText.editDistance("abc$deseret", "abcd", 2))
        assertEquals(1, SearchText.length(deseret))
        assertEquals("\uD55C\uAD6D", SearchText.normalize("\uD55C\uAD6D"))
        assertEquals("zoe", SearchText.normalize("Zo\u00EB"))
    }

    @Test fun titlesProfessorsAndSectionsSortByNumberAndAccent() {
        val titles = listOf("Studio 10", "studio 2", "\u00C9tude", "Zoology", "Studio 1", "Event")
        val sections = listOf("10", "2", "1").mapIndexed { i, number ->
            CourseSection("0000$i", "ART", "1000", sectionNumber = number, instructors = listOf(Instructor("Studio $number")))
        }
        val catalog = CatalogIndex.build(
            TermCatalog(
                term = Term("202710", "Fall 2026"),
                courses = titles.mapIndexed { i, title -> Course("ART", "${1000 + i}", title) },
                sections = sections,
            ),
        )
        val sorted = SearchEngine.search(SearchQuery(sort = SearchSort.TITLE), catalog).results.map { it.course.title }
        assertEquals(listOf("\u00C9tude", "Event", "Studio 1", "studio 2", "Studio 10", "Zoology"), sorted)
        assertEquals(listOf("1", "2", "10"), catalog.sections(CourseKey("ART", "1000")).map { it.sectionNumber })
        assertEquals(listOf("Studio 1", "Studio 2", "Studio 10"), catalog.instructors.map { it.displayName })
    }

    @Test fun rawInstructorTokensAndExactCrnSurviveCourseFilters() {
        val catalog = index(section)
        fun search(text: String) = SearchEngine.search(SearchQuery(text, SearchFilters(subjects = setOf("CHEM"))), catalog)
        assertFalse(search("zoe calc").isEmpty)
        assertFalse(search("01234").isEmpty)
        assertFalse(search("CS").isEmpty)
        assertTrue(search("99999").isEmpty)
        assertEquals("Calc, Zoë", search("zoe calc").instructors.single().name)
        assertTrue(search("zoe other").instructors.isEmpty())
        assertTrue(search("z calc").instructors.isEmpty())
        assertEquals(section, search(" 01234 ").crnMatch)
        assertNull(search("1234").crnMatch)
        assertNull(search("01234x").crnMatch)
        assertNull(search("99999").crnMatch)
    }

    @Test fun combinedFiltersCountOnlyEligibleSectionsButCpsCaptionUsesWholeCourse() {
        val late = section.copy(
            crn = "01235", meetings = listOf(lecture, lecture.copy(end = 661)),
            seatsRemaining = 12, restrictions = null,
        )
        val catalog = index(
            section, late, section.copy(crn = "01236", number = "4999"),
            section.copy(crn = "01237", number = "6000"), section.copy(crn = "01238", number = "5100"),
        )
        for (text in listOf("", "ml")) {
            val result = SearchEngine.search(SearchQuery(text, filters), catalog).results.single()
            assertEquals(course.key, result.id)
            assertEquals(1, result.stats.sectionCount)
            assertEquals(3, result.stats.seatsRemaining)
            assertEquals(CpsRestriction.SOME_NOTE, CpsRestriction.courseNote(catalog.sections(result.id)))
        }
        val undergrad = filters.copy(courseLevel = CourseLevelFilter.UNDERGRAD, levels = setOf(4, 5))
        assertEquals("4999", SearchEngine.search(SearchQuery("ml", undergrad), catalog).results.single().course.number)
    }

    @Test fun dayAndTimeConstraintsMustHoldTogetherForEveryWeeklyMeeting() {
        val catalog = index(
            section.copy(meetings = listOf(lecture.copy(start = 599))),
            section.copy(crn = "01235", meetings = listOf(lecture.copy(days = DaySet(listOf(1, 2))))),
        )
        assertTrue(SearchEngine.search(SearchQuery("CS5000", filters), catalog).results.isEmpty())
        assertTrue(filters.matches(section.copy(meetings = listOf(Meeting()))))
    }
}
