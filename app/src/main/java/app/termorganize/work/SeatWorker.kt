// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.termorganize.R
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.appBannerProvider
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.data.AppDatabase
import app.termorganize.data.UserRow
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.degree.WatchItem
import app.termorganize.logic.watchlist.WatchlistComparison
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class SeatCheckWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    private val banner: BannerProvider,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params, appBannerProvider())

    override suspend fun doWork(): Result {
        val database = AppDatabase.create(applicationContext)
        return try {
            runSeatCheck(database, banner, ::notify)
        } finally {
            database.close()
        }
    }

    private fun notify(title: String, body: String) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val channelId = "seat-alerts"
        manager.createNotificationChannel(NotificationChannel(channelId, "Seat alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.drawable.ic_stat_schedule)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .build()
        manager.notify(title.hashCode(), notification)
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SeatCheckWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("seat-alerts", ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}

internal suspend fun runSeatCheck(
    database: AppDatabase,
    banner: BannerProvider,
    notify: (String, String) -> Unit,
): Result {
    val dao = database.userDao()
    suspend fun currentUser() = dao.get()?.let { UserJson.decode(it.json) }
        ?.takeIf { it.preferences.backgroundRefreshEnabled && it.watchlist.isNotEmpty() }

    val initial = currentUser() ?: return Result.success()
    val watches = initial.watchlist.associateBy { it.id }
    // Removing and re-adding the same CRN starts a new watch with its own baseline.
    fun stillWatched(item: WatchItem): Boolean {
        val original = watches[item.id] ?: return false
        return item.courseKey == original.courseKey && item.addedAt == original.addedAt
    }

    val live = mutableMapOf<String, MutableMap<CourseKey, List<CourseSection>>>()
    val client = banner.create()
    try {
        for ((term, key) in initial.watchlist.map { it.termCode to it.courseKey }.distinct()) {
            val current = currentUser() ?: return Result.success()
            if (current.watchlist.none { it.termCode == term && it.courseKey == key && stillWatched(it) }) continue
            val sections = try {
                client.refreshCourse(term, key, emptyList())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            if (sections.isNotEmpty()) live.getOrPut(term) { mutableMapOf() }[key] = sections
        }
    } finally {
        client.close()
    }

    // Keep network I/O outside the transaction. Serialize the final consent and membership
    // check, merge and notification with Settings writes, even from another Room connection.
    return database.withTransaction {
        val latest = currentUser() ?: return@withTransaction Result.success()
        val remaining = latest.watchlist.filter(::stillWatched)
        if (remaining.isEmpty()) return@withTransaction Result.success()
        if (live.isEmpty()) return@withTransaction Result.retry()
        val checked = remaining.filter { live[it.termCode]?.containsKey(it.courseKey) == true }
        if (checked.isEmpty()) return@withTransaction Result.success()
        val outcome = WatchlistComparison.compare(checked, live, System.currentTimeMillis())
        val updated = outcome.items.associateBy { it.id }
        val merged = latest.copy(watchlist = latest.watchlist.map { updated[it.id] ?: it })
        dao.upsert(UserRow(json = UserJson.encode(merged)))
        outcome.alerts.firstOrNull()?.let { notify(it.title, it.body) }
        Result.success()
    }
}
