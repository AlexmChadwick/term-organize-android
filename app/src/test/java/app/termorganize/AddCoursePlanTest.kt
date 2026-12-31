// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Term
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.ui.AddCourseContent
import app.termorganize.ui.AppModel
import app.termorganize.ui.DegreePlanEditor
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class AddCoursePlanTest {
    private val termsReady = CompletableDeferred<Unit>()

    // AppModel restores saved plans on startup and writes edits asynchronously.
    @get:Rule(order = 0)
    val database: TestRule = FreshDatabase("add-course-${UUID.randomUUID()}.db")

    @get:Rule(order = 1)
    val banner = FakeBannerRule {
        object : FakeBannerClient() {
            override suspend fun fetchTerms(): List<Term> {
                termsReady.await()
                return super.fetchTerms()
            }
        }
    }

    @get:Rule(order = 2)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun finishTermRequest() {
        termsReady.complete(Unit)
    }

    private fun loadedModel(): AppModel {
        val model = rule.runOnUiThread { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.setContent {
            // Exercise the editor and search together without a second Android window.
            Box {
                DegreePlanEditor(model, onImportPdf = {}) { plan, term, _ ->
                    AddCourseContent(model, plan, term)
                }
            }
        }
        rule.waitUntil(60_000) { rule.runOnIdle { model.index.value != null } }
        assertTrue("Each test must start without saved plans", model.user.value.degreePlans.isEmpty())
        return model
    }

    private fun awaitTag(tag: String) {
        rule.mainClock.advanceTimeBy(300)
        rule.waitUntil(60_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun fallUsesItsOwnBundleEvenBeforeBannerReturns() {
        val model = loadedModel()
        val fall = DegreePlanTerm(season = PlanSeason.FALL, year = 2026)
        assertTrue(model.otherTerms.value.isEmpty())
        assertEquals(listOf("202730"), model.availableTerms.value.map { it.code })
        val snapshot = model.degreePlanSnapshot()
        assertEquals(listOf("202730", "202710"), snapshot.indexes.map { it.term.code })
        val fallIndex = snapshot.indexForSemester(fall)!!
        assertEquals("202710", fallIndex.term.code)
        val springOnly = model.index.value!!.courses.first {
            it.subject == "CS" && it.number.length == 4 && fallIndex.course(it.key) == null
        }
        fun checkFall() {
            val result = model.addCourseSearchState(springOnly.key.description, fall)
            assertFalse(result.isMerged)
            assertEquals("202710", result.searchTermCode)
            assertTrue(result.results.none { it.course.key == springOnly.key })
        }
        checkFall()
        termsReady.complete(Unit)
        rule.waitUntil(60_000) { rule.runOnIdle { model.otherTerms.value.isNotEmpty() } }
        checkFall()
        assertEquals(1, model.degreePlanSnapshot().terms.count { it.code == "202710" })
    }

    @Test fun openQuerySwitchesFromMergedResultsToANewlyLoadedSemester() {
        termsReady.complete(Unit)
        val model = loadedModel()
        rule.runOnIdle {
            model.addDegreePlan()
            model.addTerm(model.user.value.degreePlans.single().id, PlanSeason.FALL, 2027)
        }
        rule.onNodeWithTag("add-course-button").performScrollTo().performClick()
        rule.onNodeWithTag("add-course-field").performTextReplacement("CS 3000")
        awaitTag("add-course-result")
        rule.onNodeWithText("The Fall 2027 catalog is unavailable.", substring = true).assertExists()

        // The fake Banner response has no courses. The same query should now allow a manual add.
        rule.runOnIdle { model.openTerm(Term("202810", "Fall 2027 Semester")) }
        awaitTag("add-by-code")
        assertEquals("202810", model.index.value?.term?.code)
        rule.onNodeWithTag("add-course-result").assertDoesNotExist()
        rule.onNodeWithText("Add CS 3000").assertExists()
        rule.onNodeWithText("The Fall 2027 catalog is unavailable.", substring = true).assertDoesNotExist()
    }

    @Test fun bothAddActionsStayInTheDuplicateUntilItsSemesterDisappears() {
        termsReady.complete(Unit)
        val model = loadedModel()
        rule.runOnIdle {
            model.addDegreePlan()
            val id = model.user.value.degreePlans.single().id
            model.addTerm(id, PlanSeason.FALL, 2026)
            model.addTerm(id, PlanSeason.SPRING, 2027)
            model.duplicateDegree(id)
        }
        val (primary, copy) = model.user.value.degreePlans
        assertNotEquals(primary.terms.first().id, copy.terms.first().id)
        rule.onNodeWithText(copy.name).performScrollTo().performClick()
        val buttons = rule.onAllNodesWithTag("add-course-button")
        buttons.assertCountEquals(2)
        buttons[0].assertHasClickAction().assertContentDescriptionEquals("Add course to Fall 2026")
        buttons[1].assertHasClickAction().assertContentDescriptionEquals("Add course to Spring 2027")
        buttons[0].performScrollTo().performClick()
        val field = rule.onNodeWithTag("add-course-field")
        fun add(text: String, tag: String) {
            field.performTextReplacement(text)
            awaitTag(tag)
            rule.onAllNodesWithTag(tag)[0].performClick()
            field.assertExists()
        }
        add("CS 3000", "add-course-result")
        add("ZZZZ 9999", "add-by-code")
        val edited = model.user.value.degreePlans.last()
        assertEquals(primary, model.user.value.degreePlans.first())
        assertEquals(copy.id, edited.id)
        assertEquals(listOf(CourseKey("CS", "3000"), CourseKey("ZZZZ", "9999")), edited.terms.first().courses.map { it.key })
        assertEquals(4.0, edited.terms.first().courses.last().credits, 0.0)
        assertEquals(copy.terms.last(), edited.terms.last())

        rule.runOnIdle { model.updateDegree(copy.id) { it.copy(terms = it.terms.drop(1)) } }
        field.assertDoesNotExist()
        rule.runOnIdle { model.updateDegree(copy.id) { edited } }
        field.assertDoesNotExist()
        rule.onNodeWithText(copy.name).assertIsSelected()
        rule.runOnIdle { model.deleteDegree(copy.id) }
        rule.onNodeWithText(primary.name + " · primary").assertIsSelected()
    }
}
