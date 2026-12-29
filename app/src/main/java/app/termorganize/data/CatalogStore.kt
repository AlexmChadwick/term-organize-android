// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import app.termorganize.core.model.AppJson
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.IOException

/**
 * Catalogs downloaded from Banner, plus the last term list. A bundled snapshot is used when it
 * is newer than the download, or when the download is missing or unreadable.
 *
 * Startup opens [defaultTermCode], the newest snapshot in [bundledTermCodes]. A download of
 * some other term does not change that: the app does not store the last term the picker used.
 */
class CatalogStore(
    private val directory: File,
    private val bundled: (String) -> TermCatalog? = { null },
) {
    fun load(code: String): TermCatalog? {
        val downloaded = readCache(File(directory, fileName(code))) {
            AppJson.catalog.decodeFromString(TermCatalog.serializer(), it).takeIf { catalog -> catalog.term.code == code && isUsable(catalog) }
        }
        val snapshot = snapshot(code)
        return listOfNotNull(downloaded, snapshot)
            .maxWithOrNull(compareBy({ freshness(it).first }, { freshness(it).second }))
            ?.withInstitutionalInstructorEmails()
    }

    fun save(catalog: TermCatalog) {
        val file = File(directory, fileName(catalog.term.code))
        writeCache(file, AppJson.catalog.encodeToString(TermCatalog.serializer(), catalog.withInstitutionalInstructorEmails()))
    }

    fun localCodes(): List<String> {
        val downloaded = directory.listFiles().orEmpty().filter { it.isFile }.mapNotNull { termCode(it.name) }
        return (downloaded + presentBundledCodes()).distinct().sortedDescending()
    }

    /**
     * Term a fresh install opens: the newest bundled snapshot [bundled] can read.
     * Newer downloads of other terms stay on disk and in the picker, and do not take this slot.
     */
    fun defaultTermCode(): String? =
        bundledTermCodes.sortedDescending().firstOrNull { present(it) }

    fun saveRemoteTerms(terms: List<Term>) {
        writeCache(File(directory, TERMS), AppJson.catalog.encodeToString(ListSerializer(Term.serializer()), terms))
    }

    fun loadRemoteTerms(): List<Term> = readCache(File(directory, TERMS)) {
        AppJson.catalog.decodeFromString(ListSerializer(Term.serializer()), it)
    }.orEmpty()

    @Synchronized
    private fun writeCache(file: File, text: String) = replaceFile(file, text)

    @Synchronized
    private fun <T> readCache(file: File, decode: (String) -> T?): T? {
        if (!file.isFile) return null
        val text = try {
            file.readText()
        } catch (_: IOException) {
            return null
        }
        val value = try {
            decode(text)
        } catch (_: IllegalArgumentException) {
            null
        }
        if (value == null) file.delete()
        return value
    }

    /**
     * Lists missing from the file decode as empty, so a matching term alone does not make a download
     * complete. An unusable download must not outrank the bundled snapshot by its timestamp.
     */
    private fun isUsable(catalog: TermCatalog): Boolean {
        if (catalog.courses.isEmpty() || catalog.sections.isEmpty()) return false
        val courses = catalog.courses.mapTo(HashSet()) { it.key }
        val crns = HashSet<String>()
        return courses.none { it.subject.isBlank() || it.number.isBlank() } &&
            catalog.sections.all { it.crn.isNotBlank() && it.courseKey in courses && crns.add(it.crn) }
    }

    private fun freshness(catalog: TermCatalog): Pair<Double, Int> =
        catalog.sectionsUpdatedAt to catalog.courses.count { it.detailsLoaded }

    private fun presentBundledCodes(): List<String> = bundledTermCodes.filter { present(it) }

    private fun snapshot(code: String): TermCatalog? =
        runCatching { bundled(code) }.getOrNull()?.takeIf { it.term.code == code }

    private fun present(code: String): Boolean = snapshot(code) != null

    companion object {
        private const val TERMS = "remote-terms.json"

        /** Snapshots shipped as `assets/catalog/term-<code>.json.gz`. */
        val bundledTermCodes: List<String> = listOf("202710", "202730")

        fun fileName(code: String) = "term-$code.json"

        fun termCode(fileName: String): String? {
            val match = Regex("""term-(\d{6})\.json""").matchEntire(fileName) ?: return null
            return match.groupValues[1]
        }
    }
}
