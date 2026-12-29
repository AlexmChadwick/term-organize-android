// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.work.ListenableWorker
import androidx.test.platform.app.InstrumentationRegistry
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.data.CatalogStore
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.WatchItem
import app.termorganize.logic.watchlist.newWatchItem
import app.termorganize.ui.AppModel
import app.termorganize.work.checkWatchedSeats
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Drives the real models, store, worker check and screens together against a fake Banner. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class WatchlistIntegrationTest {
    private val fall = "202710"
    private val spring = "202730"
    private val key = CourseKey("CS", "3000")
    private val full = CourseSection("12345", key.subject, key.number, seatsRemaining = 0, seatCapacity = 30)
    private val open = full.copy(seatsRemaining = 4)
    private val fallWatch = newWatchItem(full, "Course", fall).copy(addedAt = 1)
    private val springWatch = fallWatch.copy(termCode = spring)

    @Volatile private var refresh: suspend (List<CourseSection>) -> List<CourseSection> = { it }
    private val banner = object : FakeBannerClient() {
        override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>) = refresh(previous)
    }
    private val seats = BannerProvider {
        object : FakeBannerClient() {
            override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>) = listOf(open)
        }
    }
    private val database = object : ExternalResource() {
        override fun before() {
            System.setProperty("termorganize.dbname", "watchlist-integration-${System.nanoTime()}.db")
        }
        override fun after() { System.clearProperty("termorganize.dbname") }
    }
    private val rule = createAndroidComposeRule<MainActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(database).around(FakeBannerRule { banner }).around(rule)

    private val app get() = rule.activity.application as TermOrganizeApp
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private lateinit var model: AppModel

    @Before fun loadCatalog() {
        model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        waitFor { model.index.value != null || model.error.value != null }
        assertNull(model.error.value)
        openTerm(fall)
    }

    private fun waitFor(condition: () -> Boolean) = rule.waitUntil(60_000) { rule.runOnIdle(condition) }

    private fun openTerm(code: String) {
        rule.runOnIdle { model.openTermCode(code) }
        waitFor { model.index.value?.term?.code == code }
    }

    private fun setWatches(vararg items: WatchItem) {
        rule.runOnIdle { model.update { it.copy(watchlist = items.toList()) } }
        waitFor { app.users.document.value?.data?.watchlist == items.toList() }
    }

    private fun check() = runBlocking { checkWatchedSeats(app, seats) }
    private fun stored(): UserData = app.users.document.value!!.data

    /** What Android does with a tapped alert while the app is already open. */
    private fun MainActivity.showLink(url: String) {
        val launched = intent
        InstrumentationRegistry.getInstrumentation()
            .callActivityOnNewIntent(this, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        // ActivityScenario finds its activity by the launch intent and would wait forever to close it.
        intent = launched
    }

    @Test fun refreshThatFinishesAfterATermSwitchIsDiscarded() {
        val gate = CompletableDeferred<Unit>()
        refresh = { previous -> gate.await(); previous.map { it.copy(seatsRemaining = 77) } }
        var result: List<CourseSection>? = emptyList()
        var done = false
        rule.runOnIdle { model.refreshCourse(key) { result = it; done = true } }
        openTerm(spring)
        val before = model.sections(key)
        gate.complete(Unit)
        waitFor { done }
        assertNull(result)
        assertEquals(spring, model.index.value?.term?.code)
        assertEquals(before, model.sections(key))
    }

    @Test fun termSwitchDuringTheSaveKeepsTheNewTermOpen() {
        refresh = { previous -> previous.map { it.copy(seatsRemaining = 77) } }
        val gate = CompletableDeferred<Unit>()
        var saving = false
        model.beforeSeatRefreshSave = { saving = true; gate.await() }
        var done = false
        rule.runOnIdle { model.refreshCourse(key) { done = true } }
        waitFor { saving }
        openTerm(spring)
        val before = model.sections(key)
        gate.complete(Unit)
        waitFor { done }
        assertEquals(spring, model.index.value?.term?.code)
        assertEquals(before, model.sections(key))
        val catalogs = CatalogStore(File(app.filesDir, "catalogs"))
        assertTrue(catalogs.load(spring)?.sections.orEmpty().none { it.courseKey == key && it.seatsRemaining == 77 })
    }

    @Test fun failedRefreshStillReportsCompletion() {
        refresh = { error("Offline") }
        var done = false
        rule.runOnIdle { model.refreshCourse(key) { assertNull(it); done = true } }
        waitFor { done }
        // The screen shows its normal label again after the same failure.
        rule.runOnIdle { rule.activity.showLink("termorganize://course/$fall/CS/3000") }
        rule.onNodeWithText("Refresh seats").performScrollTo().performClick()
        rule.waitUntil(60_000) { rule.onAllNodesWithText("Refresh seats").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun secondModelKeepsRemovalsAndAdditionsFromTheFirst() {
        setWatches(fallWatch)
        val other = rule.runOnIdle { AppModel(app, BannerProvider { banner }) }
        waitFor { other.user.value.watchlist == listOf(fallWatch) }

        rule.runOnIdle {
            model.removeWatch(fallWatch.id)
            // The second model still shows the watch when it saves this unrelated setting.
            other.setAppPreferences { it.copy(showWeekends = !it.showWeekends) }
        }
        val weekends = !UserData().preferences.showWeekends
        waitFor { model.user.value.preferences.showWeekends == weekends && other.user.value.watchlist.isEmpty() }
        assertTrue(stored().watchlist.isEmpty())

        rule.runOnIdle {
            model.update { it.copy(watchlist = listOf(springWatch)) }
            other.setAppPreferences { it.copy(showWeekends = !it.showWeekends) }
        }
        waitFor { other.user.value.watchlist == listOf(springWatch) && model.user.value == other.user.value }
        assertEquals(model.user.value, stored())
    }

    @Test fun openingWhileNotificationsAreOffAlertsAfterTheyAreAllowed() {
        setWatches(fallWatch)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(ListenableWorker.Result.success(), check())
        assertEquals(listOf(fallWatch), stored().watchlist)

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.setNotificationsEnabled(false)
        check()
        assertEquals(listOf(fallWatch), stored().watchlist)

        notifications.setNotificationsEnabled(true)
        check()
        assertEquals(4, stored().watchlist.single().lastSeatsRemaining)
        assertNotNull(notifications.getNotification("watch-seats-$fall-12345", 0))
        check()
        assertEquals(1, notifications.size())
    }

    @Test fun alertOpensItsOwnTermAndRemovalClearsOnlyThatWatch() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        setWatches(fallWatch, springWatch)
        check()
        val links = listOf(fall, spring).map { term ->
            val posted = notifications.getNotification("watch-seats-$term-12345", 0)
            shadowOf(posted.contentIntent).savedIntent
        }
        assertEquals(
            listOf("termorganize://section/$fall/12345", "termorganize://section/$spring/12345"),
            links.map { it.dataString },
        )
        assertEquals(MainActivity::class.java.name, links.first().component?.className)

        rule.runOnIdle { model.removeWatch(fallWatch.id) }
        waitFor { notifications.size() == 1 }
        assertNotNull(notifications.getNotification("watch-seats-$spring-12345", 0))
    }

    @Test fun sectionLinkSwitchesToItsTermEachTimeItIsOpened() {
        openTerm(spring)
        val crn = model.index.value!!.catalog.sections.first().crn
        openTerm(fall)
        repeat(2) {
            rule.runOnIdle { rule.activity.showLink("termorganize://section/$spring/$crn") }
            waitFor { model.index.value?.term?.code == spring }
            rule.waitUntil(60_000) {
                rule.onAllNodesWithText("CRN $crn · opened from link").fetchSemanticsNodes().isNotEmpty()
            }
            openTerm(fall)
            rule.onNodeWithText("Home").performClick()
        }
        rule.runOnIdle { rule.activity.showLink("termorganize://section/999999/$crn") }
        rule.onNodeWithText("CRN $crn is in 999999.").assertExists()
        assertEquals(fall, model.index.value?.term?.code)
    }

    @Test fun watchScreenNamesEachTermAndLinksToNotificationSettings() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        setWatches(fallWatch, springWatch)
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Seat alerts").performClick()
        rule.onNodeWithText("Open notification settings").performClick()
        val started = generateSequence { shadowOf(app).nextStartedActivity }.map { it.action }.toList()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started.last())
        for (term in listOf(fall, spring)) {
            rule.onNodeWithContentDescription("Stop watching CS 3000, CRN 12345, ${model.termLabel(term)}").assertExists()
        }

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        rule.onAllNodesWithText("Open notification settings").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
    }

    @Test fun importReplacesTheWatchlistEverywhere() {
        setWatches(fallWatch.copy(lastSeatsRemaining = 9, lastCheckedAt = 99))
        val backup = UserData(watchlist = listOf(fallWatch.copy(lastCheckedAt = 5)))
        val uri = Uri.parse("content://test/backup.json")
        shadowOf(app.contentResolver).registerInputStream(uri, UserJson.encode(backup).byteInputStream())
        rule.runOnIdle { model.importUser(uri) }
        waitFor { stored().watchlist == backup.watchlist }
        rule.runOnIdle { model.rememberSearch("algorithms") }
        waitFor { stored().searchHistory == listOf("algorithms") }
        assertEquals(backup.watchlist, stored().watchlist)
        assertEquals(stored(), model.user.value)
    }
}
