// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.CourseStats
import app.termorganize.logic.search.SearchResult
import app.termorganize.ui.AddCourseContent
import app.termorganize.ui.AddCourseSearchState
import app.termorganize.ui.CourseInfoSnapshot
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h840dp-mdpi")
class AddCourseDialogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val term = DegreePlanTerm(season = PlanSeason.SPRING, year = 2027)
    private val plan = DegreePlan(name = "Plan", terms = listOf(term))
    private val added = mutableListOf<CourseKey>()
    private val visible = mutableStateOf(true)
    private val field get() = rule.onNodeWithTag("add-course-field")
    private val row get() = rule.onNodeWithTag("add-course-result")
    private val button get() = rule.onNodeWithTag("add-by-code")
    private val match = AddCourseSearchState(
        hasCatalogs = true,
        results = listOf(SearchResult(Course("CS", "3000", "Algorithms"), CourseStats(), 1.0)),
    )

    private fun show(search: suspend (String) -> AddCourseSearchState) {
        // Host the production content in one window so Espresso can idle under Robolectric.
        rule.setContent {
            if (visible.value) {
                AddCourseContent(
                    plan, term, CourseInfoSnapshot(), search,
                    onAddCourse = { added += it.key },
                )
            }
        }
        field.performClick()
    }

    private fun advanceSearch() {
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
    }

    private fun assertPolite(text: String) {
        rule.onNodeWithText(text).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test fun searchAndNoMatchArePoliteLiveRegions() {
        val lookup = CompletableDeferred<AddCourseSearchState>()
        show { lookup.await() }
        field.performTextReplacement("Unlisted title")
        advanceSearch()
        assertPolite("Searching…")
        lookup.complete(AddCourseSearchState(hasCatalogs = true))
        advanceSearch()
        assertPolite("No courses match \"Unlisted title\".")
    }

    @Test fun catalogAndCodeAddsAnnounceSuccessUntilTheNextEdit() {
        show { if (it == "CS 3000") match else AddCourseSearchState(hasCatalogs = true) }
        field.performTextReplacement("CS 3000")
        advanceSearch()
        row.performClick()
        assertPolite("Added CS 3000 to Spring 2027")
        field.performTextReplacement("CS 3520")
        advanceSearch()
        rule.onNodeWithText("Added CS 3000 to Spring 2027").assertDoesNotExist()
        assertPolite("Add CS 3520 to Spring 2027 for 4 credits.")
        button.performClick()
        assertPolite("Added CS 3520 to Spring 2027")
        field.performTextReplacement("CS 4999")
        advanceSearch()
        rule.onNodeWithText("Added CS 3520 to Spring 2027").assertDoesNotExist()
        field.performImeAction()
        advanceSearch()
        assertPolite("Added CS 4999 to Spring 2027")
    }

    @Test fun aCodeListedOnlyElsewhereSaysItIsNotInTheSemestersCatalog() {
        val listed = Course("CS", "2001", "Lab", minCredits = 1.0, maxCredits = 1.0)
        fun catalog(courses: List<Course>) =
            CatalogIndex.build(TermCatalog(term = Term("202730", "Spring 2027 Semester"), courses = courses))
        val own = AddCourseSearchState(hasCatalogs = true, listedByCode = listed, searchIndex = catalog(emptyList()))
        show {
            when (it) {
                "CS 2001" -> own
                // The semester's catalog has the course.
                "cs 2001" -> own.copy(searchIndex = catalog(listOf(listed)))
                // The semester's catalog was not searched.
                "cs2001" -> own.copy(isMerged = true)
                else -> AddCourseSearchState(hasCatalogs = true, searchIndex = own.searchIndex)
            }
        }
        val sentence = "Not listed in the Spring 2027 catalog. Title and credits come from another semester."
        field.performTextReplacement("CS 2001")
        advanceSearch()
        rule.onNodeWithText(sentence).assertExists()
        listOf("cs 2001", "cs2001", "CS 9999").forEach {
            field.performTextReplacement(it)
            advanceSearch()
            button.assertExists()
            rule.onNodeWithText(sentence).assertDoesNotExist()
        }
    }

    @Test fun editInvalidatesTheRowAndDoneWaitsForTheMatchingLookupOnce() {
        val lookup = CompletableDeferred<AddCourseSearchState>()
        show { if (it == "CS 3520") lookup.await() else match }
        advanceSearch()
        rule.onNodeWithText("Try a code like CS 3000", substring = true).assertExists()
        rule.onNodeWithText("recently viewed", substring = true, ignoreCase = true).assertDoesNotExist()
        field.performTextReplacement("CS 3000")
        advanceSearch()
        val oldClick = row.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        field.performTextReplacement("CS 3520")
        repeat(2) { field.performImeAction() }
        row.assertDoesNotExist()
        rule.runOnIdle { oldClick() }
        advanceSearch()
        button.assertDoesNotExist()
        assertTrue(added.isEmpty())

        lookup.complete(AddCourseSearchState(hasCatalogs = true))
        advanceSearch()
        rule.onNodeWithText("Add CS 3520 to Spring 2027 for 4 credits.").assertExists()
        assertEquals(listOf(CourseKey("CS", "3520")), added)
        field.performTextReplacement("CS 3000")
        field.performImeAction()
        advanceSearch()
        button.assertDoesNotExist()
        assertEquals(1, added.size)
        row.performClick()
        assertEquals(listOf(CourseKey("CS", "3520"), CourseKey("CS", "3000")), added)
    }

    @Test fun editsAndDismissalCancelPendingDone() {
        val gate = CompletableDeferred<Unit>()
        show {
            if (it == "CS 3520") gate.await()
            AddCourseSearchState(hasCatalogs = true)
        }
        field.performTextReplacement("CS 3520")
        field.performImeAction()
        advanceSearch()
        field.performTextReplacement("CS 4999")
        advanceSearch()
        button.assertExists()
        assertTrue(added.isEmpty())

        field.performTextReplacement("CS 3520")
        field.performImeAction()
        advanceSearch()
        rule.runOnIdle { visible.value = false }
        gate.complete(Unit)
        advanceSearch()
        field.assertDoesNotExist()
        assertTrue(added.isEmpty())
    }

    @Test fun emptyCatalogAllowsTheSameCodesByButtonAndKeyboard() {
        show { AddCourseSearchState() }
        advanceSearch()
        rule.onNodeWithText("No course catalogs", substring = true).assertExists()
        rule.onNodeWithText("Algorithms", substring = true).assertDoesNotExist()
        field.performTextReplacement("cs3520")
        advanceSearch()
        button.performClick()
        field.performClick()
        field.performImeAction()
        advanceSearch()
        assertEquals(List(2) { CourseKey("CS", "3520") }, added)
        field.performTextReplacement("Algorithms")
        field.performImeAction()
        advanceSearch()
        button.assertDoesNotExist()
        assertEquals(2, added.size)
    }
}
