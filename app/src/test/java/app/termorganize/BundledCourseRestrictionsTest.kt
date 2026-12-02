// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.BannerParsers
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CpsRestriction
import app.termorganize.core.model.RestrictionKind
import app.termorganize.core.model.SectionRestriction
import app.termorganize.data.CatalogStore
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BundledCourseRestrictionsTest {
    private val term = "202730"
    private val key = CourseKey("ITC", "1000")
    private val cpsCrn = "34087"
    private val siblingCrn = "36864"
    private val cps = listOf(SectionRestriction(RestrictionKind.MUST, "Levels", listOf("CPS - Undergraduate Semester (UC)")))
    private val detailsCalls = AtomicInteger()
    private val restrictionCalls = CopyOnWriteArrayList<Pair<String, Set<String>>>()
    private val compose = createAndroidComposeRule<MainActivity>()

    private val banner = FakeBannerRule {
        object : FakeBannerClient() {
            override suspend fun fetchCourseInfo(
                course: CourseKey,
                term: String,
                subjects: suspend () -> BannerParsers.SubjectLookup,
            ): CourseInfo? {
                detailsCalls.incrementAndGet()
                return null
            }

            override suspend fun fetchRestrictions(term: String, crns: List<String>): Map<String, List<SectionRestriction>> {
                restrictionCalls += term to crns.toSet()
                return when (restrictionCalls.size) {
                    1 -> mapOf(cpsCrn to cps)
                    else -> mapOf(siblingCrn to emptyList())
                }
            }
        }
    }

    @get:Rule
    val launch = RuleChain.outerRule(banner).around(compose)

    @Test
    fun openingCourseWithLoadedDetailsFetchesAndCachesOnlyUnknownRestrictions() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[AppModel::class.java] }
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.runOnIdle { model.index.value != null || model.error.value != null }
        }
        assertNull(model.status.value, model.error.value)
        assertEquals(term, model.index.value?.term?.code)
        assertEquals(true, model.index.value?.course(key)?.detailsLoaded)
        assertNull(model.index.value?.section(cpsCrn)?.restrictions)
        assertNull(model.index.value?.section(siblingCrn)?.restrictions)

        compose.runOnIdle { model.ensureCourseDetails(key) }
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.runOnIdle { model.index.value?.section(cpsCrn)?.restrictions == cps }
        }
        assertEquals(CpsRestriction.SOME_NOTE, CpsRestriction.courseNote(model.index.value!!.sections(key)))
        assertNull(model.index.value?.section(siblingCrn)?.restrictions)

        compose.runOnIdle { model.ensureCourseDetails(key) }
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.runOnIdle {
                model.index.value?.section(siblingCrn)?.restrictions == emptyList<SectionRestriction>()
            }
        }
        assertEquals(
            listOf(term to setOf(cpsCrn, siblingCrn), term to setOf(siblingCrn)),
            restrictionCalls.toList(),
        )
        assertEquals(0, detailsCalls.get())
        assertEquals(CpsRestriction.SOME_NOTE, CpsRestriction.courseNote(model.index.value!!.sections(key)))
        val store = CatalogStore(File(compose.activity.application.filesDir, "catalogs"))
        val saved = store.load(term)?.sections.orEmpty().associateBy { it.crn }
        assertEquals(cps, saved[cpsCrn]?.restrictions)
        assertEquals(emptyList<SectionRestriction>(), saved[siblingCrn]?.restrictions)
    }
}
