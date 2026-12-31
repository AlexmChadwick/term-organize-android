// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.termorganize.smoke.runReleaseSmoke
import app.termorganize.ui.AppModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReleaseSmokeInstrumentedTest {
    @get:Rule
    val activity = ActivityScenarioRule(MainActivity::class.java)

    @Test fun offlineReleaseJourney() {
        lateinit var model: AppModel
        activity.scenario.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }
        runReleaseSmoke(model, runOnMain = { change ->
            activity.scenario.onActivity { change() }
        })
    }
}
