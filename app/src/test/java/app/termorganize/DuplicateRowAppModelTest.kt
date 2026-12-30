// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.data.CatalogStore
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanAnalysis
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.degree.UserData
import app.termorganize.ui.AppModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class DuplicateRowAppModelTest {
    @get:Rule(order = 0)
    val fakeBannerRule = FakeBannerRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    @Before fun freshDatabase() {
        System.setProperty("termorganize.freshdb", "1")
        System.setProperty("termorganize.dbname", "duplicate-row-appmodel.db")
    }

    @Test fun removeCourseAndToggleCrnPreserveSiblingDuplicates() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        val key = CourseKey("CS", "4973")
        val other = CourseKey("MATH", "2331")

        model.createSchedule("Dup Test")
        rule.waitForIdle()
        val planId = model.user.value.plans.last().id
        val first = PlanCourse(key, colorIndex = 0, crn = null)
        val second = PlanCourse(key, colorIndex = 1, crn = null)
        val math = PlanCourse(other, colorIndex = 2, crn = "33333")
        model.updatePlan(planId) {
            it.copy(courses = listOf(first, second, math), selectedCRNs = listOf("33333"))
        }
        rule.waitForIdle()

        // Unpinning MATH 2331 must not collapse the two unpinned CS 4973 rows.
        model.toggleCrn(planId, "33333")
        rule.waitForIdle()
        val afterUnpin = model.user.value.plans.first { it.id == planId }
        assertEquals(listOf(key, key, other), afterUnpin.courses.map { it.key })
        assertEquals(listOf(null, null, null), afterUnpin.courses.map { it.crn })

        // Removing rowIndex = 0 drops only the first CS 4973 row.
        model.removeCourse(planId, key, crn = null, rowIndex = 0)
        rule.waitForIdle()
        val afterFirstRemove = model.user.value.plans.first { it.id == planId }
        assertEquals(listOf(second, math.copy(crn = null)), afterFirstRemove.courses)

        // Removing without rowIndex also drops only one row.
        model.updatePlan(planId) { it.copy(courses = listOf(first, second)) }
        rule.waitForIdle()
        model.removeCourse(planId, key, crn = null)
        rule.waitForIdle()
        assertEquals(listOf(second), model.user.value.plans.first { it.id == planId }.courses)
    }

    @Test fun draftFromScheduleReadsTheSavedCatalogOfEveryTerm() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { model.index.value != null } }
        val term = Term("209910", "Fall 2098 Semester")
        val pinned = CourseKey("CS", "8982")
        val fixed = CourseKey("CS", "1200")
        CatalogStore(File(rule.activity.application.filesDir, "catalogs")).save(TermCatalog(
            term = term,
            courses = listOf(
                Course("CS", "8982", "Readings", minCredits = 1.0, maxCredits = 8.0),
                Course("CS", "1200", "First Year Seminar", minCredits = 1.0, maxCredits = 1.0),
            ),
            sections = listOf(CourseSection("22222", "CS", "8982", creditHours = 2.0)),
        ))
        val row = DegreePlanCourse.of(pinned, "Readings", 2.0, crn = "22222")
        rule.runOnIdle {
            assertNotEquals(term.code, model.index.value!!.term.code)
            model.update {
                UserData(
                    plans = listOf(SchedulePlan(
                        name = "Later", termCode = term.code, isPrimary = true,
                        courses = listOf(PlanCourse(pinned), PlanCourse(fixed)), selectedCRNs = listOf("22222"),
                    )),
                    degreePlans = listOf(DegreePlan(
                        name = "Source", isPrimary = true,
                        terms = listOf(DegreePlanTerm(season = PlanSeason.FALL, year = 2098, courses = listOf(row))),
                    )),
                )
            }
            model.addDegreePlan(fromSchedule = true)
        }
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { model.user.value.degreePlans.size == 2 } }

        val courses = model.user.value.degreePlans.last().terms.single().courses
        assertEquals(listOf(pinned to "22222", fixed to null), courses.map { it.key to it.crn })
        assertEquals(listOf(2.0, 1.0), courses.map { it.credits })
        assertEquals("First Year Seminar", courses.last().title)
    }

    @Test fun removeDegreeCourseRemovesOnlyChosenRowId() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        val key = CourseKey("CS", "4973")
        model.addDegreePlan(false)
        rule.waitForIdle()
        val degreeId = model.user.value.degreePlans.last().id
        val rowA = DegreePlanCourse.of(key, "Seminar", 4.0, id = "row-a")
        val rowB = DegreePlanCourse.of(key, "Seminar", 4.0, id = "row-b")
        model.updateDegree(degreeId) {
            DegreePlan(
                id = it.id,
                name = it.name,
                terms = listOf(DegreePlanTerm(id = "fall", season = PlanSeason.FALL, year = 2026, courses = listOf(rowA, rowB))),
            )
        }
        rule.waitForIdle()

        model.removeDegreeCourse(degreeId, "row-a")
        rule.waitForIdle()
        val remaining = model.user.value.degreePlans.first { it.id == degreeId }.terms.single().courses
        assertEquals(listOf("row-b"), remaining.map { it.id })
    }

    @Test fun theAddFormKeepsZeroHoursAndRejectsUnusableOnes() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { model.index.value != null } }
        val listed = model.index.value!!.courses.first { it.isVariableCredit && it.minCredits >= 1 }
        model.addDegreePlan(false)
        rule.waitForIdle()
        rule.onNodeWithText("Degree").performClick()
        rule.onNodeWithText("Code, such as CS 3000").performScrollTo().performTextReplacement(listed.key.description)
        fun add(hours: String) {
            rule.onNodeWithText("Hours").performScrollTo().performTextReplacement(hours)
            rule.waitForIdle()
        }
        fun button() = rule.onNode(hasText("Completed") and hasClickAction())
        add("-1")
        button().performScrollTo().assertIsNotEnabled()
        val hint = DegreePlanAnalysis.draftCreditsHint(listed)!!
        rule.onNodeWithText(hint).assertExists()
        for (unusable in listOf("${listed.maxCredits.toInt() + 1}", "${listed.minCredits.toInt()}.5")) {
            add(unusable)
            rule.onNodeWithText("Hours").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            button().performScrollTo().assertIsNotEnabled()
        }
        add("")
        rule.onNodeWithText("Hours").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        rule.onNodeWithText(hint).assertExists()
        button().performScrollTo().assertIsEnabled()
        add("0")
        button().performScrollTo().assertIsEnabled().performClick()
        rule.waitForIdle()
        val saved = model.user.value.degreePlans.last().completed.single()
        assertEquals(listed.key, saved.key)
        assertEquals(0.0, saved.credits, 0.0)
        assertEquals(listed.minCredits, saved.creditLow!!, 0.0)
    }
}
