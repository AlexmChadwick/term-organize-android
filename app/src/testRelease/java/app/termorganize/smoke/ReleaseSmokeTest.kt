// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.smoke

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.termorganize.ui.AppModel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ReleaseSmokeTest {
    @Test fun offlineReleaseJourney() {
        val model = AppModel(ApplicationProvider.getApplicationContext())
        runReleaseSmoke(model) { shadowOf(Looper.getMainLooper()).idle() }
    }
}
