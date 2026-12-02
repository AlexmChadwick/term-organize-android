// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.BannerParsers
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseInfo
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.CpsRestriction
import app.termorganize.core.model.RestrictionKind
import app.termorganize.core.model.SectionRestriction
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.data.CatalogStore
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BundledCourseRestrictionsTest {
    private val term = Term("202730", "Fixture term")
    private val course = Course("ITC", "1000", "Fixture course", detailsLoaded = true)
    private val unknown = CourseSection(
        crn = "30001", subject = course.subject, number = course.number, title = course.title,
    )
    private val open = unknown.copy(crn = "30002", restrictions = emptyList())
    private val cps = listOf(SectionRestriction(RestrictionKind.MUST, "Levels", listOf("CPS - Undergraduate Semester (UC)")))
    private val detailsCalls = AtomicInteger()
    private val restrictionCalls = CopyOnWriteArrayList<Pair<String, List<String>>>()
    private lateinit var store: CatalogStore
    private val compose = createAndroidComposeRule<MainActivity>()

    private val seedCatalog = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                store = CatalogStore(File(context.filesDir, "catalogs"))
                store.save(
                    TermCatalog(
                        term = term,
                        sectionsUpdatedAt = 4_000_000_000.0,
                        courses = listOf(course),
                        sections = listOf(unknown, open),
                    ),
                )
                base.evaluate()
            }
        }
    }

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
                restrictionCalls += term to crns
                return mapOf(unknown.crn to cps)
            }
        }
    }

    @get:Rule
    val launch = RuleChain.outerRule(seedCatalog).around(banner).around(compose)

    @Test
    fun openingCourseWithLoadedDetailsFetchesAndCachesOnlyUnknownRestrictions() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[AppModel::class.java] }
        compose.waitUntil(60_000) { model.index.value?.course(course.key)?.detailsLoaded == true }
        compose.runOnIdle {
            assertNull(model.index.value?.section(unknown.crn)?.restrictions)
            model.ensureCourseDetails(course.key)
        }
        compose.waitUntil(60_000) { model.index.value?.section(unknown.crn)?.restrictions == cps }

        assertEquals(listOf(term.code to listOf(unknown.crn)), restrictionCalls.toList())
        assertEquals(0, detailsCalls.get())
        assertEquals(open, model.index.value?.section(open.crn))
        assertEquals(CpsRestriction.SOME_NOTE, CpsRestriction.courseNote(model.index.value!!.sections(course.key)))
        assertEquals(cps, store.load(term.code)?.sections?.single { it.crn == unknown.crn }?.restrictions)
    }
}
