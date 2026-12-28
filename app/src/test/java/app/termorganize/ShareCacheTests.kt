// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.data.ShareCache
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShareCacheTests {
    @get:Rule val folder = TemporaryFolder()

    @Test fun oldExportsArePrunedAndRecentOnesStay() {
        val now = System.currentTimeMillis()
        val cache = ShareCache(folder.root)
        val old = cache.write("Plan.pdf", byteArrayOf(1), isolated = true, now = now)
        val recent = cache.write("Plan.pdf", byteArrayOf(2), isolated = true, now = now)
        // Versions before isolated folders wrote exports straight into the share folder.
        val legacy = File(folder.root, "Legacy.pdf").apply { writeBytes(byteArrayOf(3)) }
        assertNotEquals(old, recent)
        assertTrue(old.parentFile!!.setLastModified(now - ShareCache.KEEP_MILLIS - 60_000))
        assertTrue(legacy.setLastModified(now - ShareCache.KEEP_MILLIS - 60_000))
        assertTrue(recent.parentFile!!.setLastModified(now - ShareCache.KEEP_MILLIS + 60_000))

        val next = cache.write("Plan.pdf", byteArrayOf(4), isolated = true, now = now)

        assertFalse(old.parentFile!!.exists())
        assertFalse(legacy.exists())
        assertEquals(2, recent.readBytes().single().toInt())
        assertEquals(4, next.readBytes().single().toInt())
    }

    @Test fun namesCannotLeaveTheShareFolder() {
        val file = ShareCache(folder.root).write("../a/b.pdf", byteArrayOf(1), isolated = false)
        assertEquals(folder.root, file.parentFile)
    }
}
