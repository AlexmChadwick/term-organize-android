// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.FakeBannerClient
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanCourse
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.ui.AppModel
import app.termorganize.ui.Dark
import app.termorganize.ui.DegreeScreen
import app.termorganize.ui.HomeContent
import app.termorganize.ui.Light
import app.termorganize.ui.ScheduleScreen
import app.termorganize.ui.ScheduleUiState
import app.termorganize.ui.TermOrganizeTheme
import app.termorganize.ui.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the production Home, Schedule and Degree screens and measures their real controls. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
                Triple("onBackground/background", scheme.onBackground, scheme.background),
                Triple("inverseOnSurface/inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface),
                Triple("inversePrimary/inverseSurface", scheme.inversePrimary, scheme.inverseSurface),
                Triple("primary/surfaceContainerHigh", scheme.primary, scheme.surfaceContainerHigh),
                Triple("tertiary/surfaceContainerHigh", scheme.tertiary, scheme.surfaceContainerHigh),
                Triple("error/surfaceContainerHigh", scheme.error, scheme.surfaceContainerHigh),
                Triple("onSurfaceVariant/surfaceContainerHighest", scheme.onSurfaceVariant, scheme.surfaceContainerHighest),
                Triple("onSurfaceVariant/surfaceContainerLow", scheme.onSurfaceVariant, scheme.surfaceContainerLow),
                Triple("onSurfaceVariant/secondaryContainer", scheme.onSurfaceVariant, scheme.secondaryContainer),
            )
            for ((label, fg, bg) in pairs) {
                val ratio = contrastRatio(bg, fg)
                assertTrue("$name $label contrast $ratio:1 below 4.5:1", ratio >= 4.5f)
            }
            val outlineRatio = contrastRatio(scheme.surface, scheme.outline)
            assertTrue("$name outline/surface contrast $outlineRatio:1 below 3:1", outlineRatio >= 3f)
        }
    }

    @Test fun scheduleControlsAreAtLeast48dpTall() = checkSchedule(fontScale = 1f)

    @Test fun scheduleControlsAreAtLeast48dpTallAndUnclippedAtDoubleFontScale() = checkSchedule(fontScale = 2f)

    @Test fun degreeControlsAreAtLeast48dpTall() = checkDegree(fontScale = 1f)

    @Test fun degreeControlsAreAtLeast48dpTallAndUnclippedAtDoubleFontScale() = checkDegree(fontScale = 2f)

    @Test fun homeShowsPlansWhileLoadingAndKeepsItsButtonsInPlace() {
        val index = mutableStateOf<CatalogIndex?>(null)
        val user = UserData(plans = List(3) { SchedulePlan(name = "Plan $it", termCode = SPRING) })
        show(fontScale = 1f) {
            val loaded = index.value
            HomeContent(
                index = loaded,
                user = user,
                terms = listOfNotNull(loaded?.term),
                sync = "",
                status = if (loaded == null) "Loading the catalog" else "",
                loading = loaded == null,
                openTerm = {},
                refresh = {},
                open = {},
            )
        }
        val buttons = listOf("Search the catalog", "Open the schedule builder", "Degree plan and audit")
        fun tops() = buttons.map { rule.onNodeWithText(it).getUnclippedBoundsInRoot().top }

        rule.onNodeWithText("Loading the catalog").assertExists()
        rule.onNodeWithText("3").assertExists()
        rule.onNodeWithText("plans").assertExists()
        for (absent in listOf("courses", "sections", "\u2014", "0")) rule.onNodeWithText(absent).assertDoesNotExist()
        val loading = tops()

        index.value = CatalogIndex.build(
            TermCatalog(
                term = Term(SPRING, "Spring 2027 Semester"),
                courses = listOf(Course("CS", "3000", "Algorithms"), Course("MATH", "2331", "Linear Algebra")),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithText("Refresh this term from Banner").assertExists()
        for (shown in listOf("2", "courses", "0", "sections", "3", "plans")) rule.onNodeWithText(shown).assertExists()
        assertEquals(loading, tops())
    }

    /** Shows every Schedule button this audit resized: other terms, notice fix, autofill, moves and exports. */
    private fun checkSchedule(fontScale: Float) {
        val model = loadedModel()
        val offered = model.index.value!!.courses.first { it.key != LISTED && model.sections(it.key).isNotEmpty() }.key
        val degree = degreePlan(LISTED, FALL_ONLY, offered)
        model.update {
            UserData(
                plans = listOf(
                    SchedulePlan(
                        name = "Spring plan",
                        termCode = SPRING,
                        courses = listOf(PlanCourse(LISTED), PlanCourse(FALL_ONLY, colorIndex = 1)),
                        selectedCRNs = listOf(UNLISTED_CRN),
                        isPrimary = true,
                    ),
                    SchedulePlan(name = "Fall plan", termCode = FALL),
                ),
                degreePlans = listOf(degree),
            )
        }
        model.refreshOffering(degree)
        waitFor { model.offering.value.checkedTerms.isNotEmpty() }
        show(fontScale) { ScheduleScreen(model, ScheduleUiState()) {} }
        rule.onNodeWithText("Generate schedules").performScrollTo().performClick()
        assertTargets(
            hasText("\u00B7 1 schedule", substring = true),
            hasContentDescription("Remove CRN $UNLISTED_CRN"),
            hasText("Add these courses"),
            hasText("Move ${FALL_ONLY.description} to Fall 2027"),
            hasText(".ics"),
            hasText("Android Calendar"),
            hasText("Image"),
            hasText("Copy CRNs"),
        )
    }

    /** Shows every Degree button this audit resized: moves, the add form, equivalences, programs and waivers. */
    private fun checkDegree(fontScale: Float) {
        val model = loadedModel()
        model.update { UserData(degreePlans = listOf(degreePlan(LISTED, FALL_ONLY))) }
        model.loadRequirementsHtml("Test program", "test", REQUIREMENTS)
        show(fontScale) { DegreeScreen(model) {} }
        waitFor { model.offering.value.checkedTerms.isNotEmpty() }
        assertTargets(
            hasText("Move ${FALL_ONLY.description} to Fall 2027"),
            hasText("Completed"),
            hasText("Next semester"),
            hasText("Count one course as another"),
            hasText("Suggest equivalences"),
            hasText("Load catalog programs"),
            hasText("Waive", substring = true),
        )
    }

    private fun degreePlan(vararg spring: CourseKey) = DegreePlan(
        name = "Degree",
        isPrimary = true,
        terms = listOf(
            DegreePlanTerm(season = PlanSeason.SPRING, year = 2027, courses = spring.map { DegreePlanCourse.of(it, "", 4.0) }),
            DegreePlanTerm(season = PlanSeason.FALL, year = 2027),
        ),
    )

    /** The real model on the bundled Spring 2027 catalog. Its fake Banner lists [FALL_ONLY] in the fall. */
    private fun loadedModel(): AppModel {
        val banner = BannerProvider {
            object : FakeBannerClient() {
                override suspend fun fetchOfferedCourses(term: String, courses: List<CourseKey>): Set<CourseKey> =
                    if (term == FALL) courses.filter { it == FALL_ONLY }.toSet() else emptySet()
            }
        }
        val factory = viewModelFactory { initializer { AppModel(rule.activity.application, banner) } }
        val model = rule.runOnIdle { ViewModelProvider(rule.activity, factory)[AppModel::class.java] }
        waitFor { model.index.value != null }
        assertEquals(SPRING, model.index.value?.term?.code)
        return model
    }

    private fun waitFor(condition: () -> Boolean) {
        rule.waitUntil(timeoutMillis = 90_000) { rule.runOnIdle(condition) }
        rule.waitForIdle()
    }

    private fun show(fontScale: Float, content: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                TermOrganizeTheme(dynamic = false, dark = false, content = content)
            }
        }
        rule.waitForIdle()
    }

    /**
     * Measures the drawn button, not the touch area that Material3 already extends to 48dp, and reports every
     * control that is too small or cuts off its label.
     */
    private fun assertTargets(vararg controls: SemanticsMatcher) {
        val problems = mutableListOf<String>()
        for (control in controls) {
            val node = rule.onNode(control and hasClickAction())
            val bounds = node.performScrollTo().getUnclippedBoundsInRoot()
            if (bounds.height < 48.dp || bounds.width < 48.dp) {
                problems += "${control.description} is ${bounds.width} by ${bounds.height}"
            }
            val layouts = mutableListOf<TextLayoutResult>()
            node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            if (layouts.isEmpty()) problems += "${control.description} has no text layout"
            // Labels wrap, so only height can cut them off. The reported width is the space offered, not the text's own.
            if (layouts.any { it.didOverflowHeight }) problems += "${control.description} cuts off its label"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private companion object {
        const val FALL = "202710"
        const val SPRING = "202730"
        const val UNLISTED_CRN = "99999"
        val LISTED = CourseKey("CS", "3000")

        /** Not a real course, so no bundled catalog can start listing it. */
        val FALL_ONLY = CourseKey("ZZZZ", "9999")

        val REQUIREMENTS = """
            <div id="programrequirementstextcontainer" class="tab_content">
            <h2>Major Requirements</h2>
            <table class="sc_courselist"><tbody>
            <tr class="even firstrow lastrow"><td class="codecol"><a class="bubblelink code">CS&#160;3000</a></td><td>Algorithms and Data</td><td class="hourscol">4</td></tr>
            </tbody></table>
            </div>
        """.trimIndent()
    }
}
