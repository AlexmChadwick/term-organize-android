// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.data.CatalogStore
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.ui.AppModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class SectionCreditAppModelTest {
    @get:Rule(order = 0) val fakeBanner = FakeBannerRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    private val readings = CourseKey("CS", "8982")
    private val term = Term("209910", "Fall 2098 Semester")

    private fun openedModel(): AppModel {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { model.index.value != null } }
        CatalogStore(File(rule.activity.application.filesDir, "catalogs")).save(TermCatalog(
            term = term,
            courses = listOf(Course("CS", "8982", "Readings", minCredits = 1.0, maxCredits = 8.0, creditHours = 4.0)),
            sections = listOf(
                CourseSection("11111", "CS", "8982", creditHourLow = 2.0, creditHourHigh = 5.0),
                CourseSection("22222", "CS", "8982", creditHours = 3.0),
                CourseSection("33333", "CS", "8982"),
            ),
        ))
        rule.runOnIdle { model.openTerm(term) }
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { model.index.value?.term?.code == term.code } }
        return model
    }

    @Test fun pinnedRowsStartAndStayInsideTheirSectionLimits() {
        val model = openedModel()
        fun rows() = rule.runOnIdle {
            model.user.value.plans.single().courses.map { listOf(it.credits, it.creditLow, it.creditHigh) }
        }
        rule.runOnIdle { for (crn in listOf("11111", "22222", "33333")) model.addToPlan(readings, crn) }
        assertEquals(listOf(listOf(2.0, 2.0, 5.0), listOf(3.0, null, null), listOf(4.0, 1.0, 8.0)), rows())

        val planId = rule.runOnIdle { model.user.value.plans.single().id }
        rule.runOnIdle { for (row in 0..2) model.setScheduleCredits(planId, row, 7.0) }
        assertEquals(listOf(listOf(5.0, 2.0, 5.0), listOf(3.0, null, null), listOf(7.0, 1.0, 8.0)), rows())

        // Clearing a section gives the row its course's range back.
        rule.runOnIdle { model.toggleCrn(planId, "11111") }
        assertEquals(listOf(5.0, 1.0, 8.0), rows().first())
    }

    @Test fun aPinnedDegreeRowShowsAStepperUnlessItsSectionIsFixed() {
        val model = openedModel()
        val rows = listOf("22222", "33333").map { DegreePlanCourse.of(readings, "Readings", 3.0, id = it, crn = it) }
        rule.runOnIdle {
            model.update {
                it.copy(degreePlans = listOf(DegreePlan(
                    name = "Plan", isPrimary = true,
                    terms = listOf(DegreePlanTerm(season = PlanSeason.FALL, year = 2098, courses = rows)),
                )))
            }
        }
        rule.onNodeWithText("Degree").performClick()
        rule.onNodeWithText("Credits: 3 (1 to 8)").assertExists()
        rule.onAllNodesWithText("Credits:", substring = true).assertCountEquals(1)
        rule.onNodeWithText("3.0 hours").assertExists()
    }
}
