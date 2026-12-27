// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserBackup
import app.termorganize.data.UserRow
import app.termorganize.logic.degree.UserData
import app.termorganize.ui.AppModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UserBackupStorageTest {
    @get:Rule(order = 0) val banner = FakeBannerRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private val database by lazy { AppDatabase.create(compose.activity.application) }

    @After fun closeDatabase() = database.close()

    private fun storedRow() = runBlocking(Dispatchers.IO) { database.userDao().get() }

    private fun startWith(row: UserRow): AppModel {
        val dao = database.userDao()
        runBlocking(Dispatchers.IO) { dao.upsert(row) }
        // Keep the activity idle without the app's snackbar consuming error messages.
        compose.setContent { }
        val model = compose.runOnIdle {
            val activity = compose.activity
            val factory = ViewModelProvider.AndroidViewModelFactory(activity.application)
            ViewModelProvider(activity, factory)[AppModel::class.java]
        }
        compose.waitUntil(timeoutMillis = 60_000) { compose.runOnIdle { model.index.value != null } }
        return model
    }

    @Test fun unreadableRowStillAllowsCatalogStartupAndStaysOnDisk() {
        val row = UserRow(json = """{"plans":[""")
        val model = startWith(row)
        assertNotNull(model.error.value)
        assertEquals(row, storedRow())
    }

    @Test fun rejectedFilesLeaveMemoryAndRoomIntactUntilAValidImport() {
        val original = UserData(searchHistory = listOf("keep"))
        val row = UserRow(json = UserBackup.encode(original))
        val model = startWith(row)
        assertNull(model.error.value)
        assertEquals(original, model.user.value)

        val file = File(compose.activity.cacheDir, "backup.json")
        val uri = Uri.fromFile(file)
        for (bytes in listOf(
            """{"other":"data"}""".toByteArray(),
            """{"searchHistory":["partial"],"saved":[{}]}""".toByteArray(),
            "{\"searchHistory\":[\"".toByteArray() + 0xff.toByte() + "\"]}".toByteArray(),
        )) {
            file.writeBytes(bytes)
            model.clearError()
            model.importUser(uri)
            compose.waitUntil(timeoutMillis = 10_000) { model.error.value != null }
            assertEquals(original, model.user.value)
            assertEquals(row, storedRow())
        }

        model.clearError()
        file.writeText("""{"version":1,"searchHistory":["café"]}""")
        model.importUser(uri)
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.runOnIdle { model.user.value != original || model.error.value != null }
        }
        assertNull(model.error.value)
        val replacement = UserData(searchHistory = listOf("café"))
        assertEquals(replacement, model.user.value)
        assertEquals(UserRow(json = UserBackup.encode(replacement)), storedRow())
    }
}
