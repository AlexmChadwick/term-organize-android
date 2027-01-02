// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.app.Application
import androidx.work.Configuration
import app.termorganize.data.CatalogStore
import app.termorganize.work.SeatCheckWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class TermOrganizeApp : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()

    override fun onCreate() {
        if (System.getProperty("termorganize.freshdb") == "1") {
            deleteDatabase(System.getProperty("termorganize.dbname") ?: "term-organize.db")
        }
        super.onCreate()
        val catalogDirectory = File(filesDir, "catalogs")
        CoroutineScope(Dispatchers.IO).launch {
            CatalogStore.removeStaleTempFilesOnce(catalogDirectory)
        }
        SeatCheckWorker.schedule(this)
    }
}
