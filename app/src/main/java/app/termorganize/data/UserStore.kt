// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.data

import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.WatchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The only writer of the user document. Every activity's model and the seat worker share one instance,
 * so each edit applies to the latest document instead of a copy that may have gone stale.
 */
internal class UserStore(
    private val dao: UserDao,
    private val onWatchesRemoved: (List<WatchItem>) -> Unit = {},
) {
    data class Document(val version: Long, val data: UserData)

    private val lock = Mutex()
    private val _document = MutableStateFlow<Document?>(null)

    /** Null until the first [load] or [edit]. */
    val document: StateFlow<Document?> = _document

    suspend fun load(): Document = lock.withLock { current() }

    /**
     * Saves [result] when it was computed from version [basis]. Otherwise another writer got there first
     * and [block] runs again on the latest document. Returns the saved document.
     */
    suspend fun edit(basis: Long, result: UserData, block: (UserData) -> UserData): Document = lock.withLock {
        val current = current()
        write(current, if (current.version == basis) result else block(current.data))
    }

    /** Saves [updated] only if nothing changed since [original] was read. */
    suspend fun replaceIfUnchanged(original: Document, updated: UserData): Boolean = lock.withLock {
        val current = current()
        if (current.version != original.version) return@withLock false
        write(current, updated)
        true
    }

    /** Runs [action] only while [item] is still watched. No removal can commit until it returns. */
    suspend fun whileWatching(item: WatchItem, action: () -> Unit) = lock.withLock {
        val data = current().data
        if (data.preferences.backgroundRefreshEnabled && data.watchlist.any { it.sameWatch(item) }) action()
    }

    private suspend fun current(): Document = _document.value ?: withContext(Dispatchers.IO) {
        Document(0, dao.get()?.let { UserJson.decode(it.json) } ?: UserData())
    }.also { _document.value = it }

    private suspend fun write(current: Document, next: UserData): Document = withContext(NonCancellable) {
        withContext(Dispatchers.IO) { dao.upsert(UserRow(json = UserJson.encode(next))) }
        val saved = Document(current.version + 1, next)
        _document.value = saved
        val removed = current.data.watchlist.filter { old -> next.watchlist.none { it.sameWatch(old) } }
        if (removed.isNotEmpty()) onWatchesRemoved(removed)
        saved
    }

    /** A section removed and watched again is a new watch. */
    private fun WatchItem.sameWatch(other: WatchItem) = id == other.id && addedAt == other.addedAt
}
