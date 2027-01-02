// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
// Sentences the on-device model reads on Apple platforms, checked against ScheduleAssistant.swift's field guides.

package app.termorganize

import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.DaySet
import app.termorganize.core.model.Meeting
import app.termorganize.logic.nl.PreferencesParser
import app.termorganize.logic.nl.ScheduleAssistant
import app.termorganize.logic.nl.SentenceReader
import app.termorganize.logic.schedule.BlockedTime
import app.termorganize.logic.schedule.BreakPreference
import app.termorganize.logic.schedule.CreditTarget
import app.termorganize.logic.schedule.DayLayout
import app.termorganize.logic.schedule.FormatPreference
import app.termorganize.logic.schedule.PreferenceStrength
import app.termorganize.logic.schedule.ScheduleFilterReason
import app.termorganize.logic.schedule.SchedulePreferenceRules
import app.termorganize.logic.schedule.SchedulePreferences
import app.termorganize.logic.schedule.SeatPolicy
import app.termorganize.logic.schedule.TimeBand
import app.termorganize.logic.schedule.TimeBand.AFTERNOON
import app.termorganize.logic.schedule.TimeBand.EARLY_MORNING
import app.termorganize.logic.schedule.TimeBand.EVENING
import app.termorganize.logic.schedule.TimeBand.MIDDAY
import app.termorganize.logic.schedule.TimeBand.MORNING
import app.termorganize.logic.schedule.TimeBand.NIGHT
import app.termorganize.logic.schedule.TimeLimit
import app.termorganize.logic.schedule.TimePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferencesSentenceTests {
    private fun parse(text: String, base: SchedulePreferences = SchedulePreferences()) = PreferencesParser.parse(text, base)

    private fun assertBands(text: String, preferred: List<TimeBand> = emptyList(), avoided: List<TimeBand> = emptyList()) {
        val prefs = parse(text)
        assertEquals("preferred: $text", preferred, prefs.preferredBands)
        assertEquals("avoided: $text", avoided, prefs.avoidedBands)
    }

    private fun assertLimits(text: String, earliest: Int?, latest: Int?) {
        val prefs = parse(text)
        assertEquals("earliest: $text", earliest, prefs.earliestStart?.minutes)
        assertEquals("latest: $text", latest, prefs.latestEnd?.minutes)
    }

    private fun assertDaysOff(text: String, vararg days: DaySet) {
        assertEquals(text, days.fold(DaySet(0)) { all, day -> all.union(day) }, parse(text).daysOff)
    }

    private fun assertFormat(text: String, format: FormatPreference) = assertEquals(text, format, parse(text).format)

    private fun assertCaps(text: String, classes: Int?, hours: Int?) {
        val prefs = parse(text)
        assertEquals("classes: $text", classes, prefs.maxClassesPerDay)
        assertEquals("hours: $text", hours?.times(60), prefs.maxMinutesPerDay)
    }

    private fun assertUntouched(vararg texts: String) = texts.forEach { assertEquals(it, SchedulePreferences(), parse(it)) }

    private fun BlockedTime.facts() = listOf(label, days, start, end)

    private fun assertBlocks(text: String, vararg blocks: List<Any>) = assertEquals(text, blocks.toList(), parse(text).blockedTimes.map { it.facts() })

    // The Apple examples

    @Test fun thePlaceholderSentenceFillsTheSameSurvey() {
        val prefs = parse("No classes before 10, I have robotics club Tuesdays and Thursdays 6\u20138pm, I\u2019d like Fridays off and a lunch break")
        assertEquals(TimeLimit(600, PreferenceStrength.REQUIRED), prefs.earliestStart)
        assertNull(prefs.latestEnd)
        assertEquals(DaySet.FRIDAY, prefs.daysOff)
        assertEquals(PreferenceStrength.PREFERRED, prefs.daysOffStrength)
        assertEquals(listOf("Robotics club", DaySet.TUESDAY.union(DaySet.THURSDAY), 18 * 60, 20 * 60), prefs.blockedTimes.single().facts())
        assertTrue(prefs.lunch != null)
        assertTrue(prefs.timeOfDay.isEmpty())
    }

    @Test fun theInstructionExampleKeepsChoirOutOfTheDaysOff() {
        val text = "No classes before 10, choir Tuesdays 6-8pm, Fridays off"
        assertLimits(text, 600, null)
        assertDaysOff(text, DaySet.FRIDAY)
        assertBlocks(text, listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60))
    }

    // Negation

    @Test fun negatedPartsOfTheDayAreAvoided() {
        for (text in listOf(
            "I don't like mornings", "I don\u2019t want morning classes", "I dont want mornings", "I can't do mornings", "never in the morning",
            "I'd rather not have morning classes", "I hate mornings", "avoid mornings", "no classes in the morning", "mornings are bad",
            "mornings don't work", "keep my mornings free", "I work mornings", "anything but mornings", "any time except mornings",
        )) assertBands(text, avoided = listOf(MORNING))
        assertBands("no early mornings", avoided = listOf(EARLY_MORNING))
        assertBands("no early classes", avoided = listOf(EARLY_MORNING))
    }

    @Test fun negationCoversAWholeListButNotTheNextWish() {
        assertBands("no mornings or evenings", avoided = listOf(MORNING, EVENING))
        assertBands("no mornings, evenings, or nights", avoided = listOf(MORNING, EVENING, NIGHT))
        assertBands("no early or night classes", avoided = listOf(EARLY_MORNING, NIGHT))
        assertBands("no classes in the morning and in the evening", avoided = listOf(MORNING, EVENING))
        assertBands("I like mornings but not evenings", listOf(MORNING), listOf(EVENING))
        assertBands("mornings, not evenings", listOf(MORNING), listOf(EVENING))
        assertBands("I hate mornings and love evenings", listOf(EVENING), listOf(MORNING))
        assertBands("no mornings, afternoons preferred", listOf(AFTERNOON), listOf(MORNING))
        assertBands("no evening classes, mornings and afternoons are best", listOf(MORNING, AFTERNOON), listOf(EVENING))
        assertBands("prefer afternoons over mornings", listOf(AFTERNOON), listOf(MORNING))
        assertBands("nothing but afternoons", listOf(AFTERNOON))
        assertBands("no classes except in the afternoon", listOf(AFTERNOON))
    }

    @Test fun notMindingIsNoPreference() {
        assertUntouched(
            "I don't mind mornings", "mornings are fine", "I don't hate evenings", "I don't care if it's online", "I don't need Fridays off",
            "don't care about Fridays off", "back to back is fine", "I like back to back classes", "no lunch break needed", "skip lunch",
            "I don't mind classes before 10", "don't spread my classes out", "full classes are fine",
        )
    }

    @Test fun personasCanBeDenied() {
        assertBands("I'm not a morning person", avoided = listOf(EARLY_MORNING, MORNING))
        assertBands("not a night owl", avoided = listOf(NIGHT))
        assertBands("more of a night owl than a morning person", listOf(AFTERNOON, EVENING, NIGHT), listOf(EARLY_MORNING, MORNING))
    }

    // Avoid wins

    @Test fun anAvoidedPartOfTheDayWinsOverAPreferredOne() {
        assertBands("I'm a morning person but no early mornings", listOf(MORNING), listOf(EARLY_MORNING, EVENING, NIGHT))
        assertBands("night owl, but I like mornings", listOf(AFTERNOON, EVENING, NIGHT), listOf(EARLY_MORNING, MORNING))
        assertBands("I like evenings, no evenings", avoided = listOf(EVENING))
        assertBands("no evenings, I like evenings", avoided = listOf(EVENING))
    }

    @Test fun aLaterDescriptionReplacesOnlyTheBandsItNames() {
        val base = SchedulePreferences(timeOfDay = mapOf(MORNING to TimePreference.PREFER, AFTERNOON to TimePreference.PREFER, NIGHT to TimePreference.AVOID))
        val merged = parse("no mornings", base)
        assertEquals(TimePreference.AVOID, merged.band(MORNING))
        assertEquals(TimePreference.PREFER, merged.band(AFTERNOON))
        assertEquals(TimePreference.AVOID, merged.band(NIGHT))
        assertEquals(TimePreference.PREFER, parse("I love nights", base).band(NIGHT))
    }

    // Weekdays

    @Test fun coordinatedDaysAreAllTakenOff() {
        assertDaysOff("Mondays, Wednesdays and Fridays off", DaySet.MONDAY, DaySet.WEDNESDAY, DaySet.FRIDAY)
        assertDaysOff("no classes on Tuesday or Thursday", DaySet.TUESDAY, DaySet.THURSDAY)
        assertDaysOff("no classes Monday through Wednesday", DaySet.MONDAY, DaySet.TUESDAY, DaySet.WEDNESDAY)
        assertDaysOff("no classes Mon\u2013Wed", DaySet.MONDAY, DaySet.TUESDAY, DaySet.WEDNESDAY)
        assertDaysOff("I need Tues/Thurs off", DaySet.TUESDAY, DaySet.THURSDAY)
        assertDaysOff("MWF off", DaySet.MONDAY, DaySet.WEDNESDAY, DaySet.FRIDAY)
        assertDaysOff("Mondays off and Fridays free", DaySet.MONDAY, DaySet.FRIDAY)
        assertDaysOff("no weekend classes", DaySet.SATURDAY, DaySet.SUNDAY)
        assertDaysOff("no Friday classes", DaySet.FRIDAY)
        assertDaysOff("any day except Fridays", DaySet.FRIDAY)
        assertDaysOff("I'm not available Mondays", DaySet.MONDAY)
        assertDaysOff("no classes on Mondays, Fridays are fine", DaySet.MONDAY)
    }

    @Test fun aDayThatIsOnlyMentionedIsNotADayOff() {
        assertUntouched(
            "I'm free on Fridays", "I prefer classes on Mondays", "only classes on Mondays and Wednesdays", "I don't have a car on Fridays",
            "no more than 2 classes on Fridays", "I sat down",
        )
    }

    @Test fun aWishAboutPartOfOneDayDoesNotReachTheWholeWeek() {
        assertUntouched(
            "no Friday afternoons", "no classes on Friday afternoons", "no evening classes on Fridays", "nothing on Fridays after 3",
            "nothing after 3 on Fridays", "no classes on Fridays except in the morning",
        )
        assertLimits("nothing before 10 on weekdays", 600, null)
        assertLimits("no classes before 10 Monday through Friday", 600, null)
        val both = "nothing after 4 Mondays and Fridays off"
        assertLimits(both, null, 16 * 60)
        assertDaysOff(both, DaySet.MONDAY, DaySet.FRIDAY)
    }

    @Test fun aWeekdayAtEitherEndOfABandListPreservesTheSavedWeek() {
        val base = SchedulePreferences(timeOfDay = mapOf(MORNING to TimePreference.PREFER, EVENING to TimePreference.PREFER))
        for (text in listOf(
            "No morning or evening classes on Fridays",
            "No Friday mornings or evenings",
            "No morning, afternoon or evening courses on Fridays",
        )) assertEquals(text, base, parse(text, base))
        assertBands("No Friday mornings, evenings preferred", preferred = listOf(EVENING))
        assertBands("No mornings and no evening classes on Fridays", avoided = listOf(MORNING))
    }

    @Test fun aWeekdayQualifiesEarlyAndLateBandsTogether() {
        for (band in listOf("evenings", "afternoons", "nights")) {
            assertUntouched("No early mornings or late $band on Fridays")
        }
        assertBands("No early mornings or late evenings", avoided = listOf(EARLY_MORNING, EVENING))
    }

    @Test fun aWeekdayBetweenRefusedBandsQualifiesBoth() {
        assertUntouched("No mornings on Fridays or evenings", "No mornings on Fridays nor evenings")
        assertBands("No mornings on Fridays but I prefer evenings", preferred = listOf(EVENING))
    }

    @Test fun weekdayQualifiedBandListsAddNoWeeklyWish() {
        assertUntouched(
            "No mornings on Fridays or in the evenings",
            "I don't want mornings on Fridays or in the evenings",
            "No mornings on Fridays, afternoons or evenings",
            "No mornings on Monday and Friday or evenings",
        )
        assertBands("No mornings on Fridays but I prefer evenings", preferred = listOf(EVENING))
        assertBands("mornings", preferred = listOf(MORNING))
    }

    @Test fun aWeekdayAppliesToAllConnectedLimitsInEitherDirection() {
        assertUntouched(
            "On Fridays nothing before 10 or after 4",
            "Nothing before 10 on Fridays or after 4",
            "Nothing before 10 or after 4 on Fridays",
        )
        assertLimits("On Fridays nothing before 10 or after 4, but done by 6", null, 18 * 60)
        assertLimits("Nothing before 9. Nothing before 10 or after 4 on Fridays", 9 * 60, null)
        assertLimits("On weekdays nothing before 10 or after 4", 10 * 60, 16 * 60)
    }

    @Test fun weekdayScopeSpansCommasAndCoordinatedLimits() {
        assertUntouched(
            "On Fridays, nothing before 10 or after 4",
            "On Fridays, nothing after 3",
            "On Tuesdays and Thursdays, done by 3",
            "On Fridays start after 10 and done by 4",
            "Start after 10 and be done by 4 on Fridays",
            "On Fridays, nothing before 10 and nothing after 4",
            "On Fridays, done by 4 and start after 10",
        )
        assertLimits("On Fridays, nothing before 10 or after 4, but done by 6", null, 18 * 60)
        assertLimits("On Fridays, nothing after 3. Start after 9", 9 * 60, null)
        // The weekday belongs to its own request, so the limit that follows stays weekly.
        val ownRequest = "Fridays off, nothing after 4"
        assertLimits(ownRequest, null, 16 * 60)
        assertDaysOff(ownRequest, DaySet.FRIDAY)
        // Without a weekday the coordinated form still sets both weekly limits.
        assertLimits("start after 10 and done by 4", 10 * 60, 16 * 60)
        assertLimits("nothing before 10 and done by 4", 10 * 60, 16 * 60)
        assertLimits("On weekdays, nothing before 10 and nothing after 4", 10 * 60, 16 * 60)
    }

    @Test fun aWeekdayCoversEveryLimitInItsSentence() {
        assertUntouched(
            "On Fridays, nothing before 10, nothing after 4",
            "On Fridays, no classes before 10, no classes after 4",
            "On Fridays, start after 10, done by 4",
            "On Fridays, start after 10, end by 4",
            "Nothing before 10, nothing after 4 on Fridays",
            "On Fridays, nothing before 10 and not after 4",
            "On Fridays, nothing before 10 and never after 4",
            "On Fridays, nothing before 10 and none after 4",
            "On Fridays, nothing before 10 and don't end after 4",
            "On Fridays, nothing before 10 and I'm done by 4",
            "On Fridays, nothing before 10 and I want to be done by 4",
            "On Fridays, nothing before 10 and leave by 4",
            "On Fridays, nothing before 10 and I need to be out by 4",
            "On Fridays, nothing before 10 and I can't stay after 4",
            "On Fridays, I don't want classes before 10 and I don't want classes after 4",
            "Nothing before 10 and not after 4 on Fridays",
            "Nothing before 10 and I'm done by 4 on Fridays",
            "Nothing before 10 and leave by 4 on Fridays",
            "Start after 10 and don't finish after 4 on Fridays",
            "Fridays nothing before 10, nothing after 4",
            "For Fridays, nothing after 3",
            "For Fridays nothing before 10 and nothing after 3",
        )
    }

    @Test fun aWeekdayCoversPartsOfTheDayAndWindowsInItsSentence() {
        // The draft can't hold a Friday-only morning, just as "no evening classes on Fridays" sets nothing.
        assertUntouched("On Fridays, no morning classes and nothing after 3", "On Fridays, classes between 10 and 4")
        assertBlocks("On Fridays, no classes between 12 and 1", listOf("Blocked time", DaySet.FRIDAY, 12 * 60, 13 * 60))
        val weekly = "On weekdays, no morning classes and nothing after 3"
        assertLimits(weekly, null, 15 * 60)
        assertBands(weekly, avoided = listOf(MORNING))
        assertLimits("On weekdays, classes between 10 and 4", 10 * 60, 16 * 60)
    }

    @Test fun aWeekdayExclusionLeavesWeekendSectionsAvailable() {
        val prefs = parse("On weekdays, no classes between 12 and 1")
        val block = prefs.blockedTimes.single()
        assertEquals(listOf("Blocked time", DaySet.WEEKDAYS, 12 * 60, 13 * 60), block.facts())
        assertEquals(PreferenceStrength.REQUIRED, block.strength)
        fun conflicts(day: DaySet): Set<ScheduleFilterReason> {
            val section = CourseSection("12345", "CS", "3000", meetings = listOf(Meeting(day, 12 * 60 + 30, 14 * 60)))
            return SchedulePreferenceRules.rejectionReasons(section, prefs)
        }
        assertTrue(conflicts(DaySet.SATURDAY).isEmpty())
        assertTrue(conflicts(DaySet.SUNDAY).isEmpty())
        assertEquals(setOf(ScheduleFilterReason.BLOCKED_TIME), conflicts(DaySet.FRIDAY))
        for (text in listOf("No classes between 12 and 1", "Every day, no classes between 12 and 1", "Every day no classes between 12 and 1")) {
            assertBlocks(text, listOf("Blocked time", DaySet.ALL, 12 * 60, 13 * 60))
        }
    }

    @Test fun weekdayScopeEndsAtASentenceOrAContrast() {
        assertLimits("On Fridays, nothing before 10, nothing after 4, but done by 6", null, 18 * 60)
        assertLimits("On Fridays, nothing before 10, but done by 6", null, 18 * 60)
        assertLimits("On Fridays, nothing before 10, though done by 6", null, 18 * 60)
        assertLimits("On Fridays, nothing before 10; nothing after 4", null, 16 * 60)
        assertLimits("On Fridays, nothing before 10, nothing after 4. Done by 6", null, 18 * 60)
    }

    @Test fun aPeriodAfterAMeridiemEndsTheWeekdayScope() {
        for (time in listOf("10am", "1pm", "10 a.m", "1 p.m")) {
            val text = "On Fridays, nothing before $time. Done by 5"
            assertEquals(text, SchedulePreferences(latestEnd = TimeLimit(17 * 60, PreferenceStrength.REQUIRED)), parse(text))
        }
        assertUntouched("Nothing before 10 a.m. on Fridays")
        assertBlocks("I work Tuesdays 9 a.m. to 11 a.m.", listOf("Work", DaySet.TUESDAY, 9 * 60, 11 * 60))
    }

    @Test fun dottedTimesKeepTheWorkdayAfterARange() {
        assertBlocks("I work 9 a.m. to 5 p.m. Mondays", listOf("Work", DaySet.MONDAY, 9 * 60, 17 * 60))
    }

    @Test fun aSharedDottedMeridiemKeepsTheFollowingWeekday() {
        assertBlocks("I have choir 6-8 p.m. Tuesdays", listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60))
    }

    @Test fun dottedTimesKeepTheFollowingCommitmentName() {
        assertBlocks("Tuesdays 6 p.m. to 8 p.m. I have choir", listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60))
    }

    @Test fun aWeekdayAfterADottedTimeKeepsTheCutoffLocal() {
        assertUntouched("Nothing after 4 p.m. Fridays", "Nothing after 4 P.M. fridays")
    }

    @Test fun aWeekdayAfterADottedWindowLimitsTheExclusion() {
        assertBlocks("No classes between 12 p.m. and 1 p.m. Fridays", listOf("Blocked time", DaySet.FRIDAY, 12 * 60, 13 * 60))
    }

    @Test fun aDeniedWorkdayStaysWithTheDottedShift() {
        val text = "I work Fridays 1 p.m. to 3 p.m. but not Mondays"
        assertBlocks(text, listOf("Work", DaySet.FRIDAY, 13 * 60, 15 * 60))
        assertDaysOff(text)
    }

    @Test fun aCourseWishCanFollowDottedTimes() {
        val text = "Morning courses Tuesdays 9 a.m. to 11 a.m. preferred"
        assertBlocks(text)
        assertBands(text, preferred = listOf(MORNING))
    }

    @Test fun aPeriodBeforeIAfterADottedTimeStaysASentenceEnd() {
        val work = "No classes before 10 a.m. I work Mondays 1-3"
        assertLimits(work, 10 * 60, null)
        assertBlocks(work, listOf("Work", DaySet.MONDAY, 13 * 60, 15 * 60))
        val choir = "No classes before 10 a.m. I have choir Tuesdays 6-8pm"
        assertLimits(choir, 10 * 60, null)
        assertBlocks(choir, listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60))
        val cutoff = "On Fridays, nothing before 10 a.m. I need to be done by 5"
        assertEquals(cutoff, SchedulePreferences(latestEnd = TimeLimit(17 * 60, PreferenceStrength.REQUIRED)), parse(cutoff))
        val evenings = "On Fridays, nothing before 10 a.m. I prefer evenings"
        assertBands(evenings, preferred = listOf(EVENING))
        assertLimits(evenings, null, null)
        assertBlocks(evenings)
        // A dotted range still continues into "Every day" and into a trailing commitment name.
        assertBlocks("I work 9 a.m. to 5 p.m. Every day", listOf("Work", DaySet.ALL, 9 * 60, 17 * 60))
        assertBlocks("Tuesdays 6 p.m. to 8 p.m. I have choir", listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60))
        val done = "On Fridays, nothing before 10 a.m. Done by 5"
        assertEquals(done, SchedulePreferences(latestEnd = TimeLimit(17 * 60, PreferenceStrength.REQUIRED)), parse(done))
    }

    @Test fun aRefusalOrWishInTheNextSentenceNamesNoCommitment() {
        assertBlocks("Tuesdays 1-3. I have no preference")
        assertBlocks("Tuesdays 1-3. I have nothing else")
    }

    @Test fun aSentenceAfterAnUndottedRangeKeepsItsOwnMeaning() {
        for (text in listOf("Tuesdays 10-2. I work Mondays", "Tuesdays 10 a.m. to 2 p.m. I work Mondays")) {
            assertBlocks(text)
            assertDaysOff(text, DaySet.MONDAY)
        }
        val evenings = "No evenings. Tuesdays 10-2. I work Mondays"
        assertBlocks(evenings)
        assertBands(evenings, avoided = listOf(EVENING))
        assertDaysOff(evenings, DaySet.MONDAY)
        val off = "Tuesdays 10-2. I have Fridays off"
        assertBlocks(off)
        assertDaysOff(off, DaySet.FRIDAY)
        for (text in listOf("Tuesdays 1-3. I work evenings", "Tuesdays 1 p.m. to 3 p.m. I work evenings")) {
            assertBlocks(text)
            assertBands(text, avoided = listOf(EVENING))
        }
        for (text in listOf("Tuesdays 10-2. For online classes", "Tuesdays 10 a.m. to 2 p.m. For online classes")) {
            assertBlocks(text)
            assertFormat(text, FormatPreference.ONLINE)
        }
        assertUntouched("Tuesdays 10-2. I have a car", "Tuesdays 1-3. Is that possible?", "Tuesdays 1 p.m. to 3 p.m. Is that possible?")
        assertBlocks("Tuesdays 6 p.m. to 8 p.m. I have only choir", listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60))
    }

    @Test fun aDayOffLeavesLaterTimePreferencesAlone() {
        for (text in listOf(
            "Fridays off, I like mornings, online classes, and evenings",
            "Fridays off, mornings preferred, and evenings",
            "Mondays off, I love mornings, small classes, and evenings",
            "I want Fridays off, morning classes, no more than 3 classes a day, and evenings",
            "On weekdays I like mornings, online classes, and evenings",
        )) assertBands(text, preferred = listOf(MORNING, EVENING))
    }

    @Test fun fillerWordsKeepARefusedBandWithItsWeekday() {
        assertUntouched(
            "No mornings on Fridays, or in the evenings",
            "No mornings on Fridays and in the evenings",
            "No mornings on Fridays, in the evenings",
            "No Friday mornings, or in the evenings",
        )
    }

    @Test fun aLaterTimedDayCarriesItsCueToTheEarlierCourses() {
        for (text in listOf(
            "Online courses Tuesdays 1-3 and Thursdays 1-3 are great, morning courses Fridays 9-11",
            "I want online courses Tuesdays 1-3 and also Thursdays 1-3, morning courses Fridays 9-11",
            "I want online courses Tuesdays 1-3 and also on Thursdays 1-3, morning courses Fridays 9-11",
            "I want online courses Tuesdays 1-3 and then on Thursdays 1-3, morning courses Fridays 9-11",
        )) {
            assertBlocks(text)
            assertFormat(text, FormatPreference.ONLINE)
            assertBands(text, preferred = listOf(MORNING))
        }
        assertUntouched("Online courses Tuesdays 1-3 and Thursdays 1-3 are fine, morning courses Fridays 9-11")
    }

    @Test fun aDottedShiftContinuesIntoACapitalizedRepeat() {
        fun work(days: DaySet, start: Int = 9 * 60, end: Int = 17 * 60) = listOf("Work", days, start, end)
        assertBlocks("I work 9 a.m. to 5 p.m. Every Monday", work(DaySet.MONDAY))
        assertBlocks("I work 9 a.m. to 5 p.m. Each Monday", work(DaySet.MONDAY))
        assertBlocks("I work 9 a.m. to 5 p.m. Daily", work(DaySet.ALL))
        assertBlocks("I work noon to 5 p.m. Every day", work(DaySet.ALL, start = 12 * 60))
        assertBlocks("I work midnight to 5 a.m. Every day", work(DaySet.ALL, start = 0, end = 5 * 60))
        assertDaysOff("Nothing from 9 a.m. to 5 p.m. Every Friday off would be great", DaySet.FRIDAY)
    }

    @Test fun aLimitOrShiftInTheNextSentenceNamesNoCommitment() {
        val doneBy5 = SchedulePreferences(latestEnd = TimeLimit(17 * 60, PreferenceStrength.REQUIRED))
        val leaveBy4 = SchedulePreferences(latestEnd = TimeLimit(16 * 60, PreferenceStrength.REQUIRED))
        val startAfter10 = SchedulePreferences(earliestStart = TimeLimit(10 * 60, PreferenceStrength.REQUIRED))
        for ((text, expected) in listOf(
            "Tuesdays 6 p.m. to 8 p.m. I have to be done by 5" to doneBy5,
            "Tuesdays 1 p.m. to 3 p.m. I have to leave by 4" to leaveBy4,
            "Tuesdays 6 p.m. to 8 p.m. I have to start after 10" to startAfter10,
        )) assertEquals(text, expected, parse(text))
        assertBlocks("Tuesdays 1 p.m. to 3 p.m. I work 9-5 daily", listOf("Work", DaySet.ALL, 9 * 60, 17 * 60))
        assertUntouched("Tuesdays 1 p.m. to 3 p.m. I work 3 hours a day")
    }

    @Test fun aRepeatThatOpensAnotherSentenceLeavesTheDottedRangeAlone() {
        val noon = listOf("Blocked time", DaySet.ALL, 12 * 60, 13 * 60)
        for (text in listOf(
            "No classes from 12 p.m. to 1 p.m. Every Friday should be free",
            "No classes from 12 p.m. to 1 p.m. Every Friday should be off",
        )) {
            assertBlocks(text, noon)
            assertDaysOff(text, DaySet.FRIDAY)
        }
        val both = "No classes from 12 p.m. to 1 p.m. Every Friday and Monday should be free"
        assertBlocks(both, noon)
        assertDaysOff(both, DaySet.MONDAY, DaySet.FRIDAY)
        for (text in listOf(
            "No classes from 12 p.m. to 1 p.m. Daily max of 3 classes",
            "No classes from 12 p.m. to 1 p.m. Every day at most 3 classes",
        )) {
            assertBlocks(text, noon)
            assertCaps(text, 3, null)
        }
        val choir = "No classes from 12 p.m. to 1 p.m. Every Tuesday 6-8pm I have choir"
        assertEquals(choir, setOf(noon, listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60)), parse(choir).blockedTimes.map { it.facts() }.toSet())
        val friday = "No classes from 12 p.m. to 1 p.m. Every Friday, nothing after 3"
        assertBlocks(friday, noon)
        assertLimits(friday, null, null)
    }

    @Test fun aRepeatThatEndsItsSentenceStaysWithTheDottedRange() {
        fun work(days: DaySet) = listOf("Work", days, 9 * 60, 17 * 60)
        assertBlocks("No classes from 12 p.m. to 1 p.m. Every Friday.", listOf("Blocked time", DaySet.FRIDAY, 12 * 60, 13 * 60))
        assertBlocks("I work 9 a.m. to 5 p.m. Every Monday and Wednesday", work(DaySet.MONDAY.union(DaySet.WEDNESDAY)))
        assertBlocks("I work 9 a.m. to 5 p.m. Every Monday but not Fridays", work(DaySet.MONDAY))
        val limit = "I work 9 a.m. to 5 p.m. Every Monday, no classes before 10"
        assertBlocks(limit, work(DaySet.MONDAY))
        assertLimits(limit, 10 * 60, null)
    }

    @Test fun aSecondTimedDayAfterThenOrAlsoKeepsTheName() {
        for (link in listOf(" and then", ", then", " and also", ", and also")) {
            assertBlocks(
                "I have choir Tuesdays 6-8$link Thursdays 6-8",
                listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60),
                listOf("Choir", DaySet.THURSDAY, 18 * 60, 20 * 60),
            )
        }
        assertBlocks(
            "I work Mondays 9-5 and then Wednesdays 1-5",
            listOf("Work", DaySet.MONDAY, 9 * 60, 17 * 60),
            listOf("Work", DaySet.WEDNESDAY, 13 * 60, 17 * 60),
        )
        assertBlocks(
            "No classes Mondays 9-11 and then Wednesdays 1-5",
            listOf("Blocked time", DaySet.MONDAY, 9 * 60, 11 * 60),
            listOf("Blocked time", DaySet.WEDNESDAY, 13 * 60, 17 * 60),
        )
        assertBlocks(
            "I have choir Tuesdays 6-8 and then Thursdays 6-8 I have band",
            listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60),
            listOf("Band", DaySet.THURSDAY, 18 * 60, 20 * 60),
        )
    }

    @Test fun aRefusedListPrefersNoneOfItsTimes() {
        for (subject in listOf("small", "online")) {
            assertBands("No mornings on Fridays, $subject classes, or evenings")
            assertBands("No mornings, $subject classes, or evenings", avoided = listOf(MORNING))
        }
        assertBands("No mornings on Fridays, I want small classes, or evenings", preferred = listOf(EVENING))
    }

    @Test fun aNonWorkCommitmentAfterWorkKeepsLaterDaysOff() {
        val workMon = listOf("Work", DaySet.MONDAY, 9 * 60, 17 * 60)
        for ((text, second) in listOf(
            "I work Mondays 9-5 and then Wednesdays 1-5 I have choir, no Fridays" to "Choir",
            "I work Mondays 9-5 and also Wednesdays 1-5 I have choir, no Fridays" to "Choir",
            "I work Mondays 9-5, then Wednesdays 1-5 I have gym, no Fridays" to "Gym",
            "I work Mondays 9-5 and then Wednesdays 1-5 I have band, no Fridays" to "Band",
            "I work Mondays 9-5 and then Wednesdays 1-5 I have a meeting, no Fridays" to "Meeting",
        )) {
            assertBlocks(text, workMon, listOf(second, DaySet.WEDNESDAY, 13 * 60, 17 * 60))
            assertDaysOff(text, DaySet.FRIDAY)
        }
        val chained = "I work Mondays 9-5 and then Wednesdays 1-5 I have choir and also Fridays 1-3, no Saturdays"
        assertBlocks(
            chained,
            workMon,
            listOf("Choir", DaySet.WEDNESDAY, 13 * 60, 17 * 60),
            listOf("Choir", DaySet.FRIDAY, 13 * 60, 15 * 60),
        )
        assertDaysOff(chained, DaySet.SATURDAY)
        val denied = "I work Mondays 9-5 and then Wednesdays 1-5, not Fridays"
        assertBlocks(denied, workMon, listOf("Work", DaySet.WEDNESDAY, 13 * 60, 17 * 60))
        assertDaysOff(denied)
        val secondJob = "I work Mondays 9-5 and then Wednesdays 1-5 I have a second job, no Fridays"
        assertBlocks(secondJob, workMon, listOf("Second job", DaySet.WEDNESDAY, 13 * 60, 17 * 60))
        assertDaysOff(secondJob)
    }

    @Test fun aRepeatFollowedByAPauseLeavesTheDottedRangeAlone() {
        val noon = listOf("Blocked time", DaySet.ALL, 12 * 60, 13 * 60)
        for (text in listOf(
            "No classes from 12 p.m. to 1 p.m. Every Friday, done by 3",
            "No classes from 12 p.m. to 1 p.m. Every Friday, start after 10",
            "No classes from 12 p.m. to 1 p.m. Every Friday, I have to leave by 4",
            "No classes from 12 p.m. to 1 p.m. Every Friday, I must be done by 3",
            "No classes from 12 p.m. to 1 p.m. Every Friday, I can't start before 10",
            "No classes from 12 p.m. to 1 p.m. Every Friday, don't start before 10",
            "No classes from 12 p.m. to 1 p.m. Every Friday, I don't want mornings",
            "No classes from 12 p.m. to 1 p.m. Every Friday, prefer evenings",
            "No classes from 12 p.m. to 1 p.m. Every Friday, mornings are bad",
            "No classes from 12 p.m. to 1 p.m. Every Friday, ideally no mornings",
            "No classes from 12 p.m. to 1 p.m. Every Friday, and no mornings",
        )) {
            assertBlocks(text, noon)
            assertLimits(text, null, null)
            assertBands(text)
        }
        for (text in listOf(
            "No classes from 12 p.m. to 1 p.m. Every Friday; nothing after 3",
            "No classes from 12 p.m. to 1 p.m. Every Friday\nNothing after 3",
        )) {
            assertBlocks(text, noon)
            assertLimits(text, null, 15 * 60)
            assertBands(text)
        }
    }

    @Test fun aSameSentenceLimitShiftOrRefusalNamesNoCommitment() {
        val choirTue = listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60)
        val choirThu = listOf("Choir", DaySet.THURSDAY, 18 * 60, 20 * 60)
        val doneBy5 = "I have choir Tuesdays 6-8 and then Thursdays 6-8 I have to be done by 5"
        assertBlocks(doneBy5, choirTue, choirThu)
        assertLimits(doneBy5, null, 17 * 60)
        val leaveBy4 = "I have choir Tuesdays 6-8 and then Thursdays 6-8 I have to leave by 4"
        assertBlocks(leaveBy4, choirTue, choirThu)
        assertLimits(leaveBy4, null, 16 * 60)
        val startAfter10 = "I have choir Tuesdays 6-8 and then Thursdays 6-8 I have to start after 10"
        assertBlocks(startAfter10, choirTue, choirThu)
        assertLimits(startAfter10, 10 * 60, null)
        val dailyWork = "I have choir Tuesdays 6-8 and then Thursdays 6-8 I work 9-5 daily"
        assertBlocks(dailyWork, choirTue, choirThu, listOf("Work", DaySet.ALL, 9 * 60, 17 * 60))
        for (text in listOf(
            "I have choir Tuesdays 6-8 and also Thursdays 6-8 I have no preference",
            "I have choir Tuesdays 6-8 and then Thursdays 6-8 I have nothing else",
        )) assertBlocks(text, choirTue, choirThu)
        val single = "Tuesdays 6-8 I have to be done by 5"
        assertBlocks(single)
        assertLimits(single, null, 17 * 60)
    }

    @Test fun aRefusedListWithDeniedSettingsOrTwoEndingBandsPrefersNothing() {
        for (text in listOf(
            "No mornings on Fridays, no online classes, or evenings",
            "No mornings on Fridays, no back-to-back classes, or evenings",
            "No mornings on Fridays, no waitlists, or evenings",
            "No mornings on Fridays, no full classes, or evenings",
            "No mornings on Fridays, small classes, evenings, or nights",
            "No mornings on Fridays, small classes, and evenings",
            "No mornings on Fridays, small classes, evenings, and nights",
        )) assertBands(text)
        assertBands("I like mornings, no waitlists, and evenings", preferred = listOf(MORNING, EVENING))
        assertBands("No mornings on Fridays, I want small classes, evenings, or nights", preferred = listOf(EVENING, NIGHT))
    }

    @Test fun aNewWishAfterARefusalKeepsEveryTimeItNames() {
        for (text in listOf(
            "No mornings, ideally afternoons or evenings",
            "I hate mornings, ideally afternoons or evenings",
            "I can't do mornings, so afternoons or evenings",
            "No mornings, hopefully afternoons and evenings",
        )) assertBands(text, preferred = listOf(AFTERNOON, EVENING), avoided = listOf(MORNING))
        assertBands("No mornings on Fridays, ideally afternoons or evenings", preferred = listOf(AFTERNOON, EVENING))
        for (text in listOf(
            "No Fridays, ideally mornings or afternoons",
            "No classes on Fridays, mornings and afternoons please",
        )) {
            assertBands(text, preferred = listOf(MORNING, AFTERNOON))
            assertDaysOff(text, DaySet.FRIDAY)
        }
        val online = "No Fridays, online classes and evenings"
        assertBands(online, preferred = listOf(EVENING))
        assertDaysOff(online, DaySet.FRIDAY)
        assertFormat(online, FormatPreference.ONLINE)
        assertBands("I like mornings, no Fridays, online classes and evenings", preferred = listOf(MORNING, EVENING))
        assertBands("No mornings on Fridays, small classes, or evenings please")
    }

    @Test fun aNamedCommitmentKeepsItsBlockBesideAClockTimeOrRefusal() {
        val choir = listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60)
        fun monday(label: String) = listOf(label, DaySet.MONDAY, 9 * 60, 17 * 60)
        for ((text, block) in listOf(
            "Tuesdays 6-8 I have choir at 6" to choir,
            "Tuesdays 6-8 for choir at 6" to choir,
            "Tuesdays 6-8 I have choir starting at 6" to choir,
            "Tuesdays 6-8 I have choir with no breaks" to choir,
            "Mondays 9-5 I work from 9" to monday("Work"),
            "Mondays 9-5 I work until 5" to monday("Work"),
            "Mondays 9-5 I have a job I can't skip" to monday("Job"),
            "Mondays 9-5 I have a job I can't leave until 5" to monday("Job"),
            "from 18:00 to 20:00 on Mondays I have chess club at 18:00" to listOf("Chess club", DaySet.MONDAY, 18 * 60, 20 * 60),
        )) {
            assertBlocks(text, block)
            assertLimits(text, null, null)
            assertDaysOff(text)
        }
    }

    @Test fun aRequestAfterANamedCommitmentIsStillRead() {
        val choir = listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60)
        val limit = "Tuesdays 6-8 I have choir I have to be done by 5"
        assertBlocks(limit, choir)
        assertLimits(limit, null, 17 * 60)
        for (text in listOf("Tuesdays 6-8 I have choir no Fridays", "Tuesdays 6-8 I have choir at 6 no Fridays")) {
            assertBlocks(text, choir)
            assertDaysOff(text, DaySet.FRIDAY)
        }
        val mornings = "Tuesdays 6-8 I have choir no mornings"
        assertBlocks(mornings, choir)
        assertBands(mornings, avoided = listOf(MORNING))
        for (text in listOf(
            "Tuesdays 6-8 I have to leave by 4",
            "Tuesdays 6-8 I have to start after 10",
            "Tuesdays 6-8 I have to be on campus by 9",
            "Mondays 9-5 I have classes until 5",
            "Tuesdays 6-8 I have no preference",
            "Tuesdays 6-8 I have nothing else",
            "Tuesdays 1-3 is when I don't mind class",
        )) assertBlocks(text)
    }

    @Test fun aCourtesyAfterARepeatKeepsItWithTheDottedRange() {
        val friday = listOf("Blocked time", DaySet.FRIDAY, 12 * 60, 13 * 60)
        for (ending in listOf(", please", ", please.", ", thanks", ", thank you!", ",", " please")) {
            assertBlocks("No classes from 12 p.m. to 1 p.m. Every Friday$ending", friday)
        }
        val request = "No classes from 12 p.m. to 1 p.m. Every Friday, please, done by 3"
        assertBlocks(request, listOf("Blocked time", DaySet.ALL, 12 * 60, 13 * 60))
    }

    @Test fun aWishOpenedAfterARefusalKeepsTheTimesAfterItsOtherSubjects() {
        for ((text, preferred) in listOf(
            "No mornings, ideally online classes and evenings" to listOf(EVENING),
            "No mornings, hopefully small classes and evenings" to listOf(EVENING),
            "No mornings, so online classes and evenings" to listOf(EVENING),
            "No mornings, so small classes, afternoons or evenings" to listOf(AFTERNOON, EVENING),
            "No mornings, so small classes, afternoons and evenings" to listOf(AFTERNOON, EVENING),
        )) assertBands(text, preferred = preferred, avoided = listOf(MORNING))
        for (text in listOf(
            "No mornings on Fridays, ideally online classes and evenings",
            "No mornings on Fridays, so online classes and evenings",
        )) {
            assertBands(text, preferred = listOf(EVENING))
            assertFormat(text, FormatPreference.ONLINE)
        }
        // A softener that ends the refusal, or a later refusal, opens no wish.
        for (text in listOf(
            "No mornings on Fridays please, small classes, or evenings",
            "No mornings on Fridays, ideally small classes, no waitlists, or evenings",
            "No mornings on Fridays, so no online classes, or evenings",
        )) assertBands(text)
    }

    @Test fun aCommitmentsOwnRefusalSetsNoWeeklyLimit() {
        val job = listOf("Job", DaySet.MONDAY, 9 * 60, 17 * 60)
        for (text in listOf(
            "Mondays 9-5 I have a job I can't leave until 5 no Fridays",
            "Mondays 9-5 I have a job from 9 I can't leave until 5 no Fridays",
            "Mondays 9-5 I have a job I can't leave before 5 no Fridays",
            "Mondays 9-5 I have a job I can't get off until 5 no Fridays",
        )) {
            assertBlocks(text, job)
            assertLimits(text, null, null)
            assertDaysOff(text, DaySet.FRIDAY)
        }
        val denied = "Tuesdays 6-8 I have a job I can't leave until 5 not Fridays"
        assertBlocks(denied, listOf("Job", DaySet.TUESDAY, 18 * 60, 20 * 60))
        assertLimits(denied, null, null)
        assertDaysOff(denied)
    }

    @Test fun aLimitAfterANamedCommitmentIsStillRead() {
        val choir = listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60)
        for ((text, earliest, latest) in listOf(
            Triple("Tuesdays 6-8 I have choir at 6 no classes before 10", 10 * 60, null),
            Triple("Tuesdays 6-8 I have choir at 6 no classes after 4", null, 16 * 60),
            Triple("Tuesdays 6-8 I have choir not before 10", 10 * 60, null),
            Triple("Tuesdays 6-8 I have choir at 6 not before 10", 10 * 60, null),
            Triple("Tuesdays 6-8 I have choir never before 10", 10 * 60, null),
            Triple("Tuesdays 6-8 I have choir no later than 5", null, 17 * 60),
            Triple("Tuesdays 6-8 I have choir finish by 5", null, 17 * 60),
            Triple("Tuesdays 6-8 I have choir leaving by 5", null, 17 * 60),
        )) {
            assertBlocks(text, choir)
            assertLimits(text, earliest, latest)
        }
        val friday = "Tuesdays 6-8 I have choir at 6 no classes on Fridays"
        assertBlocks(friday, choir)
        assertDaysOff(friday, DaySet.FRIDAY)
        val job = "Mondays 9-5 I have a job from 9 no classes before 10"
        assertBlocks(job, listOf("Job", DaySet.MONDAY, 9 * 60, 17 * 60))
        assertLimits(job, 10 * 60, null)
    }

    @Test fun aTimeDescribedByARequestIsNoCommitment() {
        for ((text, earliest, latest) in listOf(
            Triple("Tuesdays 6-8 is when I have to be done by 5", null, 17 * 60),
            Triple("Tuesdays 6-8 is when I prefer to be done by 5", null, 17 * 60),
            Triple("Tuesdays 6-8 is when I have to leave by 4", null, 16 * 60),
            Triple("Tuesdays 6-8 is when I want to start after 10", 10 * 60, null),
            Triple("Tuesdays 6-8 is when I should be done by 5", null, 17 * 60),
            Triple("Tuesdays 6-8 I have class until 8", null, 20 * 60),
            Triple("Mondays 9-5 I have to be in class until 5", null, 17 * 60),
            Triple("Mondays 9-5 I have to arrive by 9", null, null),
            Triple("Mondays 9-5 I have to wrap up by 5", null, null),
            Triple("Mondays 9-5 I have to stay until 5", null, null),
            Triple("Tuesdays 6-8 is when I have time", null, null),
        )) {
            assertBlocks(text)
            assertLimits(text, earliest, latest)
        }
        val choir = listOf("Choir", DaySet.TUESDAY, 18 * 60, 20 * 60)
        for (text in listOf("Tuesdays 6-8 is when I have choir", "Tuesdays 6-8 is when I have choir at 6")) assertBlocks(text, choir)
        assertBlocks("Tuesdays 6-8 I have yoga class until 8", listOf("Yoga class", DaySet.TUESDAY, 18 * 60, 20 * 60))
    }

    @Test fun aCourtesyBeforeTheNextRequestKeepsTheRepeatWithTheDottedRange() {
        val friday = listOf("Blocked time", DaySet.FRIDAY, 12 * 60, 13 * 60)
        for (ending in listOf(", please; done by 3", ", please\nDone by 3", ", thanks\nDone by 3")) {
            val text = "No classes from 12 p.m. to 1 p.m. Every Friday$ending"
            assertBlocks(text, friday)
            assertLimits(text, null, 15 * 60)
        }
        val mornings = "No classes from 12 p.m. to 1 p.m. Every Friday, thanks; no mornings"
        assertBlocks(mornings, friday)
        assertBands(mornings, avoided = listOf(MORNING))
    }

    @Test(timeout = 20_000) fun repeatedCourtesiesAreReadInLinearTime() {
        // The desktop JVM remembers failed positions in a loop, which hides exponential backtracking that other
        // regex engines show. It stops doing so for a pattern with a back reference, so an unused one is added here.
        val unremembered = Regex(SentenceReader.DOTTED_REPEAT.pattern + """(?:(?<unused>z)\k<unused>)?""")
        for (courtesy in listOf(" please", ", please", " thank you")) {
            val text = "No classes from 12 p.m. to 1 p.m. Every Friday" + courtesy.repeat(200) + " x"
            // The first comma ends the repeat by itself. Without one, "x" leaves nothing to match.
            assertEquals(courtesy, courtesy.startsWith(","), unremembered.containsMatchIn(text))
            parse(text)
        }
    }

    @Test fun aCueAfterTheLastTimedDayCoversTheWholeCourseList() {
        for (link in listOf(" and", ",", " and then")) {
            val wish = "Morning courses Tuesdays 9-11$link Thursdays 9-11 are great"
            assertBlocks(wish)
            assertBands(wish, preferred = listOf(MORNING))
            assertUntouched("Morning courses Tuesdays 9-11$link Thursdays 9-11 are fine")
        }
    }

    @Test fun aContrastStopsWeekdaysFromSpreadingInEitherDirection() {
        for (contrast in listOf("however", "whereas", "otherwise")) {
            val forward = "On Fridays, nothing before 10, $contrast I need to be done by 5"
            assertEquals(forward, SchedulePreferences(latestEnd = TimeLimit(17 * 60, PreferenceStrength.REQUIRED)), parse(forward))
            val backward = "Nothing before 10, $contrast I need to be done by 5 on Fridays"
            assertEquals(backward, SchedulePreferences(earliestStart = TimeLimit(10 * 60, PreferenceStrength.REQUIRED)), parse(backward))
        }
    }

    @Test fun aLimitWithItsOwnDaysKeepsThem() {
        assertLimits("Nothing before 10 on weekdays and nothing after 4 on Fridays", 10 * 60, null)
        assertLimits("Nothing before 10 on weekdays, nothing after 4 on Fridays", 10 * 60, null)
        assertLimits("Nothing after 4 on Fridays and nothing before 10 on weekdays", 10 * 60, null)
        assertLimits("Nothing before 10 every day and nothing after 4 on Fridays", 10 * 60, null)
        assertLimits("Nothing before 10 on Tuesdays and Thursdays, or after 4 on weekdays", null, 16 * 60)
        assertLimits("On Fridays nothing after 3 and on weekdays nothing before 10", 10 * 60, null)
        assertLimits("Nothing before 10, on Fridays nothing after 4", 10 * 60, null)
    }

    @Test fun aWeekdayWithItsOwnRequestLeavesLaterLimitsWeekly() {
        for (text in listOf(
            "Fridays off, nothing before 10, nothing after 4",
            "No classes on Fridays, nothing before 10 and nothing after 4",
            "I work Fridays, nothing before 10, nothing after 4",
        )) {
            assertLimits(text, 10 * 60, 16 * 60)
            assertDaysOff(text, DaySet.FRIDAY)
        }
        assertLimits("Nothing before 10, I like mornings, nothing after 4 on Fridays", 10 * 60, null)
    }

    @Test fun allDayWorkRequiresTheDayEvenWithoutAnExplicitRequestForTimeOff() {
        val work = parse("I work Fridays")
        assertEquals(DaySet.FRIDAY, work.daysOff)
        assertEquals(PreferenceStrength.REQUIRED, work.daysOffStrength)
        assertTrue(work.blockedTimes.isEmpty())
    }

    @Test fun denyingWorkLeavesDaysOffAlone() {
        assertUntouched("I don't work Fridays")
        val wish = parse("I don't work Fridays, I'd like Mondays off")
        assertEquals(DaySet.MONDAY, wish.daysOff)
        assertEquals(PreferenceStrength.PREFERRED, wish.daysOffStrength)
    }

    @Test fun aBareNotAfterWorkDeniesWorkInsteadOfTakingTheDayOff() {
        for (text in listOf(
            "I work Fridays, not Mondays",
            "I work Fridays but not Mondays",
            "I work Fridays, but not Mondays",
            "I work Fridays, not on Mondays",
        )) {
            val prefs = parse(text)
            assertEquals(text, DaySet.FRIDAY, prefs.daysOff)
            assertEquals(text, PreferenceStrength.REQUIRED, prefs.daysOffStrength)
        }
        assertDaysOff("I work Tuesdays and Thursdays, not Mondays", DaySet.TUESDAY, DaySet.THURSDAY)
        // An explicit no-classes request after a work statement still takes the day off.
        val noClasses = parse("I work Fridays, no classes on Mondays")
        assertEquals(DaySet.FRIDAY.union(DaySet.MONDAY), noClasses.daysOff)
        assertEquals(PreferenceStrength.REQUIRED, noClasses.daysOffStrength)
    }

    @Test fun everyDeniedWorkdayStaysFree() {
        for (text in listOf(
            "I work Fridays, not Mondays, not Wednesdays",
            "I work Fridays, not Mondays and not Wednesdays",
            "I work Fridays, I don't Mondays",
            "I work Fridays, I dont Mondays",
            "I work Fridays, can't Mondays",
            "I work Fridays, cant Mondays",
            "I work Fridays, won't Mondays",
            "I work Fridays, wont Mondays",
            "I work Fridays, just not Mondays",
            "I work Fridays, though not Mondays",
            "I work Fridays, yet not Mondays",
            "I work Fridays; not Mondays",
            "I work Fridays - not Mondays",
            "I work Fridays (not Mondays)",
            "I work Fridays, I don't work Mondays",
            "I work Fridays, I dont work Mondays",
            "I work Fridays, cant work Mondays",
        )) {
            val prefs = parse(text)
            assertEquals(text, DaySet.FRIDAY, prefs.daysOff)
            assertEquals(text, PreferenceStrength.REQUIRED, prefs.daysOffStrength)
        }
    }

    @Test fun refusingClassesAfterWorkStillTakesTheDayOff() {
        for ((text, days) in listOf(
            "I work Fridays, no Tuesday classes" to DaySet.TUESDAY,
            "I work Fridays, no Monday or Wednesday classes" to DaySet.MONDAY.union(DaySet.WEDNESDAY),
            "I work Fridays, no weekend classes" to DaySet.SATURDAY.union(DaySet.SUNDAY),
            "I work Fridays, no Monday courses" to DaySet.MONDAY,
            "I work Fridays, no Monday sections" to DaySet.MONDAY,
            "I work Fridays, not Wednesdays, no Monday classes" to DaySet.MONDAY,
            "I work Fridays, I can't do Mondays" to DaySet.MONDAY,
            "I work Fridays\nNo Mondays" to DaySet.MONDAY,
        )) {
            val prefs = parse(text)
            assertEquals(text, DaySet.FRIDAY.union(days), prefs.daysOff)
            assertEquals(text, PreferenceStrength.REQUIRED, prefs.daysOffStrength)
        }
        assertDaysOff("I work Fridays 1-3, no Monday classes", DaySet.MONDAY)
        assertBlocks("I work Fridays 1-3, no Monday classes", listOf("Work", DaySet.FRIDAY, 13 * 60, 15 * 60))
        assertDaysOff("choir Tuesdays 6-8, no Fridays", DaySet.FRIDAY)
    }

    @Test fun deniedDaysAfterAnyShiftAreNotDaysOff() {
        for ((text, label) in listOf(
            "I work Fridays 1-3, not Mondays, not Wednesdays" to "Work",
            "I work Fridays 1-3, not Mondays 2-4" to "Work",
            "I have work Fridays 1-3, but not Mondays" to "Work",
            "work Fridays 1-3, but not Mondays" to "Work",
            "I'm working Fridays 1-3, but not Mondays" to "Working",
            "my shift Fridays 1-3, but not Mondays" to "Shift",
            "choir Fridays 1-3, but not Mondays" to "Choir",
        )) {
            assertBlocks(text, listOf(label, DaySet.FRIDAY, 13 * 60, 15 * 60))
            assertDaysOff(text)
        }
        val shifts = "I work Fridays 1-3 and Saturdays 2-4, but not Mondays"
        assertBlocks(shifts, listOf("Work", DaySet.FRIDAY, 13 * 60, 15 * 60), listOf("Work", DaySet.SATURDAY, 14 * 60, 16 * 60))
        assertDaysOff(shifts)
    }

    @Test fun aDeniedDayDoesNotConsumeTheNextShift() {
        for (text in listOf(
            "I work Fridays 1-3, not Mondays, Saturdays 2-4",
            "I work Fridays 1-3, not Mondays, and Saturdays 2-4",
            "I work Fridays 1-3, not Mondays, not Wednesdays, Saturdays 2-4",
            "I work Fridays 1-3, not Mondays 2-4, Saturdays 2-4",
        )) {
            assertBlocks(text, listOf("Work", DaySet.FRIDAY, 13 * 60, 15 * 60), listOf("Work", DaySet.SATURDAY, 14 * 60, 16 * 60))
            assertDaysOff(text)
        }
    }

    @Test fun aFinalOrKeepsTheHoursInTheDeniedList() {
        val text = "I work Tuesdays 1-3, not Mondays, Wednesdays, or Fridays 2-4"
        assertBlocks(text, listOf("Work", DaySet.TUESDAY, 13 * 60, 15 * 60))
        assertDaysOff(text)
    }

    @Test fun deniedWorkdaysStayTogetherWithoutASerialComma() {
        for (join in listOf("or", "nor")) {
            val text = "I work Tuesdays 1-3, not Mondays, Wednesdays $join Fridays 2-4"
            assertBlocks(text, listOf("Work", DaySet.TUESDAY, 13 * 60, 15 * 60))
            assertDaysOff(text)
        }
    }

    @Test fun aDeniedDayAfterATimedShiftLeavesTheNextDayOff() {
        val text = "I work Fridays 1-3, not Mondays, Saturdays off"
        assertBlocks(text, listOf("Work", DaySet.FRIDAY, 13 * 60, 15 * 60))
        assertDaysOff(text, DaySet.SATURDAY)
    }

    @Test fun aDeniedDayAfterAllDayWorkLeavesTheNextDayOff() {
        val text = "I work Fridays, not Mondays, Saturdays off"
        assertDaysOff(text, DaySet.FRIDAY, DaySet.SATURDAY)
        assertBlocks(text)
    }

    @Test fun timedWorkBlocksOnlyTheShift() {
        val work = parse("I work Fridays 1-3")
        assertTrue(work.daysOff.isEmpty)
        assertEquals(listOf("Work", DaySet.FRIDAY, 13 * 60, 15 * 60), work.blockedTimes.single().facts())
        val denied = parse("I work Fridays 1-3, but not Mondays")
        assertTrue(denied.daysOff.isEmpty)
        assertEquals(work.blockedTimes.single().facts(), denied.blockedTimes.single().facts())
        val wish = parse("I work Fridays 1-3, I'd like Mondays off")
        assertEquals(DaySet.MONDAY, wish.daysOff)
        assertEquals(PreferenceStrength.PREFERRED, wish.daysOffStrength)
    }

    @Test fun workMakesADayOffRequired() {
        val work = parse("I work Fridays so I need them off")
        assertEquals(DaySet.FRIDAY, work.daysOff)
        assertEquals(PreferenceStrength.REQUIRED, work.daysOffStrength)
        assertEquals(PreferenceStrength.REQUIRED, parse("no classes on Tuesday or Thursday").daysOffStrength)
        assertEquals(PreferenceStrength.PREFERRED, parse("Would love Mondays free if possible").daysOffStrength)
    }

    // Formats

    @Test fun formatRequestsWithDaysAndTimesDoNotBlockClasses() {
        for ((text, format) in listOf(
            "I want online courses Tuesdays 1-3" to FormatPreference.ONLINE,
            "I prefer hybrid sections on Tuesdays 1-3" to FormatPreference.HYBRID,
            "I prefer sections online on Tuesdays 1-3" to FormatPreference.ONLINE,
            "I want in person sections 1-3 on Tuesdays" to FormatPreference.IN_PERSON,
            "I want a remote class Tuesdays 1-3" to FormatPreference.ONLINE,
        )) {
            val prefs = parse(text)
            assertEquals(text, format, prefs.format)
            assertTrue(text, prefs.blockedTimes.isEmpty())
        }
        assertBlocks("remote job Tuesdays 1-3", listOf("Remote job", DaySet.TUESDAY, 13 * 60, 15 * 60))
    }

    @Test fun wishedClassRequestsInAnyModifierOrderAreNotBlockedTimes() {
        for (text in listOf(
            "I want courses online Tuesdays 1-3",
            "I want online courses only Tuesdays 1-3",
            "I want morning courses Tuesdays 9-11",
        )) assertTrue(text, parse(text).blockedTimes.isEmpty())
        assertFormat("I want courses online Tuesdays 1-3", FormatPreference.ONLINE)
        assertFormat("I want online courses only Tuesdays 1-3", FormatPreference.ONLINE)
        assertBands("I want morning courses Tuesdays 9-11", preferred = listOf(MORNING))
        // Without a wish cue the same words stay a commitment.
        assertBlocks("yoga class Tuesdays 6-7", listOf("Yoga class", DaySet.TUESDAY, 18 * 60, 19 * 60))
        assertBlocks("morning courses Tuesdays 9-11", listOf("Morning courses", DaySet.TUESDAY, 9 * 60, 11 * 60))
    }

    @Test fun aClassWishAnywhereInAListBlocksNothing() {
        for ((text, format, bands) in listOf(
            // All three formats are named, so none is preferred over the others.
            Triple("I want online, hybrid, or courses in person Tuesdays 1-3", FormatPreference.NO_PREFERENCE, emptyList<TimeBand>()),
            Triple("I prefer mornings and courses online Tuesdays 1-3", FormatPreference.ONLINE, listOf(MORNING)),
            Triple("I prefer morning and evening courses Tuesdays 9-11", FormatPreference.NO_PREFERENCE, listOf(MORNING, EVENING)),
            Triple("I want online courses Tuesdays 1-3, morning courses Thursdays 9-11", FormatPreference.ONLINE, listOf(MORNING)),
            Triple("I want online courses Tuesdays 1-3 and morning courses Thursdays 9-11", FormatPreference.ONLINE, listOf(MORNING)),
            Triple("I want online Tuesdays 1-3", FormatPreference.ONLINE, emptyList<TimeBand>()),
            Triple("Courses online preferred Tuesdays 1-3", FormatPreference.ONLINE, emptyList<TimeBand>()),
            Triple("Online courses preferred Tuesdays 1-3", FormatPreference.ONLINE, emptyList<TimeBand>()),
            Triple("Morning courses preferred Tuesdays 9-11", FormatPreference.NO_PREFERENCE, listOf(MORNING)),
            Triple("Morning courses Tuesdays 9-11 preferred", FormatPreference.NO_PREFERENCE, listOf(MORNING)),
            Triple("Online courses ideally Tuesdays 1-3", FormatPreference.ONLINE, emptyList<TimeBand>()),
            Triple("Online courses please Tuesdays 1-3", FormatPreference.ONLINE, emptyList<TimeBand>()),
            Triple("Online courses Tuesdays 1-3, please", FormatPreference.ONLINE, emptyList<TimeBand>()),
            Triple("Ideally courses online Tuesdays 1-3", FormatPreference.ONLINE, emptyList<TimeBand>()),
        )) {
            val prefs = parse(text)
            assertTrue(text, prefs.blockedTimes.isEmpty())
            assertEquals(text, format, prefs.format)
            assertEquals(text, bands, prefs.preferredBands)
        }
    }

    @Test fun aSoftenerCanSeparateACourseWishFromItsHours() {
        val text = "I want morning courses, preferably Tuesdays 9-11"
        assertBands(text, preferred = listOf(MORNING))
        assertBlocks(text)
    }

    @Test fun aCourseWishCarriesAcrossASecondTimedDay() {
        val text = "I want online courses Tuesdays 1-3 and Thursdays 1-3, morning courses Fridays 9-11"
        assertBlocks(text)
        assertFormat(text, FormatPreference.ONLINE)
        assertBands(text, preferred = listOf(MORNING))
    }

    @Test fun courseWishesSurviveTimedDayRemoval() {
        for (text in listOf(
            "Online courses Tuesdays 1-3 are great, morning courses Fridays 9-11",
            "Online courses Tuesdays 1-3 are preferable, morning courses Fridays 9-11",
        )) {
            assertBlocks(text)
            assertFormat(text, FormatPreference.ONLINE)
            assertBands(text, preferred = listOf(MORNING))
        }
        assertUntouched(
            "Online courses Tuesdays 1-3 are fine, morning courses Fridays 9-11",
            "Morning courses Tuesdays 9-11 are fine, evening courses Thursdays 6-8",
        )
        val bothBands = "Morning courses Tuesdays 9-11 are great, evening courses Thursdays 6-8"
        assertBlocks(bothBands)
        assertFormat(bothBands, FormatPreference.NO_PREFERENCE)
        assertBands(bothBands, preferred = listOf(MORNING, EVENING))
        for (text in listOf(
            "I want online courses Tuesdays 1-3 and on Thursdays 1-3, morning courses Fridays 9-11",
            "I want online courses on Mondays 1-3, on Tuesdays 1-3, morning courses Fridays 9-11",
            "I want online courses Tuesdays 1-3, every Thursday 1-3, morning courses Fridays 9-11",
        )) {
            assertBlocks(text)
            assertFormat(text, FormatPreference.ONLINE)
            assertBands(text, preferred = listOf(MORNING))
        }
        val softened = "Online courses Tuesdays 1-3 are great, preferably Fridays 9-11"
        assertBlocks(softened)
        assertFormat(softened, FormatPreference.ONLINE)
        assertBands(softened)
        // Without a wish cue the same words stay commitments.
        assertBlocks("yoga class Tuesdays 6-7", listOf("Yoga class", DaySet.TUESDAY, 18 * 60, 19 * 60))
        assertBlocks("morning courses Tuesdays 9-11", listOf("Morning courses", DaySet.TUESDAY, 9 * 60, 11 * 60))
    }

    @Test fun indifferenceCarriesAcrossASecondTimedDay() {
        assertUntouched("I don't mind online courses Tuesdays 1-3 and Wednesdays 1-3 and morning courses Thursdays 9-11")
    }

    @Test fun aWishAfterTheCourseWordsCarriesToTheNextClause() {
        val text = "Online courses are great, preferably Tuesdays 1-3"
        assertBlocks(text)
        assertFormat(text, FormatPreference.ONLINE)
        assertUntouched("Online courses are fine, preferably Tuesdays 1-3")
    }

    @Test fun indifferenceCarriesAcrossTimedCourseBandsAndFormats() {
        val base = SchedulePreferences(timeOfDay = mapOf(MORNING to TimePreference.AVOID), format = FormatPreference.HYBRID)
        for (text in listOf(
            "I don't mind online courses Tuesdays 1-3 and morning courses Thursdays 9-11",
            "I don't mind morning courses Thursdays 9-11 and online courses Tuesdays 1-3",
        )) assertEquals(text, base, parse(text, base))
    }

    @Test fun classesTheStudentDoesNotMindAreNeitherBlockedNorPreferred() {
        assertUntouched(
            "I don't mind morning courses Tuesdays 9-11",
            "I'm fine with courses online Tuesdays 1-3",
            "I'm ok with morning courses Tuesdays 9-11",
            "Morning courses Tuesdays 9-11 are fine",
        )
    }

    @Test fun aWishDoesNotTurnTheNextCommitmentIntoAClassRequest() {
        assertBlocks("I want online courses, yoga class Tuesdays 6-7", listOf("Yoga class", DaySet.TUESDAY, 18 * 60, 19 * 60))
        assertBlocks("I prefer mornings and soccer practice Tuesdays 6-8", listOf("Soccer practice", DaySet.TUESDAY, 18 * 60, 20 * 60))
        assertBlocks("I want Fridays off, morning courses Tuesdays 9-11", listOf("Morning courses", DaySet.TUESDAY, 9 * 60, 11 * 60))
        assertBlocks("I have morning courses Tuesdays 9-11", listOf("Morning courses", DaySet.TUESDAY, 9 * 60, 11 * 60))
    }

    @Test fun negatedFormatsAreNotChosen() {
        assertFormat("no online classes", FormatPreference.IN_PERSON)
        assertFormat("not online or hybrid", FormatPreference.IN_PERSON)
        assertFormat("no online, hybrid, or remote classes", FormatPreference.IN_PERSON)
        assertFormat("no classes in person", FormatPreference.ONLINE)
        assertFormat("no in person or online classes", FormatPreference.HYBRID)
        assertFormat("no hybrid", FormatPreference.NO_PREFERENCE)
        assertFormat("not online, in person", FormatPreference.IN_PERSON)
        assertFormat("prefer in person, not online", FormatPreference.IN_PERSON)
        assertFormat("in person rather than online", FormatPreference.IN_PERSON)
        assertFormat("prefer online over in person", FormatPreference.ONLINE)
        assertFormat("online is fine but I prefer in person", FormatPreference.IN_PERSON)
    }

    @Test fun coordinatedFormatsKeepTheUnnamedOneLast() {
        assertFormat("in person or hybrid", FormatPreference.IN_PERSON)
        assertFormat("hybrid or online", FormatPreference.ONLINE)
        assertFormat("in-person and hybrid, not online", FormatPreference.IN_PERSON)
        assertFormat("online or in person", FormatPreference.NO_PREFERENCE)
        assertFormat("hybrid", FormatPreference.HYBRID)
    }

    @Test fun whereTheStudentLivesOrWorksIsNotAFormat() {
        assertUntouched("I live on campus")
        assertFormat("fewer days on campus", FormatPreference.NO_PREFERENCE)
        assertEquals(DayLayout.FEWER_DAYS, parse("fewer days on campus").dayLayout)
        assertFormat("I work remotely, prefer in person", FormatPreference.IN_PERSON)
        assertFormat("remote job, in person classes", FormatPreference.IN_PERSON)
    }

    // Clock times

    @Test fun fourDigitMorningCutoffsStayInTheMorning() {
        assertLimits("Nothing after 1000 hours", null, 10 * 60)
        assertLimits("Nothing after 1100 hours", null, 11 * 60)
        assertLimits("Nothing after 1030", null, 10 * 60 + 30)
        assertLimits("Done by 1145hrs", null, 11 * 60 + 45)
        assertLimits("Done by 10", null, 22 * 60)
        assertLimits("Done by 1030pm", null, 22 * 60 + 30)
    }

    @Test fun twentyFourHourTimesAreReadAsWritten() {
        assertLimits("done by 17:30", null, 17 * 60 + 30)
        assertLimits("no classes before 0900", 9 * 60, null)
        assertLimits("nothing after 1800", null, 18 * 60)
        assertLimits("nothing after 1800 hours", null, 18 * 60)
        assertLimits("start at 10:00, end at 16:00", 10 * 60, 16 * 60)
        assertLimits("classes from 09:00 to 15:00", 9 * 60, 15 * 60)
        assertLimits("I can't do classes after 17:00", null, 17 * 60)
        assertLimits("start after 13:00", 13 * 60, null)
        assertBlocks("practice Mon and Wed 13:00-15:30", listOf("Practice", DaySet.MONDAY.union(DaySet.WEDNESDAY), 13 * 60, 15 * 60 + 30))
        assertBlocks("from 18:00 to 20:00 on Mondays I have chess club", listOf("Chess club", DaySet.MONDAY, 18 * 60, 20 * 60))
        assertUntouched("nothing before 24:00", "nothing after 25:00", "done by 17:75", "start after 13pm")
    }

    @Test fun bareHoursAreReadTheWayAStudentMeansThem() {
        assertLimits("Done by 5", null, 17 * 60)
        assertLimits("nothing after 8", null, 20 * 60)
        assertLimits("done by 12", null, 12 * 60)
        assertLimits("nothing before 1", 13 * 60, null)
        assertLimits("don't start before 8", 8 * 60, null)
        assertLimits("no classes before ten", 10 * 60, null)
        assertLimits("no classes before 10. Done by 5 p.m. please", 10 * 60, 17 * 60)
    }

    @Test fun wordsAfterATimeAreNotAPartOfTheDay() {
        for (text in listOf("nothing before 10 in the morning", "no classes after 3 in the afternoon", "no classes before noon")) {
            assertTrue(text, parse(text).timeOfDay.isEmpty())
        }
        assertLimits("no classes after 3 in the afternoon", null, 15 * 60)
        assertLimits("no classes before noon", 12 * 60, null)
        assertBands("no classes at midday", avoided = listOf(MIDDAY))
        assertTrue(parse("lunch at noon").timeOfDay.isEmpty())
    }

    @Test fun negationDecidesWhichEndOfTheDayIsLimited() {
        assertLimits("no classes before 10 or after 4", 10 * 60, 16 * 60)
        assertLimits("start after 10 and done by 4", 10 * 60, 16 * 60)
        assertLimits("classes between 10 and 4", 10 * 60, 16 * 60)
        assertLimits("don't want classes before 9:30", 9 * 60 + 30, null)
        assertLimits("no earlier than 11", 11 * 60, null)
        assertLimits("no later than 5pm", null, 17 * 60)
        assertLimits("can't start until 10", 10 * 60, null)
        assertLimits("I work until 3", 15 * 60, null)
        assertLimits("I'm busy after 6", null, 18 * 60)
        assertLimits("10am or later", 10 * 60, null)
        assertLimits("after 3 classes I am tired", null, null)
    }

    // Commitments

    @Test fun shiftsJoinedByAnAmpersandShareTheirLabel() {
        assertBlocks(
            "I work Tuesdays 1-5 & Thursdays 2-6",
            listOf("Work", DaySet.TUESDAY, 13 * 60, 17 * 60),
            listOf("Work", DaySet.THURSDAY, 14 * 60, 18 * 60),
        )
    }

    @Test fun commitmentsShareDaysAndMeridiems() {
        val tuesday = DaySet.TUESDAY
        val both = tuesday.union(DaySet.THURSDAY)
        assertBlocks("work Tuesdays 1\u20135", listOf("Work", tuesday, 13 * 60, 17 * 60))
        assertBlocks("work Tuesdays 1-5 and Thursdays 2-6", listOf("Work", tuesday, 13 * 60, 17 * 60), listOf("Work", DaySet.THURSDAY, 14 * 60, 18 * 60))
        assertBlocks("soccer practice 6-8pm on Tuesdays and Thursdays", listOf("Soccer practice", both, 18 * 60, 20 * 60))
        assertBlocks("On Tuesdays and Thursdays from 6 to 8 I have choir", listOf("Choir", both, 18 * 60, 20 * 60))
        assertBlocks("I work Mondays 9-5", listOf("Work", DaySet.MONDAY, 9 * 60, 17 * 60))
        assertBlocks("shift Saturday 7-3", listOf("Shift", DaySet.SATURDAY, 7 * 60, 15 * 60))
        assertBlocks("work Mon 9:30-12", listOf("Work", DaySet.MONDAY, 9 * 60 + 30, 12 * 60))
        assertBlocks("yoga class Tuesdays 6-7", listOf("Yoga class", tuesday, 18 * 60, 19 * 60))
        assertBlocks("no classes Tuesdays 1-3", listOf("Blocked time", tuesday, 13 * 60, 15 * 60))
        assertBlocks("busy Tuesdays 1-3", listOf("Blocked time", tuesday, 13 * 60, 15 * 60))
        assertUntouched("I want classes Tuesdays 10-2", "available Tuesdays 1-5", "no choir Tuesdays 6-8")
    }

    // Daily limits and credits

    @Test fun longCountListsNeedADailyQualifier() {
        val chain = "3 classes and ".repeat(10_000)
        val unqualified = PreferencesParser.interpret(chain + "2 classes")
        assertNull(unqualified.maxClassesPerDay)
        assertNull(unqualified.maxHoursPerDay)
        val qualified = parse(chain + "2 classes and 5 hours a day")
        assertEquals(3, qualified.maxClassesPerDay)
        assertEquals(5 * 60, qualified.maxMinutesPerDay)
    }

    @Test fun dailyQualifiersOnlyReachConnectedCounts() {
        assertCaps("3 classes and I'd like 2 classes per day", 2, null)
        assertCaps("3 classes and I work 5 hours a day", null, null)
        assertCaps("3 classes, 2 classes and 5 hours a day", 3, 5)
    }

    @Test fun classAndHourLimitsNeedACapAndADay() {
        assertCaps("I don\u2019t want more than three classes a day", 3, null)
        assertCaps("no more than five hours of class each day", null, 5)
        assertCaps("max 3 classes and 5 hours a day", 3, 5)
        assertCaps("no more than 4 classes per day and no more than 6 hours per day", 4, 6)
        assertCaps("six classes per day max", 6, null)
        assertCaps("fewer than 4 classes a day", 3, null)
        assertCaps("a couple classes a day", 2, null)
        assertCaps("3-4 classes a day", 4, null)
        assertCaps("no more than 3 classes a week, 2 classes a day", 2, null)
        assertUntouched(
            "at least 2 classes a day", "don't want 4 classes a day", "I work 5 hours a day", "up to 9 classes a day", "0 classes a day",
            "max 13 hours a day", "at most 4.5 hours a day", "a day off, max 3 classes",
        )
    }

    @Test fun creditsAreNeverClassesOrHours() {
        // The Swift draft has no credit field, so a credit cap leaves the survey's own target alone.
        val base = SchedulePreferences(creditTarget = CreditTarget(12, 16), maxClassesPerDay = 4)
        for (text in listOf("no more than 18 credits", "max 8 credit hours a day", "between 12 and 16 credits", "at most 4 credits per day of class")) {
            assertEquals(text, base, parse(text, base))
        }
        assertCaps("no more than 12 credit hours, 2 classes a day", 2, null)
        assertCaps("at most 16 credits, max 4 classes per day", 4, null)
    }

    // Seats, breaks, lunch and layout

    @Test fun singleChoicesFollowTheirNegation() {
        assertEquals(SeatPolicy.OPEN_ONLY, parse("no waitlists").seats)
        assertEquals(SeatPolicy.OPEN_ONLY, parse("no waitlists or full classes").seats)
        assertEquals(SeatPolicy.WAITLIST_OK, parse("waitlists are fine").seats)
        assertEquals(SeatPolicy.WAITLIST_OK, parse("open seats or waitlist ok").seats)
        assertEquals(BreakPreference.AVOID_BACK_TO_BACK, parse("no back-to-back classes").breaks)
        assertEquals(BreakPreference.AT_LEAST, parse("I need time to walk between buildings").breaks)
        assertEquals(BreakPreference.FINE, parse("no gaps between classes").breaks)
        assertTrue(parse("no classes during lunch").lunch != null)
        assertTrue(parse("I don't want to skip lunch").lunch != null)
        assertEquals(DayLayout.SPREAD_OUT, parse("classes spread evenly").dayLayout)
        assertEquals(DayLayout.NO_PREFERENCE, parse("don't cram my classes").dayLayout)
    }

    // Grounding and safety

    @Test fun softenersMatchTheSwiftList() {
        assertEquals(TimeLimit(600, PreferenceStrength.PREFERRED), parse("nothing before 10 if it's possible").earliestStart)
    }

    @Test fun descriptionsOverTheSwiftLengthLimitAreRefused() {
        val atLimit = "a".repeat(ScheduleAssistant.MAX_DESCRIPTION_LENGTH)
        assertNull(ScheduleAssistant.lengthFailure(atLimit))
        assertEquals(ScheduleAssistant.Failure.DescriptionTooLong, ScheduleAssistant.lengthFailure("${atLimit}a"))
        assertTrue(ScheduleAssistant.Failure.DescriptionTooLong.message.isNotEmpty())
    }

    @Test fun surroundingWhitespaceIsTrimmedTheWaySwiftDoes() {
        for (space in listOf(" ", "\t", "\n", "\u000B", "\u000C", "\r", "\u0085", "\u00A0", "\u1680", "\u2003", "\u200B", "\u2028", "\u2029", "\u202F", "\u205F", "\u3000")) {
            assertEquals("a b", ScheduleAssistant.trimmed("$space${space}a b$space"))
        }
        for (kept in listOf("\u0000", "\u0008", "\u001C", "\u001F", "\u200C", "\uFEFF")) {
            assertEquals("${kept}a$kept", ScheduleAssistant.trimmed(" ${kept}a$kept "))
        }
    }

    @Test fun oneAccentedWordDoesNotTurnOffGrounding() {
        val prefs = parse("I need Fridays off, ideally nothing after 4, caf\u00E9 job Mondays 1-3")
        assertEquals(TimeLimit(16 * 60, PreferenceStrength.PREFERRED), prefs.latestEnd)
        assertEquals(PreferenceStrength.REQUIRED, prefs.daysOffStrength)
        assertEquals("Caf\u00E9 job", prefs.blockedTimes.single().label)
        assertFalse(ScheduleAssistant.isEnglish("Quiero las ma\u00F1anas libres y los viernes sin clase"))
    }

    @Test fun longRepetitiveDescriptionsAreReadWithoutOverflowing() {
        for (seed in listOf("no mornings or ", "monday, ", "10 ", "not ", "work tuesdays 1-5 and ", "3 classes and ", "no classes before 10 or after 4, ", "online or ", "1-", "a", "\n", "on fridays, ", "morning online ",
            "work fridays 1-3, not mondays, ", "i want online courses tuesdays 1-3, ", "morning courses tuesdays 9-11, ")) {
            parse(seed.repeat(6_000 / seed.length))
        }
    }
}
