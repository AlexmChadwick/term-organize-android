// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewModelScope
import app.termorganize.core.banner.BannerParsers
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.CpsRestriction
import app.termorganize.core.model.Requisite
import app.termorganize.core.model.RestrictionKind
import app.termorganize.core.model.SectionRestriction
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.data.CatalogStore
import app.termorganize.data.WidgetFiles
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.widget.WidgetScheduleData
import app.termorganize.ui.AppModel
import app.termorganize.ui.TermOrganizeRoot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.coroutines.CoroutineContext

/** Pause dispatched work at the boundary so the test can choose which job finishes first. */
private class PausedDispatcher : CoroutineDispatcher() {
    val tasks = ConcurrentLinkedDeque<Runnable>()
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks.addLast(block)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w1280dp-h900dp-mdpi")
class BackgroundWorkTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val work = PausedDispatcher()
    private val writes = PausedDispatcher()
    private lateinit var model: AppModel
    private var route by mutableStateOf("home")
    private val algorithms = CourseKey("CS", "3000")
    private val missing = CourseKey("TEST", "4000")
    private var restricted = emptySet<String>()
    private var failRefresh = false
    private var refreshGate: CompletableDeferred<Unit>? = null
    private var downloadedSubjects = emptyList<Subject>()
    @Volatile private var seatsDownloaded = false
    private var now = Instant.parse("2027-02-01T17:00:00Z")
    private val banner = BannerProvider {
        object : FakeBannerClient() {
            override suspend fun fetchRestrictions(term: String, crns: List<String>): Map<String, List<SectionRestriction>> =
                crns.also { seatsDownloaded = true }.filter { it in restricted }.associateWith {
                    listOf(SectionRestriction(RestrictionKind.MUST, "Levels", listOf("CPS - Undergraduate Semester (UC)")))
                }

            override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>): List<CourseSection> {
                refreshGate?.await()
                if (failRefresh) error("Offline")
                return previous
            }

            override suspend fun fetchSubjects(term: String): List<Subject> = downloadedSubjects

            override suspend fun fetchCourseInfo(
                course: CourseKey,
                term: String,
                subjects: suspend () -> BannerParsers.SubjectLookup,
            ): CourseInfo? = if (course != missing) null else CourseInfo(
                course, "Advanced", prerequisites = Requisite.course(CourseKey("TEST", "2000")), sourceTerm = term,
            )
        }
    }

    @Before fun loadCatalog() {
        model = AppModel(rule.activity.application, banner, work, writes) { now }
        rule.setContent { TermOrganizeRoot(model, route, {}, {}) }
        finishLatest()
        assertEquals("202730", model.term()?.code)
        finishWrites()
    }

    @After fun close() {
        model.viewModelScope.cancel()
    }

    private fun awaitWork(count: Int = 1) {
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { work.tasks.size >= count } }
    }

    private fun finishLatest() {
        awaitWork()
        rule.runOnIdle { work.tasks.removeLast().run() }
        rule.waitForIdle()
    }

    private fun finishWrites() {
        while (writes.tasks.isNotEmpty()) {
            rule.runOnIdle { writes.tasks.removeLast().run() }
        }
    }

    @Test fun wideSearchKeepsTheSelectedCourseWhenItsRestrictionNoteArrives() {
        val second = model.search("CS")!!.results[1].course.key
        restricted = model.sections(second).map { it.crn }.toSet()
        rule.runOnIdle { route = "search?q=CS" }
        finishLatest()
        val row = rule.onNodeWithTag("search-result-1")
        row.performClick().assertIsSelected()
        finishLatest() // Rebuild the index with the restriction, leaving the codes unchanged.
        finishLatest() // Run the same query on that index.
        assertEquals(CpsRestriction.SECTION_NOTE, CpsRestriction.courseNote(model.sections(second)))
        row.assertIsSelected()
    }

    @Test fun pendingQueryAfterAMissDoesNotAnnounceEmptyOrIndexedResults() {
        rule.runOnIdle { route = "search?q=zzzznotacourse" }
        finishLatest()
        val empty = rule.onNodeWithText("No courses match", substring = true)
        empty.assertExists()
        rule.onNodeWithTag("search-field").performTextReplacement("CS 3000")
        rule.mainClock.advanceTimeBy(200)
        awaitWork()
        empty.assertDoesNotExist()
        rule.onNodeWithText("Nothing in the main search", substring = true).assertDoesNotExist()
        rule.onNodeWithText("0 courses").assertDoesNotExist()
        finishLatest()
        rule.onNodeWithTag("search-result-0").assertExists()
    }

    @Test fun rapidTextChangesQueueOneScanAndClearingRunsImmediately() {
        rule.runOnIdle { route = "search" }
        finishLatest()
        rule.mainClock.autoAdvance = false
        try {
            val field = rule.onNodeWithTag("search-field")
            field.performTextReplacement("C")
            rule.mainClock.advanceTimeBy(96)
            field.performTextReplacement("CS")
            rule.mainClock.advanceTimeBy(96)
            assertEquals(0, work.tasks.size)
            rule.mainClock.advanceTimeBy(96)
            assertEquals(1, work.tasks.size)
            field.performTextReplacement("")
            rule.mainClock.advanceTimeBy(48)
            assertEquals(2, work.tasks.size)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun cachedOpenFinishingAfterANewerDownloadCannotTakeOver() {
        rule.runOnIdle { model.openTermCode("202710") }
        awaitWork()
        rule.runOnIdle { model.openTerm(Term("202610", "Fall 2025 Semester")) }
        awaitWork(2)
        finishLatest()
        assertEquals("202610", model.term()?.code)
        finishLatest()
        assertEquals("202610", model.term()?.code)
    }

    @Test fun choosingTheOpenTermInvalidatesAPendingSwitch() {
        val original = model.term()!!
        rule.runOnIdle { model.openTermCode("202710") }
        awaitWork()
        rule.runOnIdle { model.openTerm(original) }
        finishLatest()
        assertEquals(original, model.term())
    }

    @Test fun refreshCompletesAfterADownloadFailure() {
        failRefresh = true
        val callbacks = mutableListOf<List<CourseSection>?>()
        rule.runOnIdle { model.refreshCourse(algorithms) { callbacks.add(it) } }
        rule.waitUntil(timeoutMillis = 10_000) { rule.runOnIdle { model.error.value == "Offline" } }
        assertNull(callbacks.single())
    }

    @Test fun refreshCannotCopyDownloadedSeatsIntoAnotherTerm() {
        val gate = CompletableDeferred<Unit>()
        refreshGate = gate
        val callbacks = mutableListOf<List<CourseSection>?>()
        rule.runOnIdle {
            model.refreshCourse(algorithms) { callbacks.add(it) }
            model.openTermCode("202710")
        }
        finishLatest()
        val original = model.sections(algorithms)
        gate.complete(Unit)
        rule.waitUntil(timeoutMillis = 10_000) { rule.runOnIdle { callbacks.isNotEmpty() || work.tasks.isNotEmpty() } }
        if (work.tasks.isNotEmpty()) finishLatest()
        assertNull(callbacks.single())
        assertEquals(original, model.sections(algorithms))
    }

    @Test fun refreshCompletesWithoutApplyingSectionsWhenTheTermChangesDuringBuild() {
        val callbacks = mutableListOf<List<CourseSection>?>()
        rule.runOnIdle { model.refreshCourse(algorithms) { callbacks.add(it) } }
        awaitWork()
        rule.runOnIdle { model.openTermCode("202710") }
        awaitWork(2)
        finishLatest()
        finishLatest()
        assertEquals("202710", model.term()?.code)
        assertNull(callbacks.single())
    }

    @Test fun twoQuickTogglesLeaveTheNewestWidgetEvenIfOlderWorkIsDelayed() {
        val crns = model.index.value!!.catalog.sections.filter { section ->
            section.weeklyMeetings.any { !it.days.isEmpty }
        }.take(2).map { it.crn }
        rule.runOnIdle {
            val id = model.ensurePlan().id
            crns.forEach { model.toggleCrn(id, it) }
        }
        finishWrites()
        val saved = requireNotNull(WidgetFiles.load(rule.activity))
        assertEquals(crns.toSet(), saved.meetings.map { it.crn }.toSet())
    }

    @Test fun removingTheLastSectionClearsTheWidget() {
        val crn = model.index.value!!.catalog.sections.first { it.weeklyMeetings.isNotEmpty() }.crn
        val id = rule.runOnIdle { model.ensurePlan().id }
        rule.runOnIdle { model.toggleCrn(id, crn) }
        finishWrites()
        assertTrue(WidgetFiles.load(rule.activity) != null)
        rule.runOnIdle { model.toggleCrn(id, crn) }
        finishWrites()
        assertNull(WidgetFiles.load(rule.activity))
    }

    @Test fun browsingAnotherTermKeepsTheActiveTermOnTheWidget() {
        val crn = model.index.value!!.catalog.sections.first { it.weeklyMeetings.isNotEmpty() }.crn
        rule.runOnIdle { model.toggleCrn(model.ensurePlan().id, crn) }
        finishWrites()
        val before = requireNotNull(WidgetFiles.load(rule.activity))
        assertEquals("202730", before.termCode)
        rule.runOnIdle { model.openTermCode("202710") }
        finishLatest()
        finishWrites()
        val after = requireNotNull(WidgetFiles.load(rule.activity))
        assertEquals("202730", after.termCode)
        assertEquals(before.meetings, after.meetings)
    }

    @Test fun widgetLoadsTheActiveTermWhenAnotherTermIsOpen() {
        now = Instant.parse("2026-10-15T16:00:00Z")
        val fall = LogicTests.bundledCatalog("202710")
        val crn = fall.sections.first { section -> section.weeklyMeetings.any { !it.days.isEmpty } }.crn
        rule.runOnIdle {
            model.update {
                it.copy(plans = listOf(SchedulePlan(name = "Fall", termCode = "202710", isPrimary = true, selectedCRNs = listOf(crn))))
            }
            model.publishWidget()
        }
        awaitWork()
        finishLatest()
        finishWrites()
        assertEquals("202730", model.term()?.code)
        val saved = requireNotNull(WidgetFiles.load(rule.activity))
        assertEquals("202710", saved.termCode)
        assertEquals(setOf(crn), saved.meetings.map { it.crn }.toSet())
    }

    @Test fun deletingThePrimaryScheduleClearsTheWidget() {
        val crn = model.index.value!!.catalog.sections.first { it.weeklyMeetings.isNotEmpty() }.crn
        val id = rule.runOnIdle { model.ensurePlan().id }
        rule.runOnIdle { model.toggleCrn(id, crn) }
        finishWrites()
        assertTrue(WidgetFiles.load(rule.activity) != null)
        rule.runOnIdle { model.deleteSchedule(id) }
        finishWrites()
        assertNull(WidgetFiles.load(rule.activity))
    }

    @Test fun aCopyLeftByAnInterruptedWidgetSaveDoesNotStayBehind() {
        val leftover = File(rule.activity.filesDir, "widget-schedule.json.tmp")
        val data = WidgetScheduleData(1, "202730", "Spring", "First", meetings = emptyList())
        leftover.writeText("partial")
        WidgetFiles.save(rule.activity, data)
        assertFalse(leftover.exists())
        leftover.writeText("partial")
        WidgetFiles.save(rule.activity, null)
        assertFalse(leftover.exists())
    }

    @Test fun courseRefreshDuringATermRefreshDoesNotOverwriteTheDownload() {
        val marker = Subject("ZZZZ", "Downloaded")
        downloadedSubjects = listOf(marker)
        val callbacks = mutableListOf<List<CourseSection>?>()
        rule.runOnIdle { model.openTerm(model.term()!!, refresh = true) }
        awaitWork() // The download is saved or ready to save, and its index build is held.
        rule.runOnIdle { model.refreshCourse(algorithms) { callbacks.add(it) } }
        rule.waitUntil(timeoutMillis = 10_000) { seatsDownloaded }
        // Give the course refresh time to save and queue its own build if nothing holds it back.
        val deadline = System.nanoTime() + 2_000_000_000L
        while (work.tasks.size < 2 && System.nanoTime() < deadline) {
            Thread.sleep(20)
            rule.waitForIdle()
        }
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.runOnIdle {
                work.tasks.pollFirst()?.run()
                callbacks.isNotEmpty()
            }
        }
        val stored = CatalogStore(File(rule.activity.filesDir, "catalogs")).load("202730")
        assertEquals(listOf(marker), stored?.subjects)
    }

    @Test fun aSupersededSeatRefreshSaysToRefreshAgain() {
        rule.runOnIdle { route = "course/CS/3000" }
        rule.onNodeWithText("Refresh seats").performScrollTo().performClick()
        awaitWork()
        rule.runOnIdle { model.openTermCode("202710") }
        awaitWork(2)
        finishLatest()
        finishLatest()
        rule.onNodeWithText("Seats were not updated", substring = true).assertExists()
    }

    @Test fun widgetReadersSeeOneCompleteVersionDuringReplacement() {
        val data = WidgetScheduleData(1, "202730", "Spring", "First", meetings = emptyList())
        WidgetFiles.save(rule.activity, data)
        val file = File(rule.activity.filesDir, "widget-schedule.json")
        val original = file.readText()
        file.inputStream().use { reader ->
            WidgetFiles.save(rule.activity, data.copy(planName = "Second"))
            assertEquals(original, reader.readBytes().decodeToString())
        }
        assertEquals("Second", WidgetFiles.load(rule.activity)?.planName)
    }

    @Test fun generationSurvivesLeavingAndReenteringSchedule() {
        rule.runOnIdle {
            model.addToPlan(algorithms)
            route = "schedule"
        }
        rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
        awaitWork()
        rule.onNodeWithText("Home").performClick()
        rule.onNodeWithText("Search the catalog").assertExists()
        rule.onNodeWithText("Schedule").performClick()
        rule.onNodeWithText("Generating…").assertIsNotEnabled()
        finishLatest()
        assertTrue(rule.onAllNodesWithTag("schedule-option").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun latePrerequisitesRemoveAnInvalidScheduleMove() {
        val row = DegreePlanCourse.of(missing, "Advanced", 4.0)
        val degree = DegreePlan(
            name = "Plan", isPrimary = true,
            terms = listOf(
                DegreePlanTerm(season = PlanSeason.SPRING, year = 2027, courses = listOf(row)),
                DegreePlanTerm(season = PlanSeason.FALL, year = 2027),
            ),
        )
        rule.runOnIdle {
            model.addToPlan(algorithms)
            model.addToPlan(missing)
            model.update { it.copy(degreePlans = listOf(degree)) }
            route = "schedule"
        }
        rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
        finishLatest()
        val move = rule.onNodeWithText("Move TEST 4000 to", substring = true)
        move.assertExists()
        rule.runOnIdle { model.refreshCourseInfo(degree) }
        rule.waitUntil(timeoutMillis = 10_000) { rule.runOnIdle { missing in model.courseInfo.value.infos } }
        assertTrue(model.scheduleMoves(listOf(missing)).isEmpty())
        move.assertDoesNotExist()
    }
}
