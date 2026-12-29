// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.BannerClient
import app.termorganize.core.banner.BannerSection
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.data.CatalogStore
import app.termorganize.ui.AppModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CompletableDeferred
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Slow, failed, and unsaved catalog refreshes must leave the open term and its file intact. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CatalogRefreshAppModelTest {
    private val termA = "202730"
    private val termB = Term("202710", "Fall 2026 Semester")
    private val downloaded = Term("202630", "Spring 2026 Semester")
    private val key = CourseKey("ITC", "1000")
    private val freshSeats = 77
    private val seatCalls = AtomicInteger()
    private val downloadCalls = AtomicInteger()
    private val seatGate = CompletableDeferred<Unit>()
    private val downloadGate = CompletableDeferred<Unit>()
    private var client: () -> BannerClient = { fake }

    private val fake = object : FakeBannerClient() {
        override suspend fun refreshCourse(term: String, key: CourseKey, previous: List<CourseSection>): List<CourseSection> {
            seatCalls.incrementAndGet()
            seatGate.await()
            return previous.map { it.copy(seatsRemaining = freshSeats) }
        }

        override suspend fun fetchAllSections(term: String, pageSize: Int, onProgress: (Int, Int) -> Unit): List<BannerSection> {
            downloadCalls.incrementAndGet()
            downloadGate.await()
            return listOf(BannerSection(term = term, courseReferenceNumber = "1", subject = "CS", courseNumber = "3000"))
        }
    }

    /** A directory in the way of the term list makes its save fail at startup. */
    private val blockedTermList = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                block("remote-terms.json")
                base.evaluate()
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val launch: RuleChain = RuleChain.outerRule(FakeBannerRule { client() }).around(blockedTermList).around(compose)

    private fun directory() = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "catalogs")
    private fun block(name: String) = assertTrue(File(directory(), "$name/in-the-way").mkdirs())
    private fun saved(term: String) = CatalogStore(directory()).load(term)
    private fun waitFor(condition: () -> Boolean) =
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle(condition) }

    private fun openModel(): AppModel {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[AppModel::class.java] }
        waitFor { model.index.value != null && model.otherTerms.value.isNotEmpty() }
        return model
    }

    @Test fun unsavedTermListStillFillsTheMenu() {
        val model = openModel()
        assertEquals(listOf("202730", "202710"), model.otherTerms.value.map { it.code })
        assertEquals(termA, model.index.value?.term?.code)
        assertEquals(emptyList<Term>(), CatalogStore(directory()).loadRemoteTerms())
    }

    @Test fun lateSeatResultUpdatesItsOwnTermOnly() {
        val model = openModel()
        compose.runOnIdle { model.refreshCourse(key) }
        waitFor { seatCalls.get() == 1 }
        compose.runOnIdle { model.openTerm(termB) }
        waitFor { model.index.value?.term?.code == termB.code }
        val before = model.index.value

        seatGate.complete(Unit)
        waitFor { model.refreshingSeats.value.isEmpty() }
        assertTrue("The other term stays open and unchanged", model.index.value === before)
        assertNull("Nothing was written to the other term", saved(termB.code))
        val sections = saved(termA)!!.sections.filter { it.courseKey == key }
        assertTrue(sections.isNotEmpty() && sections.all { it.seatsRemaining == freshSeats })

        compose.runOnIdle { model.openTermCode(termA) }
        waitFor { model.index.value?.term?.code == termA }
        assertTrue(model.sections(key).all { it.seatsRemaining == freshSeats })
    }

    @Test fun lateDownloadDoesNotReplaceANewerChoice() {
        val model = openModel()
        compose.runOnIdle { model.openTerm(downloaded) }
        waitFor { downloadCalls.get() == 1 }
        compose.runOnIdle { model.openTerm(termB) }
        waitFor { model.index.value?.term?.code == termB.code }
        downloadGate.complete(Unit)
        waitFor { saved(downloaded.code) != null }
        compose.waitForIdle()
        assertEquals(termB.code, model.index.value?.term?.code)
        assertEquals("", model.syncLabel.value)
    }

    @Test fun failedSeatSaveKeepsTheIndexAndCanBeRetried() {
        val model = openModel()
        val before = model.index.value
        val name = CatalogStore.fileName(termA)
        block(name)
        seatGate.complete(Unit)
        compose.runOnIdle { model.refreshCourse(key) }
        waitFor { seatCalls.get() == 1 && model.refreshingSeats.value.isEmpty() }
        assertTrue(model.index.value === before)

        assertTrue(File(directory(), name).deleteRecursively())
        compose.runOnIdle { model.refreshCourse(key) }
        waitFor { seatCalls.get() == 2 && model.refreshingSeats.value.isEmpty() }
        assertTrue(model.sections(key).all { it.seatsRemaining == freshSeats })
        assertNotNull(saved(termA))
    }

    @Test fun failedDownloadSaveKeepsTheOpenTerm() {
        val model = openModel()
        val before = model.index.value
        block(CatalogStore.fileName(downloaded.code))
        downloadGate.complete(Unit)
        val errors = mutableListOf<String>()
        compose.runOnIdle { model.clearError(); model.openTerm(downloaded) }
        waitFor { model.error.value?.let(errors::add); errors.any { downloaded.name in it } }
        assertTrue(model.index.value === before)
        assertEquals("", model.syncLabel.value)
    }

    @Test fun duplicateSeatTapsShareOneRequest() {
        val model = openModel()
        compose.runOnIdle { repeat(2) { model.refreshCourse(key) } }
        waitFor { seatCalls.get() == 1 }
        assertEquals(setOf(termA to key), model.refreshingSeats.value)
        seatGate.complete(Unit)
        waitFor { model.refreshingSeats.value.isEmpty() }
        assertEquals(1, seatCalls.get())
    }

    @Test fun inconclusiveBannerAnswersKeepSavedSectionsAfterReopening() {
        val model = openModel()
        val before = model.sections(key)
        assertTrue(before.isNotEmpty())
        val answers = listOf(
            """{"success":true,"totalCount":0,"data":[]}""",
            """{"success":true,"totalCount":1,"data":[{"courseReferenceNumber":"9","subject":"ITC","courseNumber":"1000L"}]}""",
            """{"success":true,"totalCount":2,"data":[{"courseReferenceNumber":"9","subject":"ITC","courseNumber":"1000"}]}""",
        )
        for (answer in answers) {
            val searches = AtomicInteger()
            client = {
                BannerClient(HttpClient(OkHttp) {
                    engine {
                        addInterceptor { chain ->
                            if (chain.request().url.pathSegments.last() == "searchResults") searches.incrementAndGet()
                            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                                .header("Set-Cookie", "session=test").body(answer.toResponseBody()).build()
                        }
                    }
                })
            }
            compose.runOnIdle { model.refreshCourse(key) }
            waitFor { searches.get() > 0 && model.refreshingSeats.value.isEmpty() }
            assertEquals(answer, before, model.sections(key))
            compose.runOnIdle { model.openTerm(termB) }
            waitFor { model.index.value?.term?.code == termB.code }
            compose.runOnIdle { model.openTermCode(termA) }
            waitFor { model.index.value?.term?.code == termA }
            assertEquals(answer, before, model.sections(key))
        }
    }
}
