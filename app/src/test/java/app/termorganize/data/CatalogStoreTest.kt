// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CatalogStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val term = Term("202710", "Fall 2026 Semester")
    private val snapshot = TermCatalog(term = term, sectionsUpdatedAt = 1.0)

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
