// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import app.termorganize.core.model.AppJson
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseSection
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class CatalogStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val term = Term("202710", "Fall 2026 Semester")
    private val snapshot = TermCatalog(
        term = term, sectionsUpdatedAt = 1.0,
        courses = listOf(Course("CS", "3000", "Algorithms and Data")),
        sections = listOf(CourseSection("1", "CS", "3000")),
    )

    @Test fun corruptDownloadFallsBackAndCanBeReplaced() {
        val store = CatalogStore(folder.root) { snapshot }
        val file = File(folder.root, CatalogStore.fileName(term.code))
        file.writeText("{")
        assertEquals(snapshot, store.load(term.code))
        assertFalse(file.exists())
        val fresh = snapshot.copy(sectionsUpdatedAt = 2.0)
        store.save(snapshot)
        store.save(fresh)
        assertEquals(fresh, store.load(term.code))
        assertEquals(listOf(file.name), folder.root.list()!!.toList())
    }

    @Test fun incompleteDownloadDoesNotOutrankTheBundledSnapshot() {
        val store = CatalogStore(folder.root) { snapshot }
        val section = snapshot.sections.single()
        val file = File(folder.root, CatalogStore.fileName(term.code))
        val incomplete = listOf(
            snapshot.copy(courses = emptyList()),
            snapshot.copy(sections = emptyList()),
            snapshot.copy(sections = listOf(section.copy(crn = ""))),
            snapshot.copy(sections = listOf(section, section)),
            snapshot.copy(sections = listOf(section.copy(number = "4050"))),
        ).map { AppJson.catalog.encodeToString(TermCatalog.serializer(), it.copy(sectionsUpdatedAt = 9.0)) }
        for (text in incomplete + """{"term":{"code":"202710","bannerDescription":"Fall"},"sectionsUpdatedAt":9.0}""") {
            file.writeText(text)
            assertEquals(snapshot, store.load(term.code))
        }
    }

    @Test fun failedReplacementKeepsTheOldFile() {
        val target = File(folder.root, "saved.json").apply { File(this, "in-the-way").mkdirs() }
        assertTrue(runCatching { replaceFile(target, "new") }.exceptionOrNull() is IOException)
        assertEquals(listOf(target.name), folder.root.list()!!.toList())
        val old = folder.newFile("old.json").apply { writeText("old") }
        assertTrue(runCatching { replaceFile(File(old, "child.json"), "new") }.exceptionOrNull() is IOException)
        assertEquals("old", old.readText())
    }

    @Test fun wrongTermAndBrokenBundleCannotMasqueradeAsRequestedTerm() {
        val store = CatalogStore(folder.root) { error("Unreadable asset") }
        store.save(snapshot)
        val other = "202730"
        File(folder.root, CatalogStore.fileName(term.code))
            .copyTo(File(folder.root, CatalogStore.fileName(other)))
        assertNull(store.load(other))
        assertEquals(listOf(term.code), store.localCodes())
        assertEquals(snapshot, store.load(term.code))
        assertNull(CatalogStore(folder.root) { snapshot }.load(other))
    }

    @Test fun corruptTermListIsDiscardedAndCanBeRefilled() {
        val store = CatalogStore(folder.root)
        val file = folder.newFile("remote-terms.json")
        file.writeText("[{")
        assertEquals(emptyList<Term>(), store.loadRemoteTerms())
        assertFalse(file.exists())
        store.saveRemoteTerms(listOf(term))
        assertEquals(listOf(term), store.loadRemoteTerms())
    }
}
