// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.search

import android.content.Context
import androidx.appsearch.app.AppSearchSchema
import androidx.appsearch.app.AppSearchSession
import androidx.appsearch.app.GenericDocument
import androidx.appsearch.app.PutDocumentsRequest
import androidx.appsearch.app.RemoveByDocumentIdRequest
import androidx.appsearch.app.SearchSpec
import androidx.appsearch.app.SetSchemaRequest
import androidx.appsearch.localstorage.LocalStorage
import androidx.appsearch.platformstorage.PlatformStorage
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseKey
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device course index. In-app search still uses [SearchEngine]. This index is consulted only
 * when that search returns nothing, and it is also published to the system AppSearch service
 * when the device has one. [CourseIndexer] decides what to write and when a search may read it.
 */
object CourseAppSearch {
    data class Hit(val subject: String, val number: String, val title: String) {
        val code: String get() = "$subject $number"
    }

    private const val DATABASE = "termorganize-courses"
    private const val SCHEMA = "Course"
    private const val PAGE = 200

    private var localWriter: CourseIndexWriter? = null
    private var systemWriter: CourseIndexWriter? = null

    /** Every model in the process shares the two writers, so their writes stay in order. */
    @Synchronized
    fun indexer(context: Context): CourseIndexer {
        val app = context.applicationContext
        val local = localWriter ?: CourseIndexWriter(
            SessionStore { LocalStorage.createSearchSessionAsync(LocalStorage.SearchContext.Builder(app, DATABASE).build()) },
            keepOtherTerms = true,
        ).also { localWriter = it }
        val system = if (android.os.Build.VERSION.SDK_INT < 31) null else systemWriter ?: CourseIndexWriter(
            SessionStore { PlatformStorage.createSearchSessionAsync(PlatformStorage.SearchContext.Builder(app, DATABASE).build()) },
            keepOtherTerms = false,
        ).also { systemWriter = it }
        return CourseIndexer(local, system)
    }

    internal fun documentId(key: CourseKey): String = "${key.subject}_${key.number}"

    internal fun document(termCode: String, course: Course, subjectName: String): GenericDocument {
        val keywords = listOf("${course.subject}${course.number}", course.subject, subjectName) +
            course.nupaths.flatMap { listOf(it.short, it.title) }
        return GenericDocument.Builder<GenericDocument.Builder<*>>(termCode, documentId(course.key), SCHEMA)
            .setPropertyString("code", course.code)
            .setPropertyString("title", course.title)
            .setPropertyString("subject", course.subject)
            .setPropertyString("number", course.number)
            .setPropertyString("description", course.description)
            .setPropertyString("keywords", *keywords.distinct().toTypedArray())
            .build()
    }

    internal fun queryText(query: String, subjectCodes: Set<String>): String {
        // AppSearch's plain tokenizer treats the ampersand in NUpath titles as punctuation.
        val normalized = SearchText.normalize(query.replace('&', ' '))
        return SearchText.expandAliases(normalized, subjectCodes)
    }

    internal fun schema(): AppSearchSchema = AppSearchSchema.Builder(SCHEMA)
        .addProperty(
            AppSearchSchema.StringPropertyConfig.Builder("keywords")
                .setCardinality(AppSearchSchema.PropertyConfig.CARDINALITY_REPEATED)
                .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_PREFIXES)
                .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_PLAIN)
                .build(),
        )
        .addProperty(
            AppSearchSchema.StringPropertyConfig.Builder("code")
                .setCardinality(AppSearchSchema.PropertyConfig.CARDINALITY_OPTIONAL)
                .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_PREFIXES)
                .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_PLAIN)
                .build(),
        )
        .addProperty(
            AppSearchSchema.StringPropertyConfig.Builder("title")
                .setCardinality(AppSearchSchema.PropertyConfig.CARDINALITY_OPTIONAL)
                .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_PREFIXES)
                .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_PLAIN)
                .build(),
        )
        .addProperty(
            AppSearchSchema.StringPropertyConfig.Builder("subject")
                .setCardinality(AppSearchSchema.PropertyConfig.CARDINALITY_OPTIONAL)
                .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_NONE)
                .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_NONE)
                .build(),
        )
        .addProperty(
            AppSearchSchema.StringPropertyConfig.Builder("number")
                .setCardinality(AppSearchSchema.PropertyConfig.CARDINALITY_OPTIONAL)
                .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_NONE)
                .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_NONE)
                .build(),
        )
        .addProperty(
            AppSearchSchema.StringPropertyConfig.Builder("description")
                .setCardinality(AppSearchSchema.PropertyConfig.CARDINALITY_OPTIONAL)
                .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_PREFIXES)
                .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_PLAIN)
                .build(),
        )
        .build()

    /** One AppSearch database, opened on first use. */
    private class SessionStore(private val open: () -> ListenableFuture<AppSearchSession>) : CourseIndexStore {
        @Volatile private var session: AppSearchSession? = null

        private suspend fun session(): AppSearchSession = session ?: open().await().also { session = it }

        override suspend fun prepare() {
            session().setSchemaAsync(
                SetSchemaRequest.Builder().addSchemas(schema()).setForceOverride(true).build(),
            ).await()
        }

        override suspend fun put(documents: List<GenericDocument>): Set<String> {
            val request = PutDocumentsRequest.Builder().addGenericDocuments(documents).build()
            return session().putAsync(request).await().failures.keys
        }

        override suspend fun documents(term: String?): List<CourseIndexStore.Id> {
            val spec = SearchSpec.Builder().addFilterSchemas(SCHEMA).setResultCountPerPage(PAGE)
                .addProjection(SCHEMA, emptyList())
            if (term != null) spec.addFilterNamespaces(term)
            return pages("", spec.build()) { document, _ -> CourseIndexStore.Id(document.namespace, document.id) }
        }

        override suspend fun remove(term: String, ids: Collection<String>) {
            ids.chunked(PAGE).forEach { batch ->
                session().removeAsync(RemoveByDocumentIdRequest.Builder(term).addIds(batch).build()).await()
            }
        }

        override suspend fun search(term: String, text: String): List<CourseIndexStore.Match> {
            val spec = SearchSpec.Builder()
                .addFilterSchemas(SCHEMA)
                .addFilterNamespaces(term)
                .setTermMatch(SearchSpec.TERM_MATCH_PREFIX)
                .setRankingStrategy(SearchSpec.RANKING_STRATEGY_RELEVANCE_SCORE)
                .addProjection(SCHEMA, listOf("subject", "number"))
                .setResultCountPerPage(PAGE)
                .build()
            return pages(text, spec) { document, score ->
                val key = CourseKey(document.getPropertyString("subject").orEmpty(), document.getPropertyString("number").orEmpty())
                CourseIndexStore.Match(key, score)
            }
        }

        override fun reset() {
            session?.close()
            session = null
        }

        /** Reads until AppSearch returns an empty page, which is how it marks the end. */
        private suspend fun <T> pages(text: String, spec: SearchSpec, read: (GenericDocument, Double) -> T): List<T> {
            val found = mutableListOf<T>()
            session().search(text, spec).use { results ->
                while (true) {
                    val page = results.nextPageAsync.await()
                    if (page.isEmpty()) return found
                    page.mapTo(found) { read(it.genericDocument, it.rankingSignal) }
                }
            }
        }
    }

    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addListener({
            try {
                continuation.resume(get())
            } catch (error: ExecutionException) {
                continuation.resumeWithException(error.cause ?: error)
            } catch (error: Throwable) {
                continuation.resumeWithException(error)
            }
        }, Runnable::run)
        continuation.invokeOnCancellation { cancel(false) }
    }
}
