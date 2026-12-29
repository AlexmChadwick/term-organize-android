// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.CpsRestriction
import app.termorganize.core.model.RestrictionKind
import app.termorganize.core.model.SectionRestriction
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.CourseAppSearch
import app.termorganize.logic.search.SearchFilters
import app.termorganize.ui.FilterSheet
import app.termorganize.ui.SearchContent
import app.termorganize.ui.TermOrganizeTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h840dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val term = Term("202710", "Fall 2026")
    private fun catalog(courses: List<Course>, sections: List<CourseSection> = emptyList()) = CatalogIndex.build(
        TermCatalog(
            term = term,
            subjects = courses.map { Subject(it.subject, "${it.subject} name") }.distinct() + Subject("CS", "Computer Science"),
            courses = courses,
            sections = sections,
        ),
    )

    private fun show(
        catalog: CatalogIndex,
        query: String,
        fontScale: Float = 1f,
        indexSearch: suspend (CatalogIndex, String) -> List<CourseAppSearch.Hit>? = { _, _ -> error("Not expected") },
    ) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            TermOrganizeTheme(dynamic = false, dark = false) {
                SearchContent(catalog, query, {}, false, emptyList(), {}, indexSearch) {}
            }
        }
    }

    private fun waitForText(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun everyMatchingCourseCanBeReached() {
        val courses = (1000 until 1102).map { Course("CS", "$it", "Topic") }
        show(catalog(courses), "cs")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("CS 1101"))
        compose.onNodeWithText("CS 1101").assertIsDisplayed()
    }

    @Test fun everyIndexedCourseCanBeReached() {
        val courses = (1000 until 1140).map { Course("CS", "$it", "Topic") }
        show(catalog(courses), "zzzz") { index, _ -> index.courses.map { CourseAppSearch.Hit(it.subject, it.number, it.title) } }
        waitForText("140 courses")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("CS 1139"))
        compose.onNodeWithText("CS 1139").assertIsDisplayed()
    }

    @Test fun aPendingOrUnavailableIndexIsNotShownAsAMiss() {
        val answer = CompletableDeferred<List<CourseAppSearch.Hit>?>()
        show(catalog(listOf(Course("CS", "3000", "Algorithms"))), "zzzz") { _, _ -> answer.await() }
        compose.onNodeWithText("Checking the on-device index", substring = true).assertIsDisplayed()
        compose.onNodeWithText("No courses match", substring = true).assertDoesNotExist()
        answer.complete(null)
        waitForText("isn't available right now")
    }

    @Test fun aSeatRefreshKeepsTheSelectedIndexResultOpen() {
        val courses = listOf(Course("CS", "3000", "Algorithms"), Course("CS", "3500", "Objects"))
        var current by mutableStateOf(catalog(courses))
        val again = CompletableDeferred<Unit>()
        var searches = 0
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                SearchContent(current, "zzzz", {}, true, emptyList(), {}, { index, _ ->
                    if (++searches > 1) again.await()
                    index.courses.map { CourseAppSearch.Hit(it.subject, it.number, it.title) }
                }) { Text("Detail ${it.code}") }
            }
        }
        waitForText("CS 3500")
        compose.onNodeWithTag("search-result-1").performClick()
        compose.onNodeWithText("Detail CS 3500").assertIsDisplayed()
        compose.runOnIdle { current = catalog(courses, listOf(CourseSection("01234", "CS", "3500", seatsRemaining = 1))) }
        compose.waitUntil(10_000) { compose.runOnIdle { searches == 2 } }
        compose.onNodeWithText("Detail CS 3500").assertIsDisplayed()
        again.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText("Detail CS 3500").assertIsDisplayed()
    }

    @Test fun anUnknownCourseCodeIsAMissWithoutAskingTheIndex() {
        show(catalog(listOf(Course("CSYE", "6225", "Cloud Computing"))), "CS 6225")
        compose.onNodeWithText("No courses match. Loosen a filter or try a shorter query.").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithText("CSYE 6225").assertDoesNotExist()
    }

    @Test fun theCpsWarningIsNeverCutOffAtLargeText() {
        val cps = listOf(SectionRestriction(RestrictionKind.MUST, "Levels", listOf("CPS - Graduate")))
        show(
            catalog(listOf(Course("CS", "3000", "Algorithms")), listOf(CourseSection("01234", "CS", "3000", restrictions = cps))),
            "cs 3000",
            fontScale = 2f,
        )
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(CpsRestriction.SECTION_NOTE, useUnmergedTree = true)
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertTrue("The caption should need more than the old two lines", layout.lineCount > 2)
        assertFalse(layout.hasVisualOverflow)
        assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
    }

    @Test fun filtersOfferEverySubjectCampusTypeAndLevel() {
        val courses = (0 until 40).map { Course("S${'A' + it / 26}${'A' + it % 26}", "0100", "Course") }
        val sections = (0 until 12).map {
            CourseSection("0000$it", "SAA", "0100", campus = "Campus $it", classType = "Type $it")
        }
        val index = catalog(courses, sections)
        var filters by mutableStateOf(SearchFilters())
        compose.setContent { FilterSheet(index, filters, { filters = it }, {}) }

        compose.onNodeWithTag("filter-choose-subjects").performClick()
        compose.onNodeWithTag("subject-list").performScrollToNode(hasText("SBN", substring = true))
        compose.onNodeWithTag("subject-search").performTextInput("sbn NAME")
        compose.onNodeWithText("SBN · SBN name").performClick()
        compose.runOnIdle { assertEquals(setOf("SBN"), filters.subjects) }
        compose.onNodeWithText("Back to filters").performClick()
        compose.onNodeWithTag("subject-search").assertDoesNotExist()
        compose.onNodeWithContentDescription("SBN, SBN name").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(filters.subjects.isEmpty()) }

        compose.onNodeWithText("Under 1000").performScrollTo().performClick()
        compose.onNodeWithText("Campus 11").performScrollTo().performClick()
        index.classTypes.forEach { compose.onNodeWithText(it).performScrollTo() }
        compose.onNodeWithContentDescription("At least 4 credits").assertExists()
        compose.onNodeWithText("4+").assertExists()
        compose.runOnIdle {
            assertEquals(setOf(0), filters.levels)
            assertEquals(setOf("Campus 11"), filters.campuses)
        }
    }
}
