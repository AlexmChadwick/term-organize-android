// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.app.Application
import androidx.work.Configuration
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserStore
import app.termorganize.work.SeatAlerts
import app.termorganize.work.SeatCheckWorker

class TermOrganizeApp : Application(), Configuration.Provider {
    private val database by lazy { AppDatabase.create(this) }
    internal val users by lazy { UserStore(database.userDao()) { removed -> SeatAlerts.cancel(this, removed) } }
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()

    override fun onCreate() {
        if (System.getProperty("termorganize.freshdb") == "1") {
            deleteDatabase(System.getProperty("termorganize.dbname") ?: "term-organize.db")
        }
        super.onCreate()
        SeatCheckWorker.schedule(this)
    }
}
