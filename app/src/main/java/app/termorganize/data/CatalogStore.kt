// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import app.termorganize.core.model.AppJson
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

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
        val downloaded = read(File(directory, fileName(code)))
        val snapshot = runCatching { bundled(code) }.getOrNull()
        return listOfNotNull(downloaded, snapshot)
            .maxWithOrNull(compareBy({ freshness(it).first }, { freshness(it).second }))
            ?.withInstitutionalInstructorEmails()
    }

    fun save(catalog: TermCatalog) {
        synchronized(tempFileLock) {
            removeStaleTempFilesLocked(directory, once = true)
            directory.mkdirs()
            val file = File(directory, fileName(catalog.term.code))
            // Readers delete a file they cannot decode, so the final name only ever holds a whole catalog.
            val partial = File.createTempFile(file.name, ".tmp", directory)
            try {
                partial.writeText(AppJson.catalog.encodeToString(TermCatalog.serializer(), catalog.withInstitutionalInstructorEmails()))
                Files.move(partial.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                partial.delete()
            }
        }
    }

    /** Changes when the download for [code] does. Null when there is none. */
    fun downloadStamp(code: String): Any? = runCatching {
        val attributes = Files.readAttributes(File(directory, fileName(code)).toPath(), BasicFileAttributes::class.java)
        listOf(attributes.lastModifiedTime(), attributes.size(), attributes.fileKey())
    }.getOrNull()

    private fun downloadedCodes() = directory.listFiles().orEmpty().mapNotNull { termCode(it.name) }

    fun localCodes(): List<String> = (downloadedCodes() + presentBundledCodes()).distinct().sortedDescending()

    /** Search can defer checking that a bundle is readable until it needs that term. */
    fun candidateCodes(): List<String> = downloadedCodes() + bundledTermCodes

    /**
     * Term a fresh install opens: the newest bundled snapshot [bundled] can read.
     * Newer downloads of other terms stay on disk and in the picker, and do not take this slot.
     */
    fun defaultTermCode(): String? =
        bundledTermCodes.sortedDescending().firstOrNull { present(it) }

    fun saveRemoteTerms(terms: List<Term>) {
        directory.mkdirs()
        File(directory, TERMS).writeText(AppJson.catalog.encodeToString(ListSerializer(Term.serializer()), terms))
    }

    fun loadRemoteTerms(): List<Term> {
        val file = File(directory, TERMS)
        if (!file.isFile) return emptyList()
        return runCatching {
            AppJson.catalog.decodeFromString(ListSerializer(Term.serializer()), file.readText())
        }.getOrDefault(emptyList())
    }

    private fun read(file: File): TermCatalog? {
        if (!file.isFile) return null
        val catalog = runCatching { AppJson.catalog.decodeFromString(TermCatalog.serializer(), file.readText()) }.getOrNull()
        if (catalog == null) file.delete()
        return catalog
    }

    private fun freshness(catalog: TermCatalog): Pair<Double, Int> =
        catalog.sectionsUpdatedAt to catalog.courses.count { it.detailsLoaded }

    private fun presentBundledCodes(): List<String> = bundledTermCodes.filter { present(it) }

    private fun present(code: String): Boolean = runCatching { bundled(code) }.getOrNull() != null

    companion object {
        private const val TERMS = "remote-terms.json"
        private val STALE_TEMP_FILE = Regex("""term-\d{6}\.json.*\.tmp""")
        private val tempFileLock = Any()
        private val cleanedDirectories = HashSet<String>()

        /** Snapshots shipped as `assets/catalog/term-<code>.json.gz`. */
        val bundledTermCodes: List<String> = listOf("202710", "202730")

        fun fileName(code: String) = "term-$code.json"

        fun termCode(fileName: String): String? {
            val match = Regex("""term-(\d{6})\.json""").matchEntire(fileName) ?: return null
            return match.groupValues[1]
        }

        fun removeStaleTempFiles(directory: File) {
            synchronized(tempFileLock) {
                removeStaleTempFilesLocked(directory, once = false)
            }
        }

        internal fun removeStaleTempFilesOnce(directory: File) {
            synchronized(tempFileLock) {
                removeStaleTempFilesLocked(directory, once = true)
            }
        }

        private fun directoryKey(directory: File): String =
            runCatching { directory.canonicalPath }.getOrElse { directory.absolutePath }

        private fun removeStaleTempFilesLocked(directory: File, once: Boolean) {
            val key = directoryKey(directory)
            if (once && key in cleanedDirectories) return
            for (file in directory.listFiles().orEmpty()) {
                if (file.isFile && STALE_TEMP_FILE.matches(file.name)) {
                    runCatching { Files.deleteIfExists(file.toPath()) }
                }
            }
            cleanedDirectories.add(key)
        }
    }
}
