// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.data.CatalogStore
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.ui.AddCourseContent
import app.termorganize.ui.AppModel
import app.termorganize.ui.DegreePlanEditor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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

    private fun loadedModel(restoration: StateRestorationTester = StateRestorationTester(rule)): AppModel {
        val model = rule.runOnUiThread {
            // Like MainActivity, bind to this test's application instead of a prior test's cached factory.
            val factory = ViewModelProvider.AndroidViewModelFactory(rule.activity.application)
            ViewModelProvider(rule.activity, factory)[AppModel::class.java]
        }
        assertSame(rule.activity.application, model.getApplication<TermOrganizeApp>())
        restoration.setContent {
            // Exercise the editor and search together without a second Android window.
            Box {
                DegreePlanEditor(model, onImportPdf = {}) { plan, term, query, _ ->
                    AddCourseContent(model, plan, term, query)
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
        assertEquals(listOf("202730", "202710"), snapshot.terms.map { it.code })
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

    @Test fun semesterSearchDoesNotCacheAnUnrelatedDownload() {
        val model = loadedModel()
        val store = CatalogStore(File(rule.activity.application.filesDir, "catalogs"))
        val older = Term("202610", "Fall 2025 Semester")
        val course = Course("ZZZZ", "9001", "First version")
        store.save(TermCatalog(term = older, courses = listOf(course)))
        assertTrue(model.degreePlanSnapshot().terms.any { it.code == older.code })
        val reads = CopyOnWriteArrayList<String>()
        model.onCatalogRead = { reads += it }
        model.addCourseSearchState("CS 3000", DegreePlanTerm(season = PlanSeason.SPRING, year = 2027))
        assertFalse("A semester search must not read an unrelated download", older.code in reads)
        reads.clear()
        store.save(TermCatalog(term = older, courses = listOf(course.copy(title = "New version"))))
        val fall = DegreePlanTerm(season = PlanSeason.FALL, year = 2025)
        assertEquals("New version", model.addCourseSearchState(course.code, fall).searchIndex?.course(course.key)?.title)
        assertEquals(listOf(older.code), reads.toList())
    }

    @Test fun widerSearchRetainsOnlyEightSearchOnlyIndexes() {
        val model = loadedModel()
        saveOlderCatalogs(manyOlderTerms)
        val reads = CopyOnWriteArrayList<String>()
        val retained = CopyOnWriteArrayList<CatalogIndex>()
        model.onCatalogRead = { reads += it }
        model.onSearchIndexRetained = { retained += it }
        fun search() = model.addCourseSearchState("ZZZZ 9001", future)

        assertEquals("First version", search().results.single().course.title)
        val firstReads = reads.toList()
        assertTrue("The search must encounter more terms than the cache limit", firstReads.size > 8)
        assertEquals(firstReads.take(8), retained.map { it.term.code })
        assertTrue(retained.all { it.sectionsByCourse.isEmpty() && it.sectionsByCRN.isEmpty() })

        reads.clear()
        retained.clear()
        search()
        assertEquals(firstReads.drop(8), reads.toList())
    }

    private val olderTerms = listOf("202630", "202610", "202530").map { Term(it, "Term $it") }
    private val manyOlderTerms = listOf(
        "202630", "202610", "202530", "202510", "202430", "202410",
        "202330", "202310", "202230", "202210",
    ).map { Term(it, "Term $it") }
    private val future = DegreePlanTerm(season = PlanSeason.FALL, year = 2030)

    private fun saveOlderCatalogs(
        terms: List<Term> = olderTerms,
        title: String = "First version",
    ): CatalogStore {
        val store = CatalogStore(File(rule.activity.application.filesDir, "catalogs"))
        terms.forEach {
            val course = Course("ZZZZ", "9001", title)
            store.save(
                TermCatalog(
                    term = it,
                    courses = listOf(course),
                    sections = listOf(CourseSection(crn = "90001", subject = "ZZZZ", number = "9001")),
                ),
            )
        }
        return store
    }

    @Test fun laterWiderSearchesReadOnlyCatalogsThatChanged() {
        val model = loadedModel()
        val store = saveOlderCatalogs()
        val reads = CopyOnWriteArrayList<String>()
        model.onCatalogRead = { reads += it }
        fun titles(query: String) = model.addCourseSearchState(query, future).results
            .filter { it.course.subject == "ZZZZ" }.map { it.course.title }
        assertEquals(listOf("First version"), titles("ZZZZ 9001"))
        assertTrue(reads.containsAll(olderTerms.map { it.code }))
        reads.clear()
        assertEquals(listOf("First version"), titles("ZZZZ 900"))
        assertEquals(emptyList<String>(), reads.toList())

        val changed = olderTerms.first()
        store.save(TermCatalog(term = changed, courses = listOf(Course("ZZZZ", "9001", "A newer version"))))
        assertEquals(listOf("A newer version"), titles("ZZZZ 9001"))
        assertEquals(listOf(changed.code), reads.toList())
    }

    @Test fun cancellingAWiderSearchStopsBeforeTheNextCatalog() {
        val model = loadedModel()
        saveOlderCatalogs()
        val reads = CopyOnWriteArrayList<String>()
        runBlocking {
            val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                model.searchForAdding("ZZZZ 9001", future)
            }
            model.onCatalogRead = {
                reads += it
                job.cancel()
            }
            job.start()
            job.join()
            assertTrue(job.isCancelled)
        }
        assertEquals(1, reads.size)
    }

    @Test fun onlyOneWiderSearchReadsCatalogsAtATime() {
        val model = loadedModel()
        saveOlderCatalogs()
        val reads = CopyOnWriteArrayList<String>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = AtomicBoolean(true)
        model.onCatalogRead = {
            reads += it
            if (first.getAndSet(false)) {
                entered.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
        }
        runBlocking {
            val one = launch(Dispatchers.IO) { model.searchForAdding("ZZZZ 9001", future) }
            assertTrue(entered.await(30, TimeUnit.SECONDS))
            val two = launch(Dispatchers.IO) { model.searchForAdding("ZZZZ 900", future) }
            Thread.sleep(1_000)
            val whileBlocked = reads.size
            release.countDown()
            one.join()
            two.join()
            assertEquals(1, whileBlocked)
        }
    }

    @Test fun catalogAddKeepsFixedAndVariableCreditChoices() {
        val model = loadedModel()
        rule.runOnIdle {
            model.addDegreePlan()
            val id = model.user.value.degreePlans.single().id
            model.addTerm(id, PlanSeason.SPRING, 2027)
            val termId = model.user.value.degreePlans.single().terms.single().id
            model.addCourseToSemester(id, termId, Course("CS", "2001", "Lab", minCredits = 1.0, maxCredits = 1.0))
            model.addCourseToSemester(
                id, termId, Course("CS", "4999", "Research", minCredits = 1.0, maxCredits = 6.0, creditHours = 3.0),
            )
        }
        val (lab, research) = model.user.value.degreePlans.single().terms.single().courses
        assertEquals("Lab", lab.title)
        assertEquals(1.0, lab.credits, 0.0)
        assertNull(lab.creditLow)
        assertNull(lab.creditHigh)
        assertEquals("Research", research.title)
        assertEquals(3.0, research.credits, 0.0)
        assertEquals(1.0, research.creditLow!!, 0.0)
        assertEquals(6.0, research.creditHigh!!, 0.0)
    }

    @Test fun restoringTheEditorKeepsThePlanSemesterAndQuery() {
        val restoration = StateRestorationTester(rule)
        val model = loadedModel(restoration)
        rule.runOnIdle {
            model.addDegreePlan()
            val id = model.user.value.degreePlans.single().id
            model.addTerm(id, PlanSeason.FALL, 2026)
            model.addTerm(id, PlanSeason.SPRING, 2027)
            model.duplicateDegree(id)
        }
        val (primary, copy) = model.user.value.degreePlans
        rule.onNodeWithText(copy.name).performScrollTo().performClick()
        rule.onAllNodesWithTag("add-course-button")[1].performScrollTo().performClick()
        rule.onNodeWithTag("add-course-field").performTextReplacement("ZZZZ 9999")
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText(copy.name).assertIsSelected()
        rule.onNodeWithTag("add-course-field").assert(hasText("ZZZZ 9999"))
        awaitTag("add-by-code")
        rule.onNodeWithTag("add-by-code").performClick()
        val plans = model.user.value.degreePlans
        assertEquals(primary, plans.first())
        assertTrue(plans.last().terms.first().courses.isEmpty())
        assertEquals(CourseKey("ZZZZ", "9999"), plans.last().terms.last().courses.single().key)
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

        // The fake term has no courses. Add by code should still use the other local listings.
        rule.runOnIdle { model.openTerm(Term("202810", "Fall 2027 Semester")) }
        awaitTag("add-by-code")
        assertEquals("202810", model.index.value?.term?.code)
        rule.onNodeWithTag("add-course-result").assertDoesNotExist()
        rule.onNodeWithText("Add CS 3000").assertExists()
        rule.onNodeWithText("The Fall 2027 catalog is unavailable.", substring = true).assertDoesNotExist()

        rule.onNodeWithTag("add-course-field").performTextReplacement("CS 2001")
        awaitTag("add-by-code")
        rule.onNodeWithTag("add-by-code").performClick()
        val lab = model.user.value.degreePlans.single().terms.single().courses.single()
        assertEquals("Lab for CS 2000", lab.title)
        assertEquals(1.0, lab.credits, 0.0)
        rule.onNodeWithText("Add CS 2001 to Fall 2027 for 1 credit.").assertExists()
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

        val duplicate = rule.onNodeWithText("Already in Fall 2026. Adding it again keeps both copies.")
        duplicate.assertExists()
        rule.onNodeWithTag("add-by-code").performClick()
        duplicate.assertExists()
        rule.onNodeWithText("Added ZZZZ 9999 to Fall 2026 (2 copies)").assertExists()
        assertEquals(2, model.user.value.degreePlans.last().terms.first().courses.count { it.key == CourseKey("ZZZZ", "9999") })

        rule.runOnIdle { model.updateDegree(copy.id) { it.copy(terms = it.terms.drop(1)) } }
        field.assertDoesNotExist()
        rule.runOnIdle { model.updateDegree(copy.id) { edited } }
        field.assertDoesNotExist()
        rule.onNodeWithText(copy.name).assertIsSelected()
        rule.runOnIdle { model.deleteDegree(copy.id) }
        rule.onNodeWithText(primary.name + " · primary").assertIsSelected()
    }
}
