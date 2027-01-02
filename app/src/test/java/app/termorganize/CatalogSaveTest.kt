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

    @Test fun removeStaleTempFilesDeletesMatchingFilesOnly() {
        val directory = folder.root
        val stale = File(directory, "term-202610.jsondeadbeef.tmp").apply { writeText("partial") }
        val catalog = File(directory, "term-202610.json").apply { writeText("{}") }
        val unrelated = File(directory, "other.tmp").apply { writeText("keep") }
        val matchingDirectory = File(directory, "term-202610.jsonfolder.tmp").apply { mkdir() }
        val nestedFile = File(matchingDirectory, "child").apply { writeText("keep") }

        CatalogStore.removeStaleTempFiles(directory)

        assertFalse(stale.exists())
        assertTrue(catalog.exists())
        assertTrue(unrelated.exists())
        assertTrue(matchingDirectory.exists())
        assertTrue(nestedFile.exists())
    }

    @Test fun constructingCatalogStoreLeavesExistingTempFilesAlone() {
        val directory = folder.root
        val active = File(directory, "term-202610.jsonactive.tmp").apply { writeText("partial") }

        CatalogStore(directory)
        CatalogStore(directory)

        assertTrue(active.exists())
    }

    @Test fun constructingCatalogStoreAndCleanupHandleUnlistableDirectory() {
        val notADirectory = folder.newFile("not-a-directory").apply { writeText("data") }

        CatalogStore(notADirectory)
        CatalogStore.removeStaleTempFiles(notADirectory)

        assertTrue(notADirectory.exists())
    }

    @Test fun saveCleansStaleTempFilesOnlyOncePerDirectory() {
        val directory = folder.root
        val term = Term("202610", "Fall 2025 Semester")
        fun catalog(title: String) = TermCatalog(term = term, courses = listOf(Course("ZZZZ", "9001", title)))
        val stale = File(directory, "term-202610.jsonold.tmp").apply { writeText("partial") }

        val firstStore = CatalogStore(directory)
        assertTrue(stale.exists())

        firstStore.save(catalog("First version"))
        assertFalse(stale.exists())

        val later = File(directory, "term-202610.jsonlater.tmp").apply { writeText("in-flight") }
        CatalogStore(directory).save(catalog("Second version"))
        assertTrue(later.exists())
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
