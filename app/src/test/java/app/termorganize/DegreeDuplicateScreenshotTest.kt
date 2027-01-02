// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import app.termorganize.core.model.CourseKey
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.ui.DegreeCourseRow
import app.termorganize.ui.DegreeDuplicateRows
import app.termorganize.ui.TermOrganizeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h840dp-mdpi")
class DegreeDuplicateScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lightAndDarkShowTheDuplicateHeaderAndAddNote() {
        val key = CourseKey("CS", "4973")
        val header = "1 course appears more than once in this plan. Each copy still counts."
        val adding = "Already in Fall 2026. Adding it again keeps both copies."
        val rowNote = "Listed more than once in Fall 2026. Each copy still counts."
        val plan = DegreePlan(
            name = "Seminars",
            terms = listOf(
                DegreePlanTerm(
                    season = PlanSeason.FALL,
                    year = 2026,
                    courses = listOf(
                        DegreePlanCourse.of(key, "Seminar", 4.0, id = "row-a"),
                        DegreePlanCourse.of(key, "Seminar", 4.0, id = "row-b"),
                    ),
                ),
            ),
        )
        var dark by mutableStateOf(false)
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = dark) {
                Surface(Modifier.fillMaxSize()) {
                    DegreeDuplicateRows(plan)
                }
            }
        }
        compose.onAllNodesWithText(header, substring = false).assertCountEquals(1)
        compose.onAllNodesWithText(adding, substring = false).assertCountEquals(1)
        compose.onAllNodesWithText(rowNote, substring = false).assertCountEquals(2)
        compose.onAllNodesWithText("CS 4973", substring = false).assertCountEquals(1)
        compose.onAllNodesWithText("CS 4973 (2)", substring = false).assertCountEquals(1)
        compose.onAllNodesWithText("Seminar", substring = false).assertCountEquals(2)
        compose.waitForIdle()
        save(draw(), "degree-duplicates-light.png")
        dark = true
        compose.waitForIdle()
        compose.onAllNodesWithText(header, substring = false).assertCountEquals(1)
        compose.onAllNodesWithText(adding, substring = false).assertCountEquals(1)
        compose.onAllNodesWithText(rowNote, substring = false).assertCountEquals(2)
        compose.onAllNodesWithText("CS 4973", substring = false).assertCountEquals(1)
        compose.onAllNodesWithText("CS 4973 (2)", substring = false).assertCountEquals(1)
        save(draw(), "degree-duplicates-dark.png")
    }

    @Test fun degreeCourseRowWarnsEachCopyAndRemovesOnlyChosenRow() {
        val key = CourseKey("CS", "4973")
        val rowNote = "Listed more than once in Fall 2026. Each copy still counts."
        var plan by mutableStateOf(
            DegreePlan(
                name = "Seminars",
                terms = listOf(
                    DegreePlanTerm(
                        id = "fall",
                        season = PlanSeason.FALL,
                        year = 2026,
                        courses = listOf(
                            DegreePlanCourse.of(key, "Seminar", 4.0, id = "row-a"),
                            DegreePlanCourse.of(key, "Seminar", 4.0, id = "row-b"),
                        ),
                    ),
                ),
            ),
        )
        compose.setContent {
            TermOrganizeTheme(dynamic = false, dark = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        val term = plan.terms.single()
                        term.courses.forEach { course ->
                            DegreeCourseRow(
                                plan = plan,
                                course = course,
                                termName = term.shortName,
                                schedules = emptyList(),
                                onRemove = {
                                    plan = plan.copy(
                                        terms = plan.terms.map { t ->
                                            t.copy(courses = t.courses.filter { it.id != course.id })
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
        compose.onAllNodesWithText("CS 4973", substring = false).assertCountEquals(1)
        compose.onAllNodesWithText("CS 4973 (2)", substring = false).assertCountEquals(1)
        compose.onAllNodesWithText(rowNote, substring = false).assertCountEquals(2)

        compose.onAllNodesWithText("Remove")[0].performClick()
        compose.waitForIdle()

        assertEquals(listOf("row-b"), plan.terms.single().courses.map { it.id })
        compose.onAllNodesWithText("CS 4973", substring = false).assertCountEquals(1)
        compose.onAllNodesWithText("CS 4973 (2)", substring = false).assertCountEquals(0)
        compose.onAllNodesWithText(rowNote, substring = false).assertCountEquals(0)
    }

    private fun draw(): Bitmap {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    private fun save(bitmap: Bitmap, name: String) {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val first = pixels.first()
        var different = 0
        for (pixel in pixels) {
            if (pixel != first) {
                different++
                if (different > 40) break
            }
        }
        check(different > 40) { "$name is blank" }
        val baseDir = File(System.getProperty("termorganize.screenshot.dir") ?: "${System.getProperty("java.io.tmpdir", "/tmp")}/degree-duplicates")
        runCatching {
            if (baseDir.mkdirs() || baseDir.isDirectory) {
                File(baseDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
