// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.DaySet
import app.termorganize.core.model.Meeting
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.schedule.ResolvedPlan
import app.termorganize.logic.schedule.BreakPreference
import app.termorganize.logic.schedule.PreferenceStrength
import app.termorganize.logic.schedule.ScheduleCourseInput
import app.termorganize.logic.schedule.ScheduleGenerator
import app.termorganize.logic.schedule.SchedulePreferences
import app.termorganize.logic.schedule.analyzeEmptyResult
import app.termorganize.logic.schedule.inputs
import app.termorganize.ui.ScheduleRemedies
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.ui.Dark
import app.termorganize.ui.Light
import app.termorganize.ui.TermOrganizeTheme
import app.termorganize.ui.UntimedSections
import app.termorganize.ui.WeekCalendar
import app.termorganize.ui.blockBorderColor
import app.termorganize.ui.blockColors
import app.termorganize.ui.conflictMarkerColor
import app.termorganize.ui.contrastRatio
import app.termorganize.logic.professors.CourseColors
import app.termorganize.logic.schedule.CalendarEvent
import app.termorganize.logic.schedule.CalendarLayout
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [33],
    qualifiers = "w320dp-h640dp-mdpi",
    instrumentedPackages = ["androidx.compose.ui.test.android"],
    shadows = [ShadowWindowCapture::class],
)
class ScheduleGridA11yTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun meeting(days: DaySet, start: Int, end: Int) = Meeting(days, start, end, buildingCode = "WVH", building = "West Village H", room = "210")

    private fun section(crn: String, subject: String, number: String, meetings: List<Meeting>) = CourseSection(
        crn, subject, number, title = "$subject $number", sectionNumber = "01", seatCapacity = 40, seatsRemaining = 10,
        enrollment = 30, campus = "Boston", meetings = meetings,
    )

    private fun showRemedies(sections: List<CourseSection>, preferences: SchedulePreferences, changed: (SchedulePlan) -> Unit) {
        val catalog = CatalogIndex.build(TermCatalog(term = Term("202710", "Fall 2026 Semester"), sections = sections))
        val plan = SchedulePlan(
            name = "Plan", termCode = "202710", preferences = preferences,
            courses = sections.map { PlanCourse(it.courseKey) },
        )
        val inputs = ScheduleCourseInput.inputs(plan, catalog)
        val result = ScheduleGenerator.generate(inputs, plan.filters, preferences)
        val analysis = ScheduleGenerator.analyzeEmptyResult(inputs, plan.filters, preferences, result.diagnostics)
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) { ScheduleRemedies(plan, analysis, "Fall", changed) }
            }
        }
    }

    @Test fun dailyLimitAlternativesNameEachCourseAndApplyTheSelectedChange() {
        val monday = DaySet(listOf(1))
        val first = section("A1", "CS", "3000", listOf(meeting(monday, 540, 600)))
        val second = section("B1", "MATH", "2331", listOf(meeting(monday, 660, 720)))
        var changed: SchedulePlan? = null
        showRemedies(listOf(first, second), SchedulePreferences(maxClassesPerDay = 1)) { changed = it }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        for (name in listOf("CS 3000", "MATH 2331")) {
            rule.onNode(heading and hasText("1 schedule without $name")).assertExists()
            rule.onNode(hasText("Make $name optional") and hasClickAction()).assertExists()
        }
        rule.onNodeWithText("Make MATH 2331 optional").performScrollTo().performClick()
        assertEquals(listOf(true, false), changed?.courses?.map { it.isRequired })
        rule.onNodeWithText("Remove the classes-a-day limit · 1 schedule").performScrollTo().performClick()
        assertTrue(changed!!.courses.all { it.isRequired })
        assertNull(changed!!.preferences)
    }

    @Test fun simultaneousOverlapAndWalkingConflictsHaveSeparateAccessibleReasons() {
        val monday = DaySet(listOf(1))
        val tuesday = DaySet(listOf(2))
        val sections = listOf(
            section("A1", "CS", "3000", listOf(meeting(monday, 540, 600))),
            section("B1", "MATH", "2331", listOf(meeting(monday, 570, 630))),
            section("C1", "ENGW", "1111", listOf(meeting(tuesday, 540, 600))),
            section("D1", "PHYS", "1151", listOf(meeting(tuesday, 600, 660).copy(buildingCode = "SL", building = "Snell"))),
        )
        val prefs = SchedulePreferences(
            breaks = BreakPreference.AT_LEAST, minimumBreakMinutes = 15, minimumBreakStrength = PreferenceStrength.REQUIRED,
        )
        showRemedies(sections, prefs) {}
        rule.onNodeWithText("CS 3000 and MATH 2331 always overlap").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Not enough walking time between ENGW 1111 and PHYS 1151").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Make CS 3000 and ENGW 1111 optional").assertExists()
    }

    @Test fun gridAndUntimedListSurviveNarrowWidthAndLargeFont() {
        val a = section("A1", "CS", "3000", listOf(meeting(DaySet(listOf(1)), 600, 660)))
        val b = section("B1", "MATH", "2331", listOf(meeting(DaySet(listOf(1)), 630, 690)))
        val online = section("C1", "ENGW", "1111", emptyList())
        val courses = listOf("CS 3000", "MATH 2331", "ENGW 1111").map { Course(it.substringBefore(' '), it.substringAfter(' '), it, minCredits = 4.0, maxCredits = 4.0, detailsLoaded = true) }
        val index = CatalogIndex.build(TermCatalog(term = Term("202710", "Fall 2026 Semester"), courses = courses, sections = listOf(a, b, online)))
        val plan = SchedulePlan(
            name = "Plan A", termCode = "202710",
            courses = listOf("CS 3000", "MATH 2331", "ENGW 1111").mapIndexedNotNull { i, code -> CourseKey.parse(code)?.let { PlanCourse(it, colorIndex = i) } },
            selectedCRNs = listOf("A1", "B1", "C1"),
        )
        val resolved = ResolvedPlan(plan, index)
        val opened = ArrayList<String>()
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                TermOrganizeTheme(dynamic = false, dark = false) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        WeekCalendar(resolved.events, false, 8, 21)
                        UntimedSections(resolved.untimed) { opened += it }
                    }
                }
            }
        }
        rule.onNodeWithText("Online / TBA").assertIsDisplayed()
        val heading = SemanticsMatcher.expectValue(SemanticsProperties.Heading, Unit)
        rule.onNode(heading and hasText("Online / TBA")).assertIsDisplayed()
        rule.onNode(heading and hasContentDescription("Monday")).assertIsDisplayed()
        rule.onNode(hasContentDescription("8:00 AM")).assertIsDisplayed()
        rule.onNode(hasContentDescription("12:00 PM")).assertIsDisplayed()
        rule.onNode(hasContentDescription("CS 3000", substring = true) and hasContentDescription("conflicts with another class", substring = true)).assertExists()
        rule.onNode(hasContentDescription("MATH 2331", substring = true) and hasContentDescription("conflicts with another class", substring = true)).assertExists()
        assertEquals(2, rule.onAllNodesWithTag("conflict-marker", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithTag("untimed-row").performClick()
        assertEquals(listOf("course/ENGW/1111"), opened)
    }

    @Test fun blockTextEdgesAndConflictIndicatorsClearContrastOnEveryFill() {
        CourseColors.palette.forEach { argb ->
            val (fill, label) = blockColors(argb)
            val message = "color=${Integer.toHexString(argb)}"
            assertTrue(message, contrastRatio(fill, label) >= 4.5f)
            assertTrue(message, contrastRatio(fill, conflictMarkerColor(argb)) >= 3f)
            for (scheme in listOf(Light, Dark)) {
                val grid = scheme.surfaceContainerHigh
                val edge = blockBorderColor(fill, label, false, scheme)
                assertTrue(message, contrastRatio(grid, edge ?: fill) >= 3f)
                if (contrastRatio(grid, fill) >= 3f) assertNull(edge)
                val border = requireNotNull(blockBorderColor(fill, label, true, scheme))
                assertTrue(message, contrastRatio(fill, border) >= 3f)
                assertTrue(message, maxOf(contrastRatio(grid, fill), contrastRatio(grid, border)) >= 3f)
                if (contrastRatio(fill, scheme.error) >= 3f) assertEquals(scheme.error, border)
            }
        }
    }

    @Test fun faintThemeOutlineFallsBackToSurfaceTextForLowContrastBlocks() {
        val grid = Dark.surfaceContainerHigh
        val scheme = Dark.copy(outline = grid)
        assertEquals(scheme.onSurface, blockBorderColor(grid, scheme.onSurface, false, scheme))
    }

    @Test fun loneAfternoonBlockKeepsFullWidthAndMarkersStayVisibleBesideCrowdedMorning() {
        val morning = (0 until 4).map { section("M$it", "CS", "${3000 + it}", listOf(meeting(DaySet(listOf(1)), 540 + it * 5, 600))) }
        val afternoon = section("P1", "PHYS", "1151", listOf(meeting(DaySet(listOf(1)), 840, 900)))
        val all = morning + afternoon
        val courses = all.map { Course(it.courseKey.subject, it.courseKey.number, it.courseKey.description, minCredits = 4.0, maxCredits = 4.0, detailsLoaded = true) }
        val index = CatalogIndex.build(TermCatalog(term = Term("202710", "Fall 2026 Semester"), courses = courses, sections = all))
        val plan = SchedulePlan(
            name = "Plan A", termCode = "202710",
            courses = courses.mapIndexedNotNull { i, c -> CourseKey.parse(c.code)?.let { PlanCourse(it, colorIndex = i) } },
            selectedCRNs = all.map { it.crn },
        )
        val events = ResolvedPlan(plan, index).events
        assertEquals(4, events.count { it.isConflict })
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                TermOrganizeTheme(dynamic = false, dark = true) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { WeekCalendar(events, false, 8, 21) }
                }
            }
        }
        val markers = rule.onAllNodesWithTag("conflict-marker", useUnmergedTree = true)
        assertEquals(4, markers.fetchSemanticsNodes().size)
        for (i in 0 until 4) {
            val bounds = markers[i].getUnclippedBoundsInRoot()
            assertTrue("marker $i width ${bounds.width}", bounds.width >= 7.5.dp)
            assertTrue("marker $i height ${bounds.height}", bounds.height >= 7.5.dp)
            markers[i].assertIsDisplayed()
        }
        events.forEach { event ->
            rule.onNodeWithTag("block-${event.id}")
                .assertContentDescriptionEquals(CalendarLayout.accessibilityLabel(event))
        }
        rule.onAllNodes(hasContentDescription("conflicts with another class", substring = true))
            .assertCountEquals(4)
        val lone = events.first { it.id.startsWith("P1") }
        val loneBounds = rule.onNodeWithTag("block-${lone.id}").getUnclippedBoundsInRoot()
        val laneBounds = rule.onNodeWithTag("block-${events.first { it.id.startsWith("M0") }.id}").getUnclippedBoundsInRoot()
        // Day column is 72dp wide with 4dp end padding at 320dp; the lone block spans all of it, not a morning lane.
        assertEquals(68f, loneBounds.width.value, 0.5f)
        assertTrue("morning lane ${laneBounds.width}", laneBounds.width <= 20.dp)
        rule.onNodeWithTag("block-${lone.id}").assertIsDisplayed()
    }

    @Config(sdk = [33], qualifiers = "w840dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun conflictDotOnAWideLaneMatchesMarkerColor() {
        assertConflictDotPixels(overlappingMonday("wide", 2), markerAtEnd = true)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun conflictDotOnANarrowLaneMatchesMarkerColor() {
        assertConflictDotPixels(overlappingMonday("narrow", 6), markerAtEnd = false)
    }

    private fun overlappingMonday(prefix: String, count: Int): List<CalendarEvent> {
        val sections = (0 until count).map { index ->
            section("$prefix$index", "CS", "${3000 + index}", listOf(meeting(DaySet(listOf(1)), 600, 660)))
        }
        val courses = sections.map { Course(it.subject, it.number, it.courseKey.description, minCredits = 4.0, maxCredits = 4.0, detailsLoaded = true) }
        val index = CatalogIndex.build(TermCatalog(term = Term("202710", "Fall 2026 Semester"), courses = courses, sections = sections))
        val plan = SchedulePlan(
            name = "Plan A",
            termCode = "202710",
            courses = courses.mapIndexedNotNull { i, course -> CourseKey.parse(course.code)?.let { PlanCourse(it, colorIndex = i) } },
            selectedCRNs = sections.map { it.crn },
        )
        return ResolvedPlan(plan, index).events
    }

    private fun assertConflictDotPixels(events: List<CalendarEvent>, markerAtEnd: Boolean) {
        val conflicts = events.filter { it.isConflict }
        assertEquals(events.size, conflicts.size)
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                WeekCalendar(events, false, 8, 21)
            }
        }
        val markers = rule.onAllNodesWithTag("conflict-marker", useUnmergedTree = true)
        assertEquals(conflicts.size, markers.fetchSemanticsNodes().size)
        for (event in conflicts) {
            val block = rule.onNodeWithTag("block-${event.id}").getUnclippedBoundsInRoot()
            var matched = false
            for (i in conflicts.indices) {
                val bounds = markers[i].getUnclippedBoundsInRoot()
                val centerX = (bounds.left + bounds.right) / 2
                val centerY = (bounds.top + bounds.bottom) / 2
                val inside = centerX in block.left..block.right && centerY in block.top..block.bottom
                if (!inside) continue
                val closerToEnd = block.right - centerX < centerX - block.left
                assertEquals("marker edge for ${event.id}", markerAtEnd, closerToEnd)
                val image = markers[i].captureToImage()
                val pixel = image.toPixelMap()[image.width / 2, image.height / 2]
                assertEquals(
                    "color=${Integer.toHexString(event.color)} pixel=${Integer.toHexString(pixel.toArgb())}",
                    conflictMarkerColor(event.color).toArgb(),
                    pixel.toArgb(),
                )
                matched = true
                break
            }
            assertTrue("marker for ${event.id}", matched)
        }
    }
}
