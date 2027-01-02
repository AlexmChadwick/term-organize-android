// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import java.io.File
import java.util.UUID

/** Files handed to other apps. Private exports get their own folder, and old exports are pruned. */
class ShareCache(private val directory: File) {
    fun write(name: String, bytes: ByteArray, isolated: Boolean, now: Long = System.currentTimeMillis()): File {
        prune(now)
        // An isolated file keeps its own URI, so a later export cannot change what was shared.
        val parent = if (isolated) File(directory, UUID.randomUUID().toString()) else directory
        parent.mkdirs()
        val file = File(parent, name.replace(Regex("""[\\/:*?"<>|]"""), "-"))
        file.writeBytes(bytes)
        return file
    }

    fun prune(now: Long = System.currentTimeMillis()) {
        directory.listFiles().orEmpty()
            .filter { now - it.lastModified() > KEEP_MILLIS }
            .forEach { it.deleteRecursively() }
    }

    companion object {
        /** Long enough for a receiving app to finish reading a file it was given. */
        const val KEEP_MILLIS = 24 * 60 * 60 * 1000L
    }
}
