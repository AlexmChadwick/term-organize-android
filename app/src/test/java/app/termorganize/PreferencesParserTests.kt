// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.DaySet
import app.termorganize.logic.nl.PreferencesParser
import app.termorganize.logic.schedule.FormatPreference
import app.termorganize.logic.schedule.PreferenceStrength
import app.termorganize.logic.schedule.SchedulePreferences
import app.termorganize.logic.schedule.TimeBand
import app.termorganize.logic.schedule.TimeLimit
import app.termorganize.logic.schedule.TimePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreferencesParserTests {
    @Test fun surveyExampleSetsAnEndCutoffWithoutMovingTheStart() {
        val prefs = PreferencesParser.parse("morning person, nothing after 4pm, Fridays off, in person.")
        assertNull(prefs.earliestStart)
        assertEquals(TimeLimit(16 * 60, PreferenceStrength.REQUIRED), prefs.latestEnd)
        assertEquals(TimePreference.PREFER, prefs.band(TimeBand.MORNING))
        assertEquals(TimePreference.AVOID, prefs.band(TimeBand.NIGHT))
        assertEquals(DaySet.FRIDAY, prefs.daysOff)
        assertEquals(PreferenceStrength.PREFERRED, prefs.daysOffStrength)
        assertEquals(FormatPreference.IN_PERSON, prefs.format)
    }

    @Test fun firmDayOffDoesNotHardenAnUnrelatedFlexibleCutoff() {
        val prefs = PreferencesParser.parse("Ideally done by 4:30 PM, I must have Mondays off")
        assertEquals(TimeLimit(16 * 60 + 30, PreferenceStrength.PREFERRED), prefs.latestEnd)
        assertEquals(DaySet.MONDAY, prefs.daysOff)
        assertEquals(PreferenceStrength.REQUIRED, prefs.daysOffStrength)
    }

    @Test fun invalidOrReversedCutoffsPreserveExistingLimits() {
        val base = SchedulePreferences(earliestStart = TimeLimit(600), latestEnd = TimeLimit(1080))
        for (text in listOf("nothing after 9am", "nothing after 10am", "done by 4:60pm", "start after 25:00")) {
            assertEquals(text, base, PreferencesParser.parse(text, base))
        }
    }

    @Test fun reapplyingAWorkShiftInfersAfternoonEndAndAvoidsDuplicates() {
        val prefs = PreferencesParser.parse("work Tuesdays 11 to 2")
        val updated = PreferencesParser.parse("WORK on Tuesday 11am-2pm, at most three classes per day", prefs)
        val shift = updated.blockedTimes.single()
        assertEquals(DaySet.TUESDAY, shift.days)
        assertEquals(11 * 60, shift.start)
        assertEquals(14 * 60, shift.end)
        assertEquals(3, updated.maxClassesPerDay)
        assertNull(PreferencesParser.parse("at most three classes").maxClassesPerDay)
    }
}
