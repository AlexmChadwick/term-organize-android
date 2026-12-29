// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** Replaces [file] in one step. A failed write or move throws and leaves the old file in place. */
internal fun replaceFile(file: File, text: String) {
    val directory = file.absoluteFile.parentFile!!
    directory.mkdirs()
    val temp = File.createTempFile("cache-", ".tmp", directory)
    try {
        temp.writeText(text)
        Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE)
    } finally {
        temp.delete()
    }
}
