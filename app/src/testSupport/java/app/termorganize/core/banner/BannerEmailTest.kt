// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.core.banner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Exercise Banner conversion on both Android and the host JVM. */
class BannerEmailTest {
    private fun email(raw: String) = BannerFaculty("Office", raw, true).toInstructor()!!.email

    @Test fun bannerRejectsPaddedFieldsButKeepsAddressLists() {
        for (space in listOf(" ", "\t", "\r\n", "\u00A0", "\u2009")) {
            assertNull(email("office@neu.edu$space"))
            assertNull(email("${space}office@northeastern.edu"))
        }
        assertEquals("a@NEU.edu b@northeastern.edu", email("a@NEU.edu b@northeastern.edu"))
        assertEquals("a@NEU.edu b@northeastern.edu", email("<a@NEU.edu>; b@northeastern.edu"))
    }

    @Test fun bannerNeverKeepsAnAddressFragmentAfterWhitespace() {
        assertNull(email("of\u00A0fice@neu.edu"))
        for (space in listOf("\u2009", "\u202F", "\t", "\r\n", "\u0085")) {
            val malformed = "of${space}fice@neu.edu"
            assertNull(email(malformed))
            assertEquals("a@NEU.edu", email("$malformed, a@NEU.edu"))
        }
    }
}
