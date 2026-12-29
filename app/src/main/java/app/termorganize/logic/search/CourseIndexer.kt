// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.search

import androidx.appsearch.app.GenericDocument
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** The AppSearch calls the indexer needs. Tests replace it because the JVM cannot load Icing. */
internal interface CourseIndexStore {
    data class Id(val term: String, val id: String)
    data class Match(val key: CourseKey, val score: Double)

    suspend fun prepare()

    /** Returns the IDs that were not written. */
    suspend fun put(documents: List<GenericDocument>): Set<String>

    /** Every stored document in [term], or in all terms when it is null. */
    suspend fun documents(term: String?): List<Id>
    suspend fun remove(term: String, ids: Collection<String>)

    /** All matches, not just the first page. */
    suspend fun search(term: String, text: String): List<Match>
    fun reset()
}

/** Makes one store match a catalog. Writes are serialized, and unchanged courses are skipped. */
internal class CourseIndexWriter(val store: CourseIndexStore, private val keepOtherTerms: Boolean) {
    private data class Entry(val course: Course, val subjectName: String)

    private class Stored {
        val entries = HashMap<String, Entry>()
        /** False until documents left by an earlier process or catalog have been looked for. */
        var swept = false
    }

    private val lock = Mutex()
    private val terms = HashMap<String, Stored>()

    /** True only when every course was written and no removed course is left. */
    suspend fun publish(catalog: CatalogIndex): Boolean {
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_MS * attempt)
            val complete = lock.withLock {
                try {
                    write(catalog)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    // A missing native library is an Error, so this is deliberately broad.
                    terms.clear()
                    runCatching { store.reset() }
                    false
                }
            }
            if (complete) return true
        }
        return false
    }

    private suspend fun write(catalog: CatalogIndex): Boolean {
        val term = catalog.term.code
        if (terms.isEmpty()) step { store.prepare() }
        if (!keepOtherTerms) terms.keys.retainAll(setOf(term))
        val stored = terms.getOrPut(term) { Stored() }
        val wanted = catalog.courses.associate { course ->
            CourseAppSearch.documentId(course.key) to Entry(course, catalog.subjectName(course.subject) ?: course.subject)
        }
        var complete = true
        wanted.filter { (id, entry) -> stored.entries[id] != entry }.entries.chunked(BATCH).forEach { batch ->
            val failed = step { store.put(batch.map { CourseAppSearch.document(term, it.value.course, it.value.subjectName) }) }
            batch.forEach { (id, entry) -> if (id in failed) stored.entries.remove(id) else stored.entries[id] = entry }
            if (failed.isNotEmpty()) complete = false
        }
        val present = if (stored.swept) {
            stored.entries.keys.map { CourseIndexStore.Id(term, it) }
        } else {
            step { store.documents(if (keepOtherTerms) term else null) }
        }
        present.filter { it.term != term || it.id !in wanted }.groupBy({ it.term }, { it.id }).forEach { (owner, ids) ->
            step { store.remove(owner, ids) }
            if (owner == term) stored.entries.keys.removeAll(ids.toSet())
        }
        stored.swept = true
        return complete
    }

    /** Cancellation takes effect between steps. A write already sent must finish before the next catalog's writes. */
    private suspend fun <T> step(block: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) {
            var result: Result<T>? = null
            try {
                withTimeout(STEP_TIMEOUT_MS) { result = Result.success(block()) }
            } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                error("AppSearch did not respond")
            }
            result!!.getOrThrow()
        }
    }

    private companion object {
        const val ATTEMPTS = 3
        const val RETRY_MS = 500L
        const val BATCH = 200
        const val STEP_TIMEOUT_MS = 60_000L
    }
}

/** Indexes the open catalog and answers searches once that exact catalog is fully written. */
class CourseIndexer internal constructor(
    private val local: CourseIndexWriter,
    private val system: CourseIndexWriter? = null,
) {
    /** [ready] is null while writing, false when the index could not be completed. */
    private data class Run(val catalog: CatalogIndex, val ready: Boolean?)

    private val run = MutableStateFlow<Run?>(null)

    /** Call before showing [catalog], so a search never reads documents from the previous one. */
    fun begin(catalog: CatalogIndex) {
        run.value = Run(catalog, null)
    }

    suspend fun index(catalog: CatalogIndex): Boolean {
        val ready = local.publish(catalog)
        run.update { if (it?.catalog === catalog) Run(catalog, ready) else it }
        // Published after the local index so a slow system service never delays a search.
        system?.publish(catalog)
        return ready
    }

    /** Waits for [catalog] to be indexed. Null means the index could not be used, which is not the same as no hits. */
    suspend fun search(catalog: CatalogIndex, query: String): List<CourseAppSearch.Hit>? {
        val text = CourseAppSearch.queryText(query, catalog.subjectsByCode.keys)
        if (text.isEmpty() || SearchEngine.isCourseCode(query, catalog)) return emptyList()
        val settled = run.first { it?.catalog !== catalog || it.ready != null }
        if (settled?.catalog !== catalog || settled.ready != true) return null
        val matches = try {
            withTimeout(SEARCH_TIMEOUT_MS) { local.store.search(catalog.term.code, text) }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            return null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return null
        }
        val codes = SearchEngine.courseCodesIn(query, catalog)
        return matches
            .sortedWith(compareByDescending<CourseIndexStore.Match> { it.score }.thenBy { it.key })
            .mapNotNull { catalog.course(it.key) }
            .filter { course -> codes.all { it.isIn(course) } }
            .map { CourseAppSearch.Hit(it.subject, it.number, it.title) }
    }

    private companion object {
        const val SEARCH_TIMEOUT_MS = 15_000L
    }
}
