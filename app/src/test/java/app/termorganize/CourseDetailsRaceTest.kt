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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    private val compose = createAndroidComposeRule<MainActivity>()

    private val banner = FakeBannerRule {
        object : FakeBannerClient() {
            override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>): List<CourseSection> {
                refreshFetched.set(true)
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
        compose.runOnIdle {
            assertTrue(model.isLoadingCourseDetails(term, key))
            assertFalse(model.isLoadingCourseDetails("202710", key))
        }

        compose.runOnIdle { model.refreshCourse(key) { refreshed.set(true) } }
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { refreshFetched.get() } }
        Thread.sleep(500)
        gate.complete(Unit)
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { refreshed.get() } }
        compose.runOnIdle { assertFalse(model.isLoadingCourseDetails(term, key)) }

        val store = CatalogStore(File(compose.activity.application.filesDir, "catalogs"))
        val saved = store.load(term)?.sections.orEmpty().associateBy { it.crn }
        assertEquals(freshSeats, model.index.value?.section(cpsCrn)?.seatsRemaining)
        assertEquals(freshSeats, saved[cpsCrn]?.seatsRemaining)
    }
}
