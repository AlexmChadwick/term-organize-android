// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserBackup
import app.termorganize.core.model.CourseKey
import app.termorganize.data.UserRecovery
import app.termorganize.data.UserRow
import app.termorganize.data.WidgetFiles
import app.termorganize.logic.degree.AppPreferences
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.RecentCourse
import app.termorganize.logic.degree.SavedCourse
import app.termorganize.logic.degree.SchedulePlan
import app.termorganize.logic.degree.UserData
import app.termorganize.ui.AppModel
import app.termorganize.ui.TermOrganizeRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UserBackupStorageTest {
    @get:Rule(order = 0) val banner = FakeBannerRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private val database by lazy { AppDatabase.create(compose.activity.application) }

    @After fun closeDatabase() = database.close()

    private fun storedRow() = runBlocking(Dispatchers.IO) { database.userDao().get() }

    private fun startWith(row: UserRow, content: @Composable (AppModel) -> Unit = {}): AppModel {
        val dao = database.userDao()
        runBlocking(Dispatchers.IO) { dao.upsert(row) }
        val model = compose.runOnIdle {
            val activity = compose.activity
            val factory = ViewModelProvider.AndroidViewModelFactory(activity.application)
            ViewModelProvider(activity, factory)[AppModel::class.java]
        }
        // By default nothing is shown, so the app's snackbar does not consume error messages.
        compose.setContent { content(model) }
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { model.index.value != null } }
        return model
    }

    private val current = UserData(
        plans = listOf(SchedulePlan(id = "plan", name = "Fall", termCode = "202710", createdAt = 1, updatedAt = 1)),
        degreePlans = listOf(DegreePlan(id = "degree", name = "Degree", createdAt = 1, updatedAt = 1)),
        searchHistory = listOf("keep"),
    )
    private val replacement = UserData(searchHistory = listOf("café"))

    private fun row(data: UserData) = UserRow(json = UserBackup.encode(data))

    private fun waitFor(condition: () -> Boolean) =
        compose.waitUntil(timeoutMillis = 10_000) { compose.runOnIdle(condition) }

    private fun pick(model: AppModel, bytes: ByteArray) {
        val file = File(compose.activity.cacheDir, "backup.json").apply { writeBytes(bytes) }
        compose.runOnIdle {
            model.clearError()
            model.importUser(Uri.fromFile(file))
        }
        waitFor { model.error.value != null || model.pendingImport.value != null }
    }

    private fun offer(model: AppModel, data: UserData) {
        pick(model, UserBackup.encode(data).toByteArray())
        assertNull(model.error.value)
        assertEquals(data, model.pendingImport.value)
    }

    private fun recoveryCopies() =
        UserRecovery.directory(compose.activity).listFiles().orEmpty().map { it.readText() }

    private fun failWrites() = database.openHelper.writableDatabase.run {
        for (kind in listOf("INSERT", "UPDATE")) {
            execSQL("CREATE TRIGGER fail_$kind BEFORE $kind ON user_document BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        }
    }

    @Test fun editingAfterAnUnreadableStartKeepsTheOriginal() {
        val damaged = UserRow(json = """{"plans":[""")
        val model = startWith(damaged)
        assertNotNull(model.error.value)
        assertEquals(damaged, storedRow())
        assertEquals(listOf(damaged.json), recoveryCopies())

        compose.runOnIdle { model.setAppPreferences { it.copy(showWeekends = true) } }
        waitFor { storedRow() != damaged }
        assertEquals(row(model.user.value), storedRow())
        assertEquals(listOf(damaged.json), recoveryCopies())

        val reopened = compose.runOnIdle { AppModel(compose.activity.application) }
        waitFor { reopened.index.value != null }
        assertNull(reopened.error.value)
        assertTrue(reopened.user.value.preferences.showWeekends)
    }

    @Test fun partlyReadableStartWarnsAndKeepsTheOriginal() {
        val damaged = UserRow(json = """{"searchHistory":["keep"],"degreePlans":[{"name":"Plan","terms":[{"season":"FUTURE","year":2027}]}]}""")
        val model = startWith(damaged)
        assertNotNull(model.error.value)
        assertEquals("Plan", model.user.value.degreePlans.single().name)
        compose.runOnIdle { model.rememberSearch("biology") }
        waitFor { storedRow() != damaged }
        assertEquals(listOf("biology", "keep"), UserBackup.decode(storedRow()!!.json).searchHistory)
        assertEquals(listOf(damaged.json), recoveryCopies())
    }

    @Test fun damagedRowIsNotOverwrittenWhenItCannotBeCopied() {
        UserRecovery.directory(compose.activity).writeText("not a folder")
        val damaged = UserRow(json = """{"plans":[""")
        val model = startWith(damaged)
        compose.runOnIdle {
            model.clearError()
            model.setAppPreferences { it.copy(showWeekends = true) }
        }
        waitFor { model.error.value != null }
        assertEquals(damaged, storedRow())
        offer(model, replacement)
        compose.runOnIdle { model.confirmImport() }
        waitFor { model.error.value != null }
        assertEquals(damaged, storedRow())
    }

    @Test fun rejectedFilesLeaveMemoryAndRoomIntactUntilAConfirmedImport() {
        val original = row(current)
        val model = startWith(original)
        assertNull(model.error.value)
        assertEquals(current, model.user.value)
        for (bytes in listOf(
            """{"application":"reader","searchHistory":["books"]}""".toByteArray(),
            """{"other":"data"}""".toByteArray(),
            """{"searchHistory":["partial"],"saved":[{}]}""".toByteArray(),
            "{\"searchHistory\":[\"".toByteArray() + 0xff.toByte() + "\"]}".toByteArray(),
        )) {
            pick(model, bytes)
            assertNotNull(model.error.value)
            assertNull(model.pendingImport.value)
            assertEquals(current, model.user.value)
            assertEquals(original, storedRow())
        }

        offer(model, replacement)
        assertEquals(current, model.user.value)
        assertEquals(original, storedRow())
        compose.runOnIdle { model.confirmImport() }
        waitFor { model.user.value == replacement }
        assertNull(model.error.value)
        assertEquals(row(replacement), storedRow())
    }

    @Test fun importDialogNamesWhatIsReplacedAndCanBeCancelled() {
        val original = row(current)
        val model = startWith(original) {
            TermOrganizeRoot(it, startRoute = null, onImportPdf = {}, onImportJson = {})
        }
        offer(model, replacement)
        compose.onNodeWithText("1 schedule, 1 degree plan", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Replace your data?").assertDoesNotExist()
        assertEquals(original, storedRow())

        offer(model, replacement)
        compose.onNodeWithText("Replace").performClick()
        waitFor { model.user.value == replacement }
        assertEquals(row(replacement), storedRow())
    }

    @Test fun importWinsOverEarlierEditsAndKeepsLaterOnes() {
        val model = startWith(row(current))
        offer(model, replacement)
        compose.runOnIdle {
            model.rememberSearch("before")
            model.confirmImport()
            model.setAppPreferences { it.copy(showWeekends = true) }
        }
        val expected = replacement.copy(preferences = AppPreferences(showWeekends = true))
        waitFor { model.user.value == expected && storedRow() == row(expected) }
        assertNull(model.error.value)
    }

    @Test fun editsBuildOnADocumentSavedElsewhere() {
        val model = startWith(row(current))
        val elsewhere = current.copy(saved = listOf(SavedCourse(CourseKey("TEST", "1001"), "202710", 1)))
        runBlocking(Dispatchers.IO) { database.userDao().upsert(row(elsewhere)) }
        compose.runOnIdle { model.setAppPreferences { it.copy(showWeekends = true) } }
        val expected = elsewhere.copy(preferences = AppPreferences(showWeekends = true))
        waitFor { storedRow() == row(expected) }
        assertEquals(expected, model.user.value)
    }

    @Test fun emptyImportClearsTheWidget() {
        val scheduled = current.copy(plans = current.plans.map { it.copy(isPrimary = true, selectedCRNs = listOf("00123")) })
        val model = startWith(row(scheduled))
        assertNotNull(WidgetFiles.load(compose.activity))
        offer(model, UserData())
        compose.runOnIdle { model.confirmImport() }
        waitFor { model.user.value == UserData() }
        assertNull(WidgetFiles.load(compose.activity))
    }

    @Test fun failedWriteReportsAndKeepsDataAndWidget() {
        val scheduled = current.copy(plans = current.plans.map { it.copy(isPrimary = true, selectedCRNs = listOf("00123")) })
        val original = row(scheduled)
        val model = startWith(original)
        val widget = WidgetFiles.load(compose.activity)
        assertNotNull(widget)
        failWrites()
        offer(model, replacement)
        compose.runOnIdle { model.confirmImport() }
        waitFor { model.error.value != null }
        assertEquals(scheduled, model.user.value)
        assertEquals(original, storedRow())
        assertEquals(widget, WidgetFiles.load(compose.activity))

        compose.runOnIdle {
            model.clearError()
            model.rememberSearch("biology")
        }
        waitFor { model.error.value != null }
        assertEquals(original, storedRow())
    }

    @Test fun importKeepsADamagedRowWrittenByAnotherWindow() {
        val model = startWith(row(current))
        assertNull(model.error.value)
        val damaged = UserRow(json = """{"plans":[""")
        runBlocking(Dispatchers.IO) { database.userDao().upsert(damaged) }
        offer(model, replacement)
        compose.runOnIdle { model.confirmImport() }
        waitFor { storedRow() == row(replacement) }
        assertEquals(listOf(damaged.json), recoveryCopies())
        assertNull(model.error.value)
    }

    @Test fun widgetWriteFailureAfterImportIsReportedAndDataIsSaved() {
        val scheduled = replacement.copy(
            plans = listOf(SchedulePlan(id = "p", name = "Fall", termCode = "202710", isPrimary = true, selectedCRNs = listOf("00123"), createdAt = 1, updatedAt = 1)),
        )
        val model = startWith(row(current))
        // A directory with the widget file's name makes every widget write fail with an IOException.
        val widgetFile = File(compose.activity.filesDir, "widget-schedule.json")
        check(widgetFile.mkdir()) { "Could not block the widget file with a directory" }
        try {
            widgetFile.writeText("x")
            error("Writing the widget file should fail while a directory blocks it")
        } catch (_: IOException) {
        }
        offer(model, scheduled)
        compose.runOnIdle { model.confirmImport() }
        waitFor { model.error.value != null }
        assertEquals(row(scheduled), storedRow())
        assertEquals(scheduled, model.user.value)
        compose.runOnIdle {
            model.clearError()
            model.rememberSearch("after")
        }
        waitFor { "after" in UserBackup.decode(storedRow()!!.json).searchHistory }
    }

    @Test fun importDialogNamesRecentCourses() {
        val model = startWith(row(current)) {
            TermOrganizeRoot(it, startRoute = null, onImportPdf = {}, onImportJson = {})
        }
        val withRecents = replacement.copy(recents = listOf(RecentCourse(CourseKey("TEST", "1001"), "202710", 1)))
        offer(model, withRecents)
        compose.onNodeWithText("1 recent course", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(row(current), storedRow())
    }
}
