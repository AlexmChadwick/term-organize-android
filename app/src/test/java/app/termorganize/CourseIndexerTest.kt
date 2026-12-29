// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import androidx.appsearch.app.GenericDocument
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.CourseIndexStore
import app.termorganize.logic.search.CourseIndexWriter
import app.termorganize.logic.search.CourseIndexer
import app.termorganize.logic.search.SearchText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Keeps documents in memory and matches every query word as a prefix, like the real index settings. */
private class FakeStore : CourseIndexStore {
    val stored = linkedMapOf<CourseIndexStore.Id, GenericDocument>()
    var puts = 0
    var searches = 0
    var beforePut: suspend (List<GenericDocument>) -> Set<String> = { emptySet() }

    override suspend fun prepare() = Unit
    override fun reset() = Unit

    override suspend fun put(documents: List<GenericDocument>): Set<String> {
        val failed = beforePut(documents)
        documents.filter { it.id !in failed }.forEach {
            puts++
            stored[CourseIndexStore.Id(it.namespace, it.id)] = it
        }
        return failed
    }

    override suspend fun documents(term: String?) = stored.keys.filter { term == null || it.term == term }

    override suspend fun remove(term: String, ids: Collection<String>) {
        ids.forEach { stored.remove(CourseIndexStore.Id(term, it)) }
    }

    override suspend fun search(term: String, text: String): List<CourseIndexStore.Match> {
        searches++
        return stored.filterKeys { it.term == term }.values.filter { document ->
            val words = listOf("code", "title", "description", "keywords")
                .flatMap { document.getPropertyStringArray(it).orEmpty().toList() }.flatMap(SearchText::words)
            text.split(' ').all { token -> words.any { it.startsWith(token) } }
        }.map { CourseIndexStore.Match(CourseKey(it.getPropertyString("subject")!!, it.getPropertyString("number")!!), 1.0) }.reversed()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CourseIndexerTest {
    private val store = FakeStore()
    private val indexer = CourseIndexer(CourseIndexWriter(store, keepOtherTerms = true))

    private fun catalog(vararg courses: Course, term: String = "202710") = CatalogIndex.build(
        TermCatalog(
            term = Term(term, "Term $term"),
            subjects = listOf(Subject("CS", "Computer Science"), Subject("CSYE", "Computer Systems Engineering")),
            courses = courses.toList(),
        ),
    )

    private suspend fun CourseIndexer.open(catalog: CatalogIndex): Boolean {
        begin(catalog)
        return index(catalog)
    }

    private suspend fun CourseIndexer.codes(catalog: CatalogIndex, text: String) = search(catalog, text)?.map { it.code }

    @Test fun everyMatchIsReturnedInCourseOrderAndRemovedCoursesDoNotHideThem() = runTest {
        val courses = (1000 until 1450).map { Course("CS", "$it", "Topic", attributes = listOf("NCFQ")) }
        val all = catalog(*courses.toTypedArray())
        assertTrue(indexer.open(all))
        assertEquals(courses.map { it.code }, indexer.codes(all, "formal quantitative reasoning"))

        // Even if a stored document outlives its course, the search skips it.
        val fewer = catalog(*courses.drop(300).toTypedArray())
        assertTrue(indexer.open(fewer))
        val old = CourseIndexStore.Id("202710", "CS_1000")
        assertFalse(old in store.stored)
        store.stored[old] = store.stored.values.first().let { GenericDocument.Builder<GenericDocument.Builder<*>>("202710", "CS_1000", "Course").setPropertyString("keywords", "Formal Quantitative Reasoning").setPropertyString("subject", "CS").setPropertyString("number", "1000").build() }
        assertEquals(courses.drop(300).map { it.code }, indexer.codes(fewer, "formal quantitative reasoning"))
    }

    @Test fun aMissingCodeNeverReturnsALongerSubject() = runTest {
        val index = catalog(
            Course("CSYE", "6225", "Network Structures and Cloud Computing"),
            Course("CSYE", "7000", "Cloud Projects", description = "Continues CS 6225."),
        )
        assertTrue(indexer.open(index))
        for (text in listOf("CS 6225", "cs6225", "CS-6225")) assertEquals(text, emptyList<String>(), indexer.codes(index, text))
        assertEquals(0, store.searches)
        assertEquals(listOf("CSYE 7000"), indexer.codes(index, "cloud CS 6225"))
        assertEquals(listOf("CSYE 6225"), indexer.codes(index, "network CSYE 6225"))
    }

    @Test fun searchWaitsForTheIndexInsteadOfReportingAMiss() = runTest {
        val gate = CompletableDeferred<Unit>()
        store.beforePut = { gate.await(); emptySet() }
        val index = catalog(Course("CS", "3000", "Algorithms"))
        indexer.begin(index)
        val search = async { indexer.codes(index, "algorithms") }
        launch { indexer.index(index) }
        runCurrent()
        assertFalse(search.isCompleted)
        gate.complete(Unit)
        assertEquals(listOf("CS 3000"), search.await())
    }

    @Test fun rejectedDocumentsAreRetriedAndAnIncompleteIndexIsUnavailable() = runTest {
        val index = catalog(Course("CS", "3000", "Algorithms"), Course("CS", "3500", "Objects"))
        var failures = 1
        store.beforePut = { if (failures-- > 0) setOf("CS_3000") else emptySet() }
        assertTrue(indexer.open(index))
        assertEquals(2, store.puts)
        assertEquals(listOf("CS 3000"), indexer.codes(index, "algorithms"))

        val changed = catalog(Course("CS", "3000", "Algorithms and Data"), Course("CS", "3500", "Objects"))
        store.beforePut = { setOf("CS_3000") }
        assertFalse(indexer.open(changed))
        assertNull(indexer.codes(changed, "data"))

        store.beforePut = { throw UnsatisfiedLinkError("icing") }
        assertFalse(indexer.open(index))
        assertNull(indexer.codes(index, "algorithms"))
    }

    @Test fun onlyChangedCoursesAreWrittenAgain() = runTest {
        indexer.open(catalog(Course("CS", "3000", "Algorithms", attributes = listOf("NCFQ")), Course("CS", "3500", "Objects")))
        assertEquals(2, store.puts)
        val changed = catalog(Course("CS", "3000", "Algorithms"), Course("CS", "3500", "Objects"))
        indexer.open(changed)
        assertEquals(3, store.puts)
        assertEquals(emptyList<String>(), indexer.codes(changed, "formal reasoning"))
    }

    @Test fun anOlderWriterCannotReplaceANewerCatalogAndTermsStaySeparate() = runTest {
        val gate = CompletableDeferred<Unit>()
        val old = catalog(Course("CS", "3000", "Old Title"))
        val spring = catalog(Course("CS", "3000", "Spring Title"), term = "202730")
        val new = catalog(Course("CS", "3000", "New Title"))
        store.beforePut = { gate.await(); emptySet() }
        indexer.begin(old)
        val first = launch { indexer.index(old) }
        runCurrent()
        first.cancel()
        val later = listOf(spring, new).map { next ->
            indexer.begin(next)
            launch { indexer.index(next) }
        }
        runCurrent()
        assertNull(indexer.search(old, "title"))
        gate.complete(Unit)
        later.forEach { it.join() }
        assertEquals("New Title", store.stored.getValue(CourseIndexStore.Id("202710", "CS_3000")).getPropertyString("title"))
        assertEquals(emptyList<String>(), indexer.codes(new, "spring"))
        assertEquals(listOf("CS 3000"), indexer.codes(new, "new"))
    }

    @Test fun theSystemIndexKeepsOnlyTheOpenTerm() = runTest {
        val system = FakeStore()
        val both = CourseIndexer(CourseIndexWriter(store, keepOtherTerms = true), CourseIndexWriter(system, keepOtherTerms = false))
        both.open(catalog(Course("CS", "3000", "Fall")))
        both.open(catalog(Course("CS", "3500", "Spring"), term = "202730"))
        both.open(catalog(Course("CS", "3000", "Fall")))
        assertEquals(setOf(CourseIndexStore.Id("202710", "CS_3000")), system.stored.keys)
        assertEquals(2, store.stored.size)
    }

    @Test fun leftoversFromAnEarlierProcessAreRemoved() = runTest {
        indexer.open(catalog(Course("CS", "1000", "Gone"), Course("CS", "3000", "Kept")))
        val next = CourseIndexer(CourseIndexWriter(store, keepOtherTerms = true))
        next.open(catalog(Course("CS", "3000", "Kept")))
        assertEquals(setOf("CS_3000"), store.stored.keys.map { it.id }.toSet())
    }
}
