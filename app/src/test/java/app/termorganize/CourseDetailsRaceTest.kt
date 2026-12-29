// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.RestrictionKind
import app.termorganize.core.model.SectionRestriction
import app.termorganize.data.CatalogStore
import app.termorganize.ui.AppModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CourseDetailsRaceTest {
    private val term = "202730"
    private val key = CourseKey("ITC", "1000")
    private val cpsCrn = "34087"
    private val cps = listOf(SectionRestriction(RestrictionKind.MUST, "Levels", listOf("CPS - Undergraduate Semester (UC)")))
    private val freshSeats = 77
    private val restrictionCalls = AtomicInteger()
    private val refreshFetched = AtomicBoolean()
    @Volatile private var refreshGate: CompletableDeferred<Unit>? = null
    private val compose = createAndroidComposeRule<MainActivity>()

    private val banner = FakeBannerRule {
        object : FakeBannerClient() {
            override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>): List<CourseSection> {
                refreshFetched.set(true)
                refreshGate?.await()
                return previous.map { it.copy(seatsRemaining = freshSeats) }
            }

            override suspend fun fetchRestrictions(term: String, crns: List<String>): Map<String, List<SectionRestriction>> =
                if (restrictionCalls.incrementAndGet() == 1) mapOf(cpsCrn to cps) else emptyMap()
        }
    }

    @get:Rule
    val launch = RuleChain.outerRule(banner).around(compose)

    @Test
    fun staleCourseDetailsRefreshCannotOverwriteNewerCatalog() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[AppModel::class.java] }
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.runOnIdle { model.index.value != null || model.error.value != null }
        }
        assertNull(model.status.value, model.error.value)

        val gate = CompletableDeferred<Unit>()
        val atSave = AtomicBoolean()
        val refreshed = AtomicBoolean()
        model.beforeCourseDetailsSave = {
            atSave.set(true)
            gate.await()
        }
        compose.runOnIdle { model.ensureCourseDetails(key) }
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { atSave.get() } }

        compose.runOnIdle { model.refreshCourse(key) { refreshed.set(true) } }
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { refreshFetched.get() } }
        Thread.sleep(500)
        gate.complete(Unit)
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { refreshed.get() } }

        val store = CatalogStore(File(compose.activity.application.filesDir, "catalogs"))
        val saved = store.load(term)?.sections.orEmpty().associateBy { it.crn }
        assertEquals(freshSeats, model.index.value?.section(cpsCrn)?.seatsRemaining)
        assertEquals(freshSeats, saved[cpsCrn]?.seatsRemaining)
    }

    @Test
    fun seatRefreshNeverLandsInATermOpenedWhileItWasRunning() {
        val fall = "202710"
        val shared = CourseKey("CS", "3000")
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[AppModel::class.java] }
        fun waitFor(condition: () -> Boolean) = compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle(condition) }
        fun open(code: String) {
            compose.runOnIdle { model.openTermCode(code) }
            waitFor { model.index.value?.term?.code == code }
        }
        waitFor { model.index.value != null || model.error.value != null }
        assertNull(model.status.value, model.error.value)

        // Once while Banner is still answering, and once while the answer is being saved.
        for (duringSave in listOf(false, true)) {
            open(fall)
            val gate = CompletableDeferred<Unit>()
            var waiting = false
            refreshFetched.set(false)
            if (duringSave) {
                refreshGate = null
                model.beforeSeatRefreshSave = { waiting = true; gate.await() }
            } else {
                refreshGate = gate
            }
            var result: List<CourseSection>? = emptyList()
            var done = false
            compose.runOnIdle { model.refreshCourse(shared) { result = it; done = true } }
            waitFor { if (duringSave) waiting else refreshFetched.get() }
            open(term)
            val before = model.sections(shared)
            gate.complete(Unit)
            waitFor { done }
            assertNull(result)
            assertEquals(term, model.index.value?.term?.code)
            assertEquals(before, model.sections(shared))
            val saved = CatalogStore(File(compose.activity.application.filesDir, "catalogs")).load(term)
            assertEquals(0, saved?.sections.orEmpty().count { it.courseKey == shared && it.seatsRemaining == freshSeats })
        }
    }
}
