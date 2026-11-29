// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.termorganize.ui.AppModel
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric builds a fresh Application per test while the process-wide ViewModel factory cache survives,
 * so the model must bind to the current application. The second test seeds that cache from a different
 * application itself, so it fails on a regression to plain `by viewModels()` even when run alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ActivityApplicationBindingTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun a_firstApplicationBindsFirstActivityModel() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        assertSame(application, modelApplication())
    }

    @Test
    fun b_secondApplicationBindsSecondActivityModel() {
        val current = ApplicationProvider.getApplicationContext<Application>()
        val seeded = SeedApplication().also { it.attach(current) }
        val field = ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
        field.isAccessible = true
        val previous = field.get(null)
        // Seed the process-wide factory from a different application, as a prior test's activity would have.
        field.set(null, ViewModelProvider.AndroidViewModelFactory(seeded))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val bound = ViewModelProvider(activity)[AppModel::class.java].getApplication<Application>()
                    assertNotSame("model bound to the seeded application", seeded, bound)
                    assertSame(current, bound)
                }
            }
        } finally {
            field.set(null, previous)
        }
    }

    private fun modelApplication(): Application =
        compose.runOnIdle { ViewModelProvider(compose.activity)[AppModel::class.java] }.getApplication()

    private class SeedApplication : Application() {
        fun attach(base: Context) = attachBaseContext(base)
    }
}
