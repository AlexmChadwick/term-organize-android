// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.smoke

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.termorganize.core.banner.appBannerProvider
import app.termorganize.ui.AppModel
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ReleaseSmokeTest {
    @Test fun offlineReleaseJourney() {
        assertThrows(IllegalStateException::class.java) { appBannerProvider().create() }
        val model = AppModel(ApplicationProvider.getApplicationContext())
        runReleaseSmoke(model, runOnMain = { it() }, idleMain = { shadowOf(Looper.getMainLooper()).idle() })
    }

    @Test fun weeklyEventRequiresAllFieldsInTheSameCompleteEvent() {
        val lines = listOf(
            "BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:plan-12345-0@example.org",
            "DTSTART:20270112T140000Z", "DTEND:20270112T150000Z", "RRULE:FREQ=WEEKLY",
            "SUMMARY:TEST 1\r\n 000 Lecture", "END:VEVENT", "END:VCALENDAR",
        )
        fun checkEvent(fields: List<String>) =
            assertWeeklyEvent(fields.joinToString("\r\n"), "PLAN", "12345", "TEST 1000")

        checkEvent(lines)
        for (line in lines) {
            assertThrows(line, AssertionError::class.java) { checkEvent(lines - line) }
        }
        assertThrows(AssertionError::class.java) {
            checkEvent(lines.take(3) + listOf("END:VEVENT", "BEGIN:VEVENT") + lines.drop(3))
        }
    }
}
