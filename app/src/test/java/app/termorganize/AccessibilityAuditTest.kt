// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.DaySet
import app.termorganize.core.model.Meeting
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.schedule.ResolvedPlan
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.SearchFilters
import app.termorganize.ui.CreditStepper
import app.termorganize.ui.Dark
import app.termorganize.ui.DegreeCourseRow
import app.termorganize.ui.FilterSheet
import app.termorganize.ui.Light
import app.termorganize.ui.SettingSwitch
import app.termorganize.ui.TermOrganizeTheme
import app.termorganize.ui.UntimedSections
import app.termorganize.ui.WeekCalendar
import app.termorganize.ui.contrastRatio
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w320dp-h640dp-mdpi")
class AccessibilityAuditTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun allThemeTextPairsMeetWcagAA() {
        for ((name, scheme) in listOf("light" to Light, "dark" to Dark)) {
            val pairs = listOf(
                Triple("onSurface/surface", scheme.onSurface, scheme.surface),
                Triple("onSurface/background", scheme.onSurface, scheme.background),
                Triple("onSurfaceVariant/surface", scheme.onSurfaceVariant, scheme.surface),
                Triple("onSurfaceVariant/background", scheme.onSurfaceVariant, scheme.background),
                Triple("onSurfaceVariant/surfaceVariant", scheme.onSurfaceVariant, scheme.surfaceVariant),
                Triple("onPrimary/primary", scheme.onPrimary, scheme.primary),
                Triple("onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer),
                Triple("onSecondary/secondary", scheme.onSecondary, scheme.secondary),
                Triple("onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer),
                Triple("onTertiary/tertiary", scheme.onTertiary, scheme.tertiary),
                Triple("onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer),
                Triple("onError/error", scheme.onError, scheme.error),
                Triple("onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer),
                Triple("primary/surface", scheme.primary, scheme.surface),
                Triple("tertiary/surface", scheme.tertiary, scheme.surface),
                Triple("error/surface", scheme.error, scheme.surface),
                Triple("onSurface/surfaceContainerHigh", scheme.onSurface, scheme.surfaceContainerHigh),
                Triple("onSurfaceVariant/surfaceContainerHigh", scheme.onSurfaceVariant, scheme.surfaceContainerHigh),
            )
            for ((label, fg, bg) in pairs) {
                val ratio = contrastRatio(bg, fg)
                assertTrue("$name $label contrast $ratio:1 below 4.5:1", ratio >= 4.5f)
            }
            val outlineRatio = contrastRatio(scheme.surface, scheme.outline)
            assertTrue("$name outline/surface contrast $outlineRatio:1 below 3:1", outlineRatio >= 3f)
        }
    }

    @Test fun buttonsEnforceMinTouchTargetAtDefaultFont() {
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Button(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Filled button") }
                    OutlinedButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Outlined button") }
                    TextButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Text button") }
                    SettingSwitch("A setting", true) {}
                }
            }
        }
        for (label in listOf("Filled button", "Outlined button", "Text button")) {
            rule.onNodeWithText(label)
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        }
        rule.onNodeWithText("A setting").assertHeightIsAtLeast(48.dp)
    }

    @Test fun buttonsEnforceMinTouchTargetAtLargeFont() {
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                TermOrganizeTheme(dynamic = false, dark = false) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Button(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Filled button") }
                        OutlinedButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Outlined button") }
                        TextButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Text button") }
                        SettingSwitch("A setting", true) {}
                    }
                }
            }
        }
        for (label in listOf("Filled button", "Outlined button", "Text button")) {
            rule.onNodeWithText(label)
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        }
        rule.onNodeWithText("A setting").assertHeightIsAtLeast(48.dp)
    }

    @Test fun creditStepperButtonsKeep48dpTargetsAtLargeFont() {
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                TermOrganizeTheme(dynamic = false, dark = false) {
                    Column {
                        CreditStepper("CS 8982", 4.0, 1.0, 8.0) {}
                    }
                }
            }
        }
        for (label in listOf("Fewer credits for CS 8982", "More credits for CS 8982")) {
            rule.onNodeWithContentDescription(label)
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        }
    }

    @Test fun degreeRowRemoveButtonHasLabelAndMinTarget() {
        val course = DegreePlanCourse.of(CourseKey("CS", "4973"), "Seminar", 4.0)
        val plan = mutableStateOf(DegreePlan(name = "Plan", completed = listOf(course)))
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                DegreeCourseRow(plan = plan.value, course = course, onRemove = {})
            }
        }
        rule.onNodeWithContentDescription("Remove CS 4973")
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Remove CS 4973")
    }

    @Test fun filterSheetSubjectChipsExpandAbbreviations() {
        val index = CatalogIndex.build(
            TermCatalog(
                term = Term("202710", "Fall 2026 Semester"),
                courses = listOf(Course("CS", "3000", "Algorithms")),
                subjects = listOf(Subject("CS", "Computer Science")),
            ),
        )
        val filters = mutableStateOf(SearchFilters())
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                FilterSheet(index, filters.value, { filters.value = it }, {})
            }
        }
        rule.onNodeWithText("CS").assertContentDescriptionEquals("CS, Computer Science")
    }

    @Test fun weekCalendarBlocksHaveContentDescriptionsAtLargeFont() {
        val meeting = Meeting(DaySet(listOf(1)), 600, 660, buildingCode = "WVH", building = "West Village H", room = "210")
        val section = CourseSection(
            "12345", "CS", "3000", title = "Algorithms", sectionNumber = "01",
            seatCapacity = 40, seatsRemaining = 10, enrollment = 30,
            campus = "Boston", meetings = listOf(meeting),
        )
        val course = Course("CS", "3000", "Algorithms", minCredits = 4.0, maxCredits = 4.0, detailsLoaded = true)
        val index = CatalogIndex.build(TermCatalog(term = Term("202710", "Fall 2026 Semester"), courses = listOf(course), sections = listOf(section)))
        val plan = SchedulePlan(
            name = "Plan A", termCode = "202710",
            courses = listOf(PlanCourse(CourseKey("CS", "3000"), colorIndex = 0)),
            selectedCRNs = listOf("12345"),
        )
        val resolved = ResolvedPlan(plan, index)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                TermOrganizeTheme(dynamic = false, dark = false) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        WeekCalendar(resolved.events, false, 8, 21)
                        UntimedSections(resolved.untimed) {}
                    }
                }
            }
        }
        val heading = SemanticsMatcher.expectValue(SemanticsProperties.Heading, Unit)
        rule.onNode(heading and hasContentDescription("Monday")).assertIsDisplayed()
        rule.onNode(hasContentDescription("8:00 AM")).assertIsDisplayed()
        val blocks = rule.onAllNodes(hasContentDescription("CS 3000", substring = true)).fetchSemanticsNodes()
        assertTrue("expected at least one calendar block description", blocks.isNotEmpty())
    }

    @Test fun interactiveNodesHaveNonBlankLabels() {
        val index = CatalogIndex.build(
            TermCatalog(
                term = Term("202710", "Fall 2026 Semester"),
                courses = listOf(Course("CS", "3000", "Algorithms")),
                subjects = listOf(Subject("CS", "Computer Science")),
            ),
        )
        val filters = mutableStateOf(SearchFilters())
        rule.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    FilterSheet(index, filters.value, { filters.value = it }, {})
                    SettingSwitch("Dynamic color", false) {}
                    CreditStepper("CS 3000", 4.0, 1.0, 8.0) {}
                }
            }
        }
        val clickable = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue("expected clickable nodes", clickable.isNotEmpty())
        for (node in clickable) {
            val text = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString()
            val desc = node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString()
            assertTrue(
                "clickable node missing label: text='$text' desc='$desc'",
                text.isNotBlank() || desc.isNotBlank(),
            )
        }
    }
}
