// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.Course
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.data.CatalogStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CatalogSaveTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun startupRemovesStaleCatalogSaveFilesOnly() {
        val directory = folder.root
        val stale = File(directory, "term-202610.jsondeadbeef.tmp").apply { writeText("partial") }
        val unrelated = File(directory, "other.tmp").apply { writeText("keep") }

        CatalogStore(directory)

        assertFalse(stale.exists())
        assertTrue(unrelated.exists())
    }

    @Test fun aReaderOfTheOldFileNeverSeesTheReplacementPartlyWritten() {
        val directory = folder.root
        val store = CatalogStore(directory)
        val term = Term("202610", "Fall 2025 Semester")
        fun catalog(title: String) = TermCatalog(term = term, courses = listOf(Course("ZZZZ", "9001", title)))
        store.save(catalog("First version"))
        val file = File(directory, CatalogStore.fileName(term.code))
        val original = file.readText()
        // A handle opened before the save stands for a read that overlaps it.
        file.inputStream().use { reader ->
            store.save(catalog("A much longer second version"))
            assertEquals(original, reader.readBytes().decodeToString())
        }
        assertEquals("A much longer second version", store.load(term.code)?.courses?.single()?.title)
        assertEquals(listOf(file.name), directory.list()?.toList())
    }
}
