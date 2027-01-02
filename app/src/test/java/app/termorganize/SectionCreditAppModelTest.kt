// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import app.termorganize.logic.degree.CreditSync
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.ui.AppModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private val usualCatalog = TermCatalog(
        term = term,
        courses = listOf(Course("CS", "8982", "Readings", minCredits = 1.0, maxCredits = 8.0, creditHours = 4.0)),
        sections = listOf(
            CourseSection("11111", "CS", "8982", creditHourLow = 2.0, creditHourHigh = 5.0),
            CourseSection("22222", "CS", "8982", creditHours = 3.0),
            CourseSection("33333", "CS", "8982"),
        ),
    )

    private val zeroRangeCatalog = TermCatalog(
        term = term,
        courses = listOf(Course("CS", "8982", "Readings", minCredits = 0.0, maxCredits = 4.0)),
        sections = listOf(CourseSection("44444", "CS", "8982", creditHours = 4.0)),
    )

    private val noSectionHoursCatalog = TermCatalog(
        term = term,
        courses = listOf(Course("CS", "8982", "Readings", minCredits = 1.0, maxCredits = 4.0)),
        sections = listOf(CourseSection("55555", "CS", "8982")),
    )

    private fun openedModel(catalog: TermCatalog = usualCatalog): AppModel {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) { rule.runOnIdle { model.index.value != null } }
        CatalogStore(File(rule.activity.application.filesDir, "catalogs")).save(catalog)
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

    private fun schedule(
        id: String = "schedule", isPrimary: Boolean = true, row: PlanCourse = PlanCourse(readings),
    ) = SchedulePlan(id = id, name = id, termCode = term.code, isPrimary = isPrimary, courses = listOf(row))

    /** One row per schedule, with the catalog's limits applied, and one unpinned degree row for the same course. */
    private fun AppModel.pairRows(vararg schedules: SchedulePlan = arrayOf(schedule()), degreeRow: DegreePlanCourse) {
        rule.runOnIdle {
            update { data ->
                data.copy(
                    plans = schedules.map { CreditSync.withSectionLimits(it, index.value) },
                    degreePlans = listOf(DegreePlan(
                        id = "degree", name = "Plan", isPrimary = true,
                        terms = listOf(DegreePlanTerm(season = PlanSeason.FALL, year = 2098, courses = listOf(degreeRow))),
                    )),
                )
            }
        }
    }

    private fun degreeRow(credits: Double, low: Double?, high: Double?) =
        DegreePlanCourse.of(readings, "Readings", credits, id = "row", creditLow = low, creditHigh = high)

    private fun AppModel.scheduleHours(planId: String = "schedule") = rule.runOnIdle {
        user.value.plans.single { it.id == planId }.courses.single().let { listOf(it.credits, it.creditLow, it.creditHigh) }
    }

    private fun AppModel.degreeHours() = rule.runOnIdle {
        user.value.degreePlans.single().terms.single().courses.single().let { listOf(it.credits, it.creditLow, it.creditHigh) }
    }

    private fun AppModel.assertBothRows(credits: Double, low: Double?, high: Double?) {
        assertEquals(listOf(credits, low, high), scheduleHours())
        assertEquals(listOf(credits, low, high), degreeHours())
    }

    @Test fun choosingAnotherGeneratedSectionMovesThePairedDegreeRow() {
        val model = openedModel()
        model.pairRows(degreeRow = degreeRow(4.0, 1.0, 8.0))
        rule.runOnIdle { model.selectCombination("schedule", listOf("11111")) }
        rule.runOnIdle { model.setDegreeCredits("degree", "row", 4.0) }
        model.assertBothRows(4.0, 2.0, 5.0)

        rule.runOnIdle { model.selectCombination("schedule", listOf("22222")) }
        model.assertBothRows(3.0, null, null)

        rule.runOnIdle { model.forgetSections("schedule", listOf("22222")) }
        model.assertBothRows(3.0, 1.0, 8.0)
    }

    @Test fun choosingAndClearingASectionByHandMovesThePairedDegreeRow() {
        val model = openedModel()
        model.pairRows(degreeRow = degreeRow(4.0, 1.0, 8.0))
        rule.runOnIdle { model.toggleCrn("schedule", "22222") }
        model.assertBothRows(3.0, null, null)
        assertNull(rule.runOnIdle { model.user.value.degreePlans.single().terms.single().courses.single().crn })

        rule.runOnIdle { model.toggleCrn("schedule", "22222") }
        model.assertBothRows(3.0, 1.0, 8.0)
    }

    @Test fun aFixedSectionReplacesASeededZeroOnBothRows() {
        val model = openedModel(zeroRangeCatalog)
        model.pairRows(degreeRow = degreeRow(0.0, 0.0, 4.0))
        rule.runOnIdle { model.selectCombination("schedule", listOf("44444")) }
        model.assertBothRows(4.0, null, null)
    }

    @Test fun aChosenDegreeZeroSurvivesASectionChange() {
        val model = openedModel(zeroRangeCatalog)
        model.pairRows(degreeRow = degreeRow(0.0, 0.0, 4.0).copy(explicitZero = true))
        rule.runOnIdle { model.selectCombination("schedule", listOf("44444")) }
        assertEquals(listOf(4.0, null, null), model.scheduleHours())
        assertEquals(0.0, model.degreeHours().first()!!, 0.0)
    }

    @Test fun aSecondaryScheduleDoesNotMoveTheRowThePrimaryOneSupplies() {
        val model = openedModel()
        model.pairRows(schedule(), schedule("other", isPrimary = false), degreeRow = degreeRow(4.0, 1.0, 8.0))
        rule.runOnIdle { model.selectCombination("schedule", listOf("11111")) }
        rule.runOnIdle { model.selectCombination("other", listOf("22222")) }
        assertEquals(listOf(3.0, null, null), model.scheduleHours("other"))
        assertEquals(listOf(4.0, 2.0, 5.0), model.degreeHours())
    }

    @Test fun choosingASectionWithoutHoursKeepsTheDegreeRowsOwnHours() {
        val model = openedModel(noSectionHoursCatalog)
        model.pairRows(degreeRow = degreeRow(4.0, null, null))
        assertEquals(listOf(1.0, 1.0, 4.0), model.scheduleHours())
        rule.runOnIdle { model.selectCombination("schedule", listOf("55555")) }
        assertEquals(listOf(1.0, 1.0, 4.0), model.scheduleHours())
        assertEquals(listOf(4.0, 1.0, 4.0), model.degreeHours())
    }

    @Test fun choosingASectionWithARangeClampsEachRowsOwnHours() {
        val model = openedModel()
        model.pairRows(
            schedule(row = PlanCourse(readings, credits = 1.0)), degreeRow = degreeRow(4.0, 1.0, 8.0),
        )
        rule.runOnIdle { model.selectCombination("schedule", listOf("11111")) }
        assertEquals(listOf(2.0, 2.0, 5.0), model.scheduleHours())
        assertEquals(listOf(4.0, 2.0, 5.0), model.degreeHours())
    }

    /** The primary schedule holds section 11111 under a pin, and the degree row already follows it. */
    private fun AppModel.pairWithPinnedPrimary() = pairRows(
        schedule(row = PlanCourse(readings, credits = 4.0, crn = "11111")), schedule("other", isPrimary = false),
        degreeRow = degreeRow(4.0, 2.0, 5.0),
    )

    @Test fun aSecondaryScheduleDoesNotMoveTheRowAPinnedPrimaryOneSupplies() {
        val model = openedModel()
        model.pairWithPinnedPrimary()
        rule.runOnIdle { model.selectCombination("other", listOf("22222")) }
        assertEquals(listOf(3.0, null, null), model.scheduleHours("other"))
        assertEquals(listOf(4.0, 2.0, 5.0), model.degreeHours())
    }

    @Test fun aCatalogRefreshDoesNotApplyASecondarySectionOverAPinnedPrimaryOne() {
        val model = openedModel()
        model.pairWithPinnedPrimary()
        rule.runOnIdle {
            model.update { data ->
                val plans = data.plans.map { if (it.id == "other") it.copy(selectedCRNs = listOf("22222")) else it }
                CreditSync.clampSaved(data.copy(plans = plans), usualCatalog)
            }
        }
        assertEquals(listOf(3.0, null, null), model.scheduleHours("other"))
        assertEquals(4.0, model.degreeHours().first()!!, 0.0)
    }

    /** The primary schedule uses 11111 and the secondary one uses 22222, which is fixed at 3 hours. */
    private fun AppModel.pairWithTwoSections() {
        pairRows(schedule(), schedule("other", isPrimary = false), degreeRow = degreeRow(4.0, 1.0, 8.0))
        rule.runOnIdle { selectCombination("schedule", listOf("11111")) }
        rule.runOnIdle { selectCombination("other", listOf("22222")) }
        assertEquals(listOf(4.0, 2.0, 5.0), degreeHours())
    }

    @Test fun makingAnotherSchedulePrimaryMovesThePairedDegreeRow() {
        val model = openedModel()
        model.pairWithTwoSections()
        rule.runOnIdle { model.setPrimarySchedule("other") }
        assertEquals(listOf(3.0, null, null), model.degreeHours())

        // The first section's range applies again, and the row keeps its hours.
        rule.runOnIdle { model.setPrimarySchedule("schedule") }
        assertEquals(listOf(3.0, 2.0, 5.0), model.degreeHours())
    }

    @Test fun deletingThePrimaryScheduleMovesThePairedDegreeRow() {
        val model = openedModel()
        model.pairWithTwoSections()
        rule.runOnIdle { model.deleteSchedule("schedule") }
        assertEquals(listOf(3.0, null, null), model.degreeHours())

        // With no schedule left, the course's range applies.
        rule.runOnIdle { model.deleteSchedule("other") }
        assertEquals(listOf(3.0, 1.0, 8.0), model.degreeHours())
    }

    @Test fun anUnpinnedDegreeRowPairedToAFixedGeneratedSectionHasNoStepper() {
        val model = openedModel()
        rule.runOnIdle {
            model.update {
                it.copy(
                    plans = listOf(schedule().copy(
                        courses = listOf(PlanCourse(readings, credits = 3.0)), selectedCRNs = listOf("22222"),
                    )),
                    degreePlans = listOf(DegreePlan(
                        name = "Plan", isPrimary = true,
                        terms = listOf(DegreePlanTerm(
                            season = PlanSeason.FALL, year = 2098, courses = listOf(degreeRow(3.0, 1.0, 8.0)),
                        )),
                    )),
                )
            }
        }
        rule.onNodeWithText("Degree").performClick()
        rule.onNodeWithText("3.0 hours").assertExists()
        rule.onAllNodesWithText("Credits:", substring = true).assertCountEquals(0)
    }

    @Test fun aBlankHoursFieldSavesADefaultZeroAndATypedZeroAChosenOne() {
        val model = openedModel(zeroRangeCatalog)
        rule.runOnIdle { model.update { it.copy(degreePlans = listOf(DegreePlan(name = "Plan", isPrimary = true))) } }
        rule.onNodeWithText("Degree").performClick()
        fun addCompleted(hours: String) {
            rule.onNodeWithText("Code, such as CS 3000").performScrollTo().performTextReplacement("CS 8982")
            rule.onNodeWithText("Hours").performScrollTo().performTextReplacement(hours)
            // The section heading has the same text as the button.
            rule.onNode(hasText("Completed") and hasClickAction()).performScrollTo().performClick()
            rule.waitForIdle()
        }
        addCompleted("")
        addCompleted("0")
        val rows = rule.runOnIdle { model.user.value.degreePlans.single().completed }
        assertEquals(listOf(0.0, 0.0), rows.map { it.credits })
        assertEquals(listOf(false, true), rows.map { it.explicitZero })
    }
}
