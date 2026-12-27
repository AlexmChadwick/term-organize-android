// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.app.Application
import androidx.work.Configuration
import app.termorganize.data.AppDatabase
import app.termorganize.work.SeatCheckWorker

class TermOrganizeApp : Application(), Configuration.Provider {
    internal val database by lazy { AppDatabase.create(this) }
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()

    override fun onCreate() {
        if (System.getProperty("termorganize.freshdb") == "1") {
            deleteDatabase(System.getProperty("termorganize.dbname") ?: "term-organize.db")
        }
        super.onCreate()
        SeatCheckWorker.schedule(this)
    }
}
