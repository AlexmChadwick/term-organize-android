// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanFormat
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import app.termorganize.ui.AppModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class, qualifiers = "w411dp-h840dp-mdpi")
class DegreePlanPdfShareTest {
    @get:Rule(order = 0) val fakeBanner = FakeBannerRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    /** FileProvider keeps the first test's cache folder in a static map. Each test has its own folder. */
    @Before fun forgetEarlierCacheFolder() {
        ReflectionHelpers.getStaticField<MutableMap<*, *>>(FileProvider::class.java, "sCache").clear()
    }

    private fun loadedModel(): AppModel {
        val model = rule.runOnIdle { ViewModelProvider(rule.activity)[AppModel::class.java] }
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.runOnIdle { model.index.value != null || model.error.value != null }
        }
        rule.runOnIdle { assertNull(model.error.value) }
        return model
    }

    private fun sharedUri(type: String): Uri {
        val chooser = requireNotNull(rule.runOnIdle { shadowOf(rule.activity).nextStartedActivity })
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals(type, send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        return requireNotNull(send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
    }

    /** Back closes a dialog through its onDismissRequest. */
    @Suppress("DEPRECATION")
    private fun dismissDialog() = rule.runOnIdle { ShadowDialog.getLatestDialog().onBackPressed() }

    private fun forgetStartedActivities() = rule.runOnIdle {
        while (shadowOf(rule.activity).nextStartedActivity != null) Unit
    }

    private fun assertNothingShared() = rule.runOnIdle { assertNull(shadowOf(rule.activity).nextStartedActivity) }

    @Test fun importSavesStudentDetailsOnlyWhenChosen() {
        val model = loadedModel()
        fun open() = rule.runOnIdle {
            model.importText("SOURCE_TOKEN.pdf", "Student: NAME_TOKEN\nStudentID: ID_TOKEN\nPlan Name: Draft\nProgram: Computing")
        }
        open()
        rule.onNodeWithText("Keep student name and ID").assertIsOff()
        rule.runOnIdle { assertTrue(model.user.value.degreePlans.isEmpty()) }
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Save plan").assertDoesNotExist()
        rule.runOnIdle { assertTrue(model.user.value.degreePlans.isEmpty()) }

        open()
        rule.onNodeWithText("Save plan").performClick()
        rule.runOnIdle {
            val plan = model.user.value.degreePlans.single()
            assertEquals("Computing", plan.program)
            assertTrue(plan.isPrimary)
            assertFalse(plan.hasPersonalDetails)
        }

        open()
        rule.onNodeWithText("Keep student name and ID").assertIsOff().performClick().assertIsOn()
        rule.onNodeWithText("Save plan").performClick()
        rule.runOnIdle {
            val plan = model.user.value.degreePlans.last()
            assertEquals("NAME_TOKEN" to "ID_TOKEN", plan.studentName to plan.studentID)
            assertEquals("SOURCE_TOKEN.pdf", plan.importedFrom)
            assertFalse(plan.isPrimary)
        }

        rule.runOnIdle { model.importText("plan.pdf", "Plan Name: No details\nProgram: Computing") }
        rule.onNodeWithText("Save plan").assertDoesNotExist()
        for (field in listOf("Student: NAME_TOKEN", "StudentID: ID_TOKEN")) {
            val count = rule.runOnIdle {
                model.importText("SOURCE_TOKEN.pdf", "$field\nPlan Name: One field")
                model.user.value.degreePlans.size
            }
            rule.onNodeWithText("Keep student name and ID").assertIsOff()
            dismissDialog()
            rule.onNodeWithText("Save plan").assertDoesNotExist()
            rule.runOnIdle {
                assertNull(model.pendingImport.value)
                assertEquals(count, model.user.value.degreePlans.size)
            }
        }
        rule.runOnIdle { assertEquals("No details", model.user.value.degreePlans.last().name) }
    }

    @Test fun backupLeavesOutDetailsUnlessAFullBackupIsChosen() {
        val model = loadedModel()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Settings and legal").performClick()
        fun export() = rule.onNodeWithText("Export data").performScrollTo().performClick()
        fun read(uri: Uri) = requireNotNull(rule.activity.contentResolver.openInputStream(uri)).use { it.readBytes() }.decodeToString()

        forgetStartedActivities()
        export()
        val first = sharedUri("application/json")

        rule.runOnIdle {
            model.addDegreePlan()
            model.updateDegree(model.user.value.degreePlans.single().id) { it.copy(studentID = "ID_TOKEN") }
        }
        export()
        val full = "Full backup with student details and file names"
        rule.onNodeWithText(full).assertIsOff()
        assertNothingShared()
        rule.onNodeWithText("Share backup").performClick()
        val redacted = sharedUri("application/json")

        export()
        rule.onNodeWithText(full).assertIsOff().performClick().assertIsOn()
        rule.onNodeWithText("Share backup").performClick()
        val second = sharedUri("application/json")

        assertEquals(3, setOf(first, redacted, second).size)
        assertFalse(read(first).contains("ID_TOKEN"))
        assertFalse(read(redacted).contains("ID_TOKEN"))
        assertTrue(read(redacted).contains("Degree Plan"))
        assertTrue(read(second).contains("ID_TOKEN"))

        // A file name alone can identify the student.
        rule.runOnIdle {
            model.updateDegree(model.user.value.degreePlans.single().id) { it.copy(studentID = null, importedFrom = "SOURCE_TOKEN.pdf") }
        }
        export()
        rule.onNodeWithText(full).assertIsOff()
        dismissDialog()
        rule.onNodeWithText("Share backup").assertDoesNotExist()
        assertNothingShared()
        export()
        rule.onNodeWithText("Share backup").performClick()
        assertFalse(read(sharedUri("application/json")).contains("SOURCE_TOKEN"))
    }

    @Test fun restoreShowsWhatABackupHoldsBeforeReplacingData() {
        val model = loadedModel()
        rule.runOnIdle { model.addDegreePlan() }
        val before = rule.runOnIdle { model.user.value }
        val backup = UserData(degreePlans = listOf(
            DegreePlan(name = "Restored", studentName = "NAME_TOKEN", importedFrom = "SOURCE_TOKEN.pdf"),
        ))
        val uri = Uri.parse("content://app.termorganize.test/backup.json")
        fun open(text: String) = rule.runOnIdle {
            shadowOf(rule.activity.contentResolver).registerInputStream(uri, text.byteInputStream())
            model.importUser(uri)
        }
        fun openBackup(data: UserData) {
            open(UserJson.encode(data))
            rule.waitUntil(timeoutMillis = 30_000) { rule.runOnIdle { model.pendingRestore.value != null } }
        }

        openBackup(backup)
        rule.onNodeWithText("This backup has 1 degree plan, 0 schedules and 0 seat alerts.", substring = true).assertExists()
        rule.onNodeWithText("It will restore a student name or ID.").assertExists()
        rule.onNodeWithText("It will restore the names of imported files.").assertExists()
        rule.onNodeWithText("_TOKEN", substring = true).assertDoesNotExist()
        dismissDialog()
        rule.onNodeWithText("Replace data").assertDoesNotExist()
        rule.runOnIdle { assertEquals(before, model.user.value) }

        openBackup(UserData())
        rule.onNodeWithText("Its degree plans have no saved student name", substring = true).assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertEquals(before, model.user.value) }

        openBackup(backup)
        rule.onNodeWithText("Replace data").performClick()
        rule.runOnIdle { assertEquals(backup.degreePlans, model.user.value.degreePlans) }

        open("not a backup")
        rule.waitUntil(timeoutMillis = 30_000) { rule.runOnIdle { model.error.value != null } }
        rule.runOnIdle {
            assertNull(model.pendingRestore.value)
            assertEquals(backup.degreePlans, model.user.value.degreePlans)
        }
    }

    @Test fun anImportedFileNameCanBeRemovedEvenWithoutStudentFields() {
        val model = loadedModel()
        rule.runOnIdle { model.importText("SOURCE_TOKEN.pdf", "Plan Name: Draft\nProgram: Computing") }
        fun plan() = rule.runOnIdle { model.user.value.degreePlans.single() }
        assertFalse(plan().hasStudentInfo)
        assertEquals("SOURCE_TOKEN.pdf", plan().importedFrom)
        rule.onNodeWithText("Degree").performClick()
        rule.onNodeWithText("Remove student info").performScrollTo().performClick()
        rule.onNodeWithText("Remove").performClick()
        assertNull(plan().importedFrom)
        assertEquals("Draft", plan().name)
        rule.onNodeWithText("Remove student info").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w900dp-h480dp-land-mdpi", fontScale = 2f)
    fun consentChoicesAndRestoreDetailsScrollIntoViewAtLargeFontInLandscape() {
        val model = loadedModel()
        fun checkChoice(label: String) {
            rule.onNodeWithText(label).performScrollTo().assertIsDisplayed().assertIsOff().performClick().assertIsOn()
        }
        rule.runOnIdle { model.importText("SOURCE_TOKEN.pdf", "StudentID: ID_TOKEN\nPlan Name: Draft") }
        checkChoice("Keep student name and ID")
        rule.onNodeWithText("Save plan").performClick()

        rule.onNodeWithText("Degree").performClick()
        rule.onNodeWithText("Export PDF").performScrollTo().performClick()
        checkChoice("Include student name and ID")
        dismissDialog()

        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Settings and legal").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("Export data").performScrollTo().performClick()
        checkChoice("Full backup with student details and file names")
        dismissDialog()

        val uri = Uri.parse("content://app.termorganize.test/backup.json")
        rule.runOnIdle {
            val backup = UserJson.encode(model.user.value)
            shadowOf(rule.activity.contentResolver).registerInputStream(uri, backup.byteInputStream())
            model.importUser(uri)
        }
        rule.waitUntil(timeoutMillis = 30_000) { rule.runOnIdle { model.pendingRestore.value != null } }
        rule.onNodeWithText("It will restore the names of imported files.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
    }

    @Test fun removingStudentInfoClearsItAndSkipsTheExportDialog() {
        val model = loadedModel()
        rule.runOnIdle {
            model.importText("SOURCE_TOKEN.pdf", "Student: NAME_TOKEN\nStudentID: ID_TOKEN\nPlan Name: Draft")
            model.confirmImport(keepStudent = true)
        }
        rule.onNodeWithText("Degree").performClick()
        forgetStartedActivities()
        fun plan() = rule.runOnIdle { model.user.value.degreePlans.single() }

        rule.onNodeWithText("Remove student info").performScrollTo().performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(plan().hasStudentInfo)

        rule.onNodeWithText("Remove student info").performScrollTo().performClick()
        rule.onNodeWithText("Remove").performClick()
        assertEquals(listOf(null, null, null), plan().let { listOf(it.studentName, it.studentID, it.importedFrom) })
        rule.onNodeWithText("Remove student info").assertDoesNotExist()

        rule.onNodeWithText("Export PDF").performScrollTo().performClick()
        rule.onNodeWithText("Share PDF").assertDoesNotExist()
        sharedUri("application/pdf")
    }

    @Test fun switchingPlansClosesTheExportDialogAndBlankFieldsSkipIt() {
        val model = loadedModel()
        rule.runOnIdle {
            model.update {
                it.copy(degreePlans = listOf(
                    DegreePlan(name = "First", studentName = "NAME_TOKEN"),
                    DegreePlan(name = "Second", studentID = "ID_TOKEN"),
                    DegreePlan(name = "Blank", studentName = "", studentID = " "),
                ))
            }
        }
        rule.onNodeWithText("Degree").performClick()
        forgetStartedActivities()
        fun select(name: String) = rule.onNodeWithText(name).performScrollTo().performClick()
        fun export() = rule.onNodeWithText("Export PDF").performScrollTo().performClick()

        select("First")
        export()
        rule.onNodeWithText("Include student name and ID").performClick().assertIsOn()
        rule.onNodeWithText("Second").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("Share PDF").assertDoesNotExist()
        export()
        rule.onNodeWithText("Include student name and ID").assertIsOff()
        dismissDialog()
        rule.onNodeWithText("Share PDF").assertDoesNotExist()
        assertNothingShared()

        select("Blank")
        export()
        rule.onNodeWithText("Share PDF").assertDoesNotExist()
        sharedUri("application/pdf")
    }

    @Test fun idOnlyPlanRequiresFreshConsentAndCannotChangeAnEarlierSharedPdf() {
        val model = loadedModel()
        rule.runOnIdle {
            model.importText("SOURCE_TOKEN.pdf", "StudentID: ID_TOKEN\nPlan Name: Draft\nProgram: Computing")
            model.confirmImport(keepStudent = true)
        }
        rule.onNodeWithText("Degree").performClick()

        fun openDialog() {
            rule.onNodeWithText("Export PDF").performScrollTo().performClick()
            rule.onNodeWithText("Include student name and ID").assertIsOff()
        }
        fun sharePdf(): Uri {
            rule.onNodeWithText("Share PDF").performClick()
            return sharedUri("application/pdf")
        }
        fun readPdf(uri: Uri): String {
            val bytes = requireNotNull(rule.activity.contentResolver.openInputStream(uri)).use { it.readBytes() }
            return requireNotNull(DegreePlanPdf.textFrom(bytes))
        }

        forgetStartedActivities()
        openDialog()
        rule.onNodeWithText("Include student name and ID").performClick().assertIsOn()
        rule.onNodeWithText("Cancel").performClick()
        assertNothingShared()

        openDialog()
        assertFalse(readPdf(sharePdf()).contains("ID_TOKEN"))
        openDialog()
        rule.onNodeWithText("Include student name and ID").performClick()
        // The audit layout keeps both header labels even when one value is blank.
        val idOnly = DegreePlanFormat.parse(readPdf(sharePdf())).plan
        assertEquals("ID_TOKEN", idOnly.studentID)
        assertNull(idOnly.studentName)

        openDialog()
        rule.onNodeWithText("Include student name and ID").performClick()
        rule.runOnIdle {
            model.updateDegree(model.user.value.degreePlans.single().id) { it.copy(studentName = "NAME_TOKEN") }
        }
        rule.onNodeWithText("Share PDF").assertDoesNotExist()

        openDialog()
        val first = sharePdf()
        openDialog()
        rule.onNodeWithText("Include student name and ID").performClick()
        val optedIn = sharePdf()
        assertNotEquals(first, optedIn)
        val shared = readPdf(optedIn)
        assertTrue(shared.contains("ID_TOKEN"))
        assertTrue(shared.contains("NAME_TOKEN"))
        val original = readPdf(first)
        assertTrue(original.contains("Draft"))
        assertTrue(original.contains("Computing"))
        assertFalse(original.contains("ID_TOKEN"))
        assertFalse(original.contains("NAME_TOKEN"))
        assertFalse(first.toString().contains("SOURCE_TOKEN"))

        openDialog()
        assertFalse(readPdf(sharePdf()).contains("ID_TOKEN"))
    }
}
