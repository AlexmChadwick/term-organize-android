// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserRow
import app.termorganize.logic.degree.UserJson
import app.termorganize.ui.AppModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class)
class StoredIdentityStartupTest {
    @get:Rule
    val fakeBannerRule = FakeBannerRule()

    @Test fun startupRewritesAStoredDocumentWithoutIdentityFields() {
        val property = "termorganize.dbname"
        val previous = System.getProperty(property)
        System.setProperty(property, "stored-identity.db")
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = AppDatabase.create(app)
        try {
            val legacy = """{"version":2,"degreePlans":[{"id":"d","name":"Degree","isPrimary":true,""" +
                """"studentName":"Synthetic Person","studentID":"000000000","importedFrom":"synthetic.pdf","terms":[]}]}"""
            runBlocking(Dispatchers.IO) { db.userDao().upsert(UserRow(json = legacy)) }
            val model = AppModel(app)
            fun stored() = runBlocking(Dispatchers.IO) { db.userDao().get()!!.json }
            val deadline = System.currentTimeMillis() + 30_000
            while (stored() == legacy && System.currentTimeMillis() < deadline) {
                shadowOf(app.mainLooper).idle()
                Thread.sleep(20)
            }
            val saved = stored()
            for (gone in listOf("studentName", "studentID", "importedFrom", "Synthetic Person", "000000000", "synthetic.pdf")) {
                assertFalse(gone, gone in saved)
            }
            assertEquals(model.user.value.degreePlans, UserJson.decode(saved).degreePlans)
        } finally {
            db.close()
            if (previous == null) System.clearProperty(property) else System.setProperty(property, previous)
        }
    }
}
