// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.CourseSection
import app.termorganize.data.UserDao
import app.termorganize.data.UserRow
import app.termorganize.data.UserStore
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.WatchItem
import app.termorganize.logic.watchlist.newWatchItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserStoreTest {
    private class MemoryDao(var row: UserRow?) : UserDao {
        override suspend fun get() = row
        override suspend fun upsert(row: UserRow) { this.row = row }
    }

    private val first = newWatchItem(CourseSection("12345", "CS", "3000"), "Course", "202710").copy(addedAt = 1)
    private val second = first.copy(termCode = "202730")
    private val dao = MemoryDao(UserRow(json = UserJson.encode(UserData(watchlist = listOf(first)))))
    private val removed = mutableListOf<WatchItem>()
    private val store = UserStore(dao) { removed += it }

    private fun saved() = UserJson.decode(dao.row!!.json)

    @Test fun staleEditRunsAgainOnTheLatestDocument() = runTest {
        val stale = store.load()
        store.edit(stale.version, stale.data.copy(watchlist = listOf(second))) { error("The basis is current") }
        assertEquals(listOf(first), removed)

        val block = { data: UserData -> data.copy(searchHistory = listOf("algorithms")) }
        store.edit(stale.version, block(stale.data), block)
        assertEquals(listOf(second), saved().watchlist)
        assertEquals(listOf("algorithms"), saved().searchHistory)
        assertEquals(saved(), store.document.value?.data)
    }

    @Test fun checkReadBeforeAnImportCannotReachTheRestoredWatch() = runTest {
        val before = store.load()
        val restored = UserData(watchlist = listOf(first.copy(lastSeatsRemaining = 0, lastCheckedAt = 5)))
        store.edit(before.version, restored) { restored }
        val check = before.data.copy(watchlist = listOf(first.copy(lastSeatsRemaining = 9, lastCheckedAt = 99)))
        assertFalse(store.replaceIfUnchanged(before, check))
        assertEquals(restored, saved())
        assertTrue(removed.isEmpty())
    }

    @Test fun alertsRunOnlyForTheSameWatchWhileChecksAreOn() = runTest {
        var posts = 0
        store.whileWatching(first) { posts++ }
        assertEquals(1, posts)
        store.whileWatching(second) { posts++ }
        store.whileWatching(first.copy(addedAt = 2)) { posts++ }
        val current = store.load()
        val off = current.data.copy(preferences = current.data.preferences.copy(backgroundRefreshEnabled = false))
        store.edit(current.version, off) { off }
        store.whileWatching(first) { posts++ }
        assertEquals(1, posts)
    }
}
