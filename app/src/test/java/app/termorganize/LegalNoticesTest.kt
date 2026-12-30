// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.logic.rooms.LegalText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LegalNoticesTest {
    private val notices = File("src/main/assets/legal/THIRD_PARTY_NOTICES.txt").readText()

    @Test fun sourceOfferPointsToTheAndroidRepository() {
        assertEquals("https://github.com/AlexmChadwick/term-organize-android", LegalText.SOURCE_CODE_URL)
        val notice = File("../NOTICE.md").readText()
        assertTrue(notice.contains("Settings offers the corresponding source at <${LegalText.SOURCE_CODE_URL}>"))
    }

    @Test fun licensesThatRequireTheirTextShipWithTheApp() {
        assertTrue(notices.contains("QOS.ch Sarl"))
        assertTrue(notices.contains("Permission is hereby granted"))
        assertTrue(notices.contains("Copyright 2008 Google Inc."))
        assertTrue(notices.contains("Redistributions in binary form must reproduce"))
        assertTrue(notices.contains("https://publicsuffix.org/list/public_suffix_list.dat"))
    }

    @Test fun shippedLicenseMatchesTheRepositoryLicense() {
        assertEquals(File("../LICENSE").readText(), File("src/main/assets/legal/LICENSE.txt").readText())
    }
}
