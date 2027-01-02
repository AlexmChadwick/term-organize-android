// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.core.model.DaySet
import app.termorganize.logic.nl.ScheduleAssistant
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class)
class PreferencesDescriptionLengthTest {
    @get:Rule(order = 0)
    val fakeBannerRule = FakeBannerRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    @Before fun freshDatabase() {
        System.setProperty("termorganize.freshdb", "1")
        System.setProperty("termorganize.dbname", "PreferencesDescriptionLengthTest.db")
    }

    @Test fun anOverLongDescriptionIsRefusedBeforeParsing() {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.runOnIdle { model.createSchedule("Length Test") }
        val planId = model.user.value.plans.last().id
        rule.runOnIdle {
            model.applyPreferences(planId, "no mornings. ".repeat(200))
            assertEquals(ScheduleAssistant.Failure.DescriptionTooLong.message, model.error.value)
            assertNull(model.user.value.plans.first { it.id == planId }.preferences)
        }
        rule.runOnIdle {
            model.clearError()
            val atLimit = "Fridays off. ".padEnd(1_500, 'x')
            model.applyPreferences(planId, " \n$atLimit\t ")
            assertNull(model.error.value)
            val saved = model.user.value.plans.first { it.id == planId }.preferences
            assertEquals(DaySet.FRIDAY, saved?.daysOff)

            model.applyPreferences(planId, "Mondays off. ".padEnd(1_501, 'x'))
            assertEquals(ScheduleAssistant.Failure.DescriptionTooLong.message, model.error.value)
            assertEquals(saved, model.user.value.plans.first { it.id == planId }.preferences)

            // The survey trims the characters that Swift trims before it counts, and no others.
            for (space in listOf("\u00A0", "\u2003", "\u200B", "\u0085")) {
                model.clearError()
                model.applyPreferences(planId, space + "Tuesdays off. ".padEnd(1_500, 'x') + space)
                assertNull(model.error.value)
                assertEquals(DaySet.TUESDAY, model.user.value.plans.first { it.id == planId }.preferences?.daysOff)
                model.applyPreferences(planId, "Fridays off.")
            }
            for (kept in listOf("\u0000", "\u001C")) {
                model.clearError()
                model.applyPreferences(planId, kept + "Mondays off. ".padEnd(1_500, 'x'))
                assertEquals(ScheduleAssistant.Failure.DescriptionTooLong.message, model.error.value)
                assertEquals(DaySet.FRIDAY, model.user.value.plans.first { it.id == planId }.preferences?.daysOff)
            }
        }
    }
}
