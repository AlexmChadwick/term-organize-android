// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Instructor
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.CourseAppSearch
import app.termorganize.ui.CourseResultList
import app.termorganize.ui.CourseResultRow
import app.termorganize.ui.Dark
import app.termorganize.ui.Light
import app.termorganize.ui.SearchContent
import app.termorganize.ui.TermOrganizeTheme
import app.termorganize.ui.contrastRatio
import app.termorganize.ui.movedResultIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class ResultArrowTests {
    @Test fun upAndDownMoveOneRowAndStopAtTheEnds() {
        assertEquals(1, movedResultIndex(Key.DirectionDown, 0, 3))
        assertEquals(2, movedResultIndex(Key.DirectionDown, 1, 3))
        assertEquals(2, movedResultIndex(Key.DirectionDown, 2, 3))
        assertEquals(1, movedResultIndex(Key.DirectionUp, 2, 3))
        assertEquals(0, movedResultIndex(Key.DirectionUp, 0, 3))
        assertNull(movedResultIndex(Key.DirectionLeft, 1, 3))
        assertNull(movedResultIndex(Key.DirectionRight, 1, 3))
        assertNull(movedResultIndex(Key.DirectionDown, 0, 0))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w1280dp-h800dp-mdpi")
class SearchKeyboardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val courses = listOf(
        Course("CS", "1200", "First Year Seminar", attributes = listOf("NCFQ")),
        Course("CS", "3000", "Algorithms and Data", attributes = listOf("NCFQ")),
    )
    private val catalog = CatalogIndex.build(
        TermCatalog(
            term = Term("202710", "Fall 2026"),
            subjects = listOf(Subject("CS", "Computer Science")),
            courses = courses,
            sections = listOf(CourseSection("01234", "CS", "1200", instructors = listOf(Instructor("Calc, Zoe")))),
        ),
    )

    @Test fun indexedRowsDriveTheDetailPaneAndClearOnANewSearch() {
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                SearchContent(
                    catalog = catalog, initial = "quantitative reasoning", open = {}, listDetail = true,
                    history = emptyList(), saveSearch = {},
                    indexSearch = { index, _ ->
                        index.courses.map { CourseAppSearch.Hit(it.subject, it.number, it.title) }
                    },
                ) { Text(it.title, Modifier.testTag("detail-title")) }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(hasTestTag("search-result-1")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("detail-title").assertTextContains("First Year Seminar")
        compose.onNodeWithTag("search-result-1").performClick()
        compose.onNodeWithTag("detail-title").assertTextContains("Algorithms and Data")
        compose.onNodeWithTag("search-field").performTextReplacement("01234")
        compose.onNodeWithText("CRN 01234").assertIsDisplayed()
        compose.onNodeWithTag("search-result-0").assertDoesNotExist()
        compose.onNodeWithText("No courses match", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("search-field").performTextReplacement("calc")
        compose.onNodeWithText("Zoe Calc").assertIsDisplayed()
        compose.onNodeWithTag("search-result-0").assertDoesNotExist()
        compose.onNodeWithText("No courses match", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("search-field").performTextReplacement("")
        compose.onNodeWithText("Recent searches").assertIsDisplayed()
        compose.onNodeWithTag("detail-title").assertDoesNotExist()
    }

    @Test fun subjectMatchOpensItsCoursesEvenWhenTheFilterHidesAllCourseRows() {
        var route: String? = null
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                SearchContent(
                    catalog = catalog, initial = "cs", open = { route = it }, listDetail = false,
                    history = emptyList(), saveSearch = {},
                    indexSearch = { _, _ -> error("A subject match should skip AppSearch") },
                    detail = {},
                )
            }
        }
        compose.onNodeWithText("Filters").performClick()
        compose.onNodeWithTag("filter-level-grad").performClick()
        compose.onNodeWithText("Done").performScrollTo().performClick()
        compose.onNodeWithTag("search-result-0").assertDoesNotExist()
        compose.onNodeWithText("No courses match", substring = true).assertDoesNotExist()
        compose.onNodeWithText("2 courses").assertIsDisplayed()
        compose.onNodeWithText("CS · Computer Science").performClick()
        compose.onNodeWithText("CS 3000").performClick()
        compose.runOnIdle { assertEquals("course/CS/3000", route) }
    }

    @Test fun selectionOutlineContrastsWithTheCardAndPageInBothThemes() {
        for (scheme in listOf(Light, Dark)) {
            val outline = scheme.onSecondaryContainer
            assertTrue(contrastRatio(scheme.secondaryContainer, outline) >= 3f)
            assertTrue(contrastRatio(scheme.background, outline) >= 3f)
        }
    }

    @Test fun compactResultsOpenTheCourseWithoutAnnouncingSelection() {
        val opened = mutableListOf<Int>()
        compose.setContent {
            CourseResultList(
                rows = listOf(CourseResultRow("CS 8982", "Readings", "", "CS", "8982")),
                selected = 0,
                onSelected = {},
                listDetail = false,
                onOpen = { opened += it },
            )
        }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertCountEquals(0)
        compose.onNodeWithText("CS 8982").performClick()
        assertEquals(listOf(0), opened)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun selectingARowUpdatesTheDetailAndTheSearchFieldKeepsArrows() {
        val rows = listOf(
            CourseResultRow("CS 1200", "First Year Seminar", "", "CS", "1200"),
            CourseResultRow("CS 3000", "Algorithms and Data", "", "CS", "3000"),
            CourseResultRow("CS 8982", "Readings", "", "CS", "8982"),
        )
        var selected by mutableIntStateOf(0)
        var text by mutableStateOf("")
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Surface(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(0.42f).fillMaxHeight()) {
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it },
                                modifier = Modifier.fillMaxWidth().testTag("search-field"),
                                label = { Text("Search") },
                                singleLine = true,
                            )
                            CourseResultList(
                                rows = rows,
                                selected = selected,
                                onSelected = { selected = it },
                                listDetail = true,
                                onOpen = {},
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }
                        Text(rows[selected].title, modifier = Modifier.weight(0.58f).testTag("detail-title"))
                    }
                }
            }
        }
        compose.onNodeWithTag("detail-title").assertTextContains("First Year Seminar")
        compose.onNodeWithText("CS 1200").assertIsSelected()
        compose.onNodeWithText("CS 3000").assertIsNotSelected().performClick()
        compose.waitForIdle()
        assertEquals(1, selected)
        compose.onNodeWithText("CS 1200").assertIsNotSelected()
        compose.onNodeWithText("CS 3000").assertIsSelected()
        compose.onNodeWithTag("detail-title").assertTextContains("Algorithms and Data")
        compose.onNodeWithTag("search-field").performClick()
        compose.onNodeWithTag("search-field").performTextInput("cs")
        compose.onNodeWithTag("search-field").performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()
        compose.onNodeWithTag("search-field").assertTextContains("cs")
        assertEquals(1, selected)
    }
}
