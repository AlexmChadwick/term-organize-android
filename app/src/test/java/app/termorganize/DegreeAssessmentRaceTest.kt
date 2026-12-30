// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanFeasibility
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.offering.OfferingHistory
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.ui.rememberDegreeAssessment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DegreeAssessmentRaceTest {
    @get:Rule val compose = createComposeRule()

    private val term = DegreePlanTerm(
        season = PlanSeason.SUMMER_A, year = 2027,
        courses = listOf("3000", "3001").map { DegreePlanCourse.of(CourseKey("CS", it), "Course", 4.0) },
    )
    private val original = DegreePlan(name = "Plan", terms = listOf(term))
    private val current = OfferingHistory(checkedTerms = listOf("202650"))
    private val clear = DegreePlanFeasibility.Report(emptyList())
    private val clash = DegreePlanFeasibility.Report(
        listOf(
            DegreePlanFeasibility.TermReport(
                term.id, term.name,
                listOf(DegreePlanFeasibility.Problem("clash", null, null, DegreePlanFeasibility.Kind.TimeClash, "Overlap")),
                emptyList(),
            ),
        ),
    )

    @Test fun lateResultsAfterAnEditCannotRestoreTheClash() {
        // Keep the plan ID, updatedAt and semester ID unchanged.
        checkReverseCompletion(original.copy(terms = listOf(term.copy(courses = term.courses.take(1)))))
    }

    @Test fun lateResultsAfterAPlanSwitchCannotRestoreTheClash() {
        checkReverseCompletion(original.copy(id = "other"))
    }

    private fun checkReverseCompletion(next: DegreePlan) {
        var selected by mutableStateOf(original)
        val release = CompletableDeferred<Unit>()
        val cancelled = mutableSetOf<String>()
        suspend fun delayOldRequest(name: String) {
            // A disk read can finish even after its caller is cancelled.
            withContext(NonCancellable) { release.await() }
            if (!currentCoroutineContext().isActive) cancelled += name
        }

        lateinit var visible: Pair<OfferingHistory, DegreePlanFeasibility.Report?>
        compose.setContent {
            val result = rememberDegreeAssessment(
                selected, null, emptyList(),
                loadOffering = { plan, _ ->
                    if (plan == original) {
                        delayOldRequest("history")
                        OfferingHistory(checkedTerms = listOf("202550"))
                    } else current
                },
                assess = { plan, _, _, history ->
                    if (plan == original) delayOldRequest("report")
                    if (history == current) clear else clash
                },
            )
            SideEffect { visible = result }
        }
        compose.runOnIdle { selected = next }
        compose.runOnIdle {
            assertEquals(current to clear, visible)
            release.complete(Unit)
        }
        compose.runOnIdle {
            assertEquals(setOf("history", "report"), cancelled)
            assertEquals(current to clear, visible)
        }
    }

    @Test fun aDisplayedReportIsClearedWhileItsNewInputsAreBeingChecked() {
        val combined = Term("202750", "Summer 2027")
        val catalog = TermCatalog(term = combined)
        var open by mutableStateOf(CatalogIndex.build(catalog))
        var posted by mutableStateOf(listOf(combined))
        val history = CompletableDeferred<OfferingHistory>()
        val updated = CompletableDeferred<DegreePlanFeasibility.Report>()
        var visible: DegreePlanFeasibility.Report? = null
        compose.setContent {
            val result = rememberDegreeAssessment(
                original, open, posted,
                loadOffering = { _, _ -> history.await() },
                assess = { _, index, terms, input ->
                    when {
                        index?.catalog?.generatedAt == 1.0 -> clear
                        terms.size > 1 -> updated.await()
                        input == current -> clear
                        else -> clash
                    }
                },
            )
            SideEffect { visible = result.second }
        }
        compose.runOnIdle {
            assertEquals(clash, visible)
            history.complete(current)
        }
        compose.runOnIdle {
            assertEquals(clear, visible)
            posted = posted + Term("202740", "Summer 1 2027")
        }
        compose.runOnIdle {
            assertNull(visible)
            open = CatalogIndex.build(catalog.copy(generatedAt = 1.0))
        }
        compose.runOnIdle {
            assertEquals(clear, visible)
            updated.complete(clash)
        }
        compose.runOnIdle { assertEquals(clear, visible) }
    }
}
