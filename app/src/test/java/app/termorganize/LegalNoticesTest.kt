// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.logic.rooms.LegalText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class LegalNoticesTest {
    private val notices = File("src/main/assets/legal/THIRD_PARTY_NOTICES.txt").readText()

    @Test fun sourceOfferPointsToTheAndroidRepository() {
        assertEquals("https://github.com/AlexmChadwick/term-organize-android", LegalText.SOURCE_CODE_URL)
        val notice = File("../NOTICE.md").readText()
        assertTrue(notice.contains("Settings offers the corresponding source at <${LegalText.SOURCE_CODE_URL}>"))
    }

    @Test fun licensesThatRequireTheirTextShipWithTheApp() {
        assertTrue(notices.contains("Copyright 2016-2025 JetBrains s.r.o and contributors"))
        assertTrue(notices.contains("kotlinx.serialization library."))
        assertTrue(notices.contains("kotlinx-io library."))
        assertTrue(notices.contains("Stephen Colebourne & Michael Nascimento Santos"))
        assertTrue(notices.contains("Boost Software License - Version 1.0"))
        assertTrue(notices.contains("QOS.ch Sarl"))
        assertTrue(notices.contains("Permission is hereby granted"))
        assertTrue(notices.contains("Copyright 2008 Google Inc."))
        assertTrue(notices.contains("Redistributions in binary form must reproduce"))
        assertTrue(notices.contains("https://publicsuffix.org/list/public_suffix_list.dat"))
    }

    @Test fun fullApacheAndMozillaLicensesAreBundled() {
        // Check the complete texts, including their appendices, even if a file is truncated.
        fun digest(name: String): String {
            val bytes = File("src/main/assets/legal/$name").readBytes()
            return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
        assertEquals("cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30", digest("APACHE-2.0.txt"))
        assertEquals("1f256ecad192880510e84ad60474eab7589218784b9a50bc7ceee34c2b91f1d5", digest("MPL-2.0.txt"))
    }

    @Test fun shippedLicenseMatchesTheRepositoryLicense() {
        assertEquals(File("../LICENSE").readText(), File("src/main/assets/legal/LICENSE.txt").readText())
    }
}
