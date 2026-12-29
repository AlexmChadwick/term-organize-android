// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.termorganize.R
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.appBannerProvider
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.data.AppDatabase
import app.termorganize.data.replaceIfUnchanged
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.watchlist.WatchlistComparison
import java.util.concurrent.TimeUnit

/** One background check. Its result is dropped if the saved document changes while Banner is answering. */
internal suspend fun checkWatchedSeats(context: Context, banner: BannerProvider): ListenableWorker.Result {
    val database = AppDatabase.create(context)
    try {
        val dao = database.userDao()
        val stored = dao.get() ?: return ListenableWorker.Result.success()
        val recovered = UserJson.recoverStored(stored.json)
        // After a partial recovery the refresh setting may be a guess, and saving would drop the unreadable part.
        if (recovered == null || !recovered.complete) return ListenableWorker.Result.success()
        val data = recovered.data
        if (!data.preferences.backgroundRefreshEnabled || data.watchlist.isEmpty()) return ListenableWorker.Result.success()
        val live = mutableMapOf<String, MutableMap<CourseKey, MutableList<CourseSection>>>()
        val client = banner.create()
        try {
            for (item in data.watchlist.distinctBy { it.termCode to it.courseKey }) {
                val sections = runCatching { client.refreshCourse(item.termCode, item.courseKey, emptyList()) }.getOrDefault(emptyList())
                if (sections.isEmpty()) continue
                val byCourse = live.getOrPut(item.termCode) { mutableMapOf() }
                byCourse.getOrPut(item.courseKey) { mutableListOf() }.addAll(sections)
            }
        } finally {
            client.close()
        }
        if (live.isEmpty()) return ListenableWorker.Result.retry()
        val outcome = WatchlistComparison.compare(data.watchlist, live, System.currentTimeMillis())
        val next = UserJson.encode(data.copy(watchlist = outcome.items))
        if (!dao.replaceIfUnchanged(stored.json, next)) return ListenableWorker.Result.retry()
        outcome.alerts.firstOrNull()?.let { notify(context, it.title, it.body) }
        return ListenableWorker.Result.success()
    } finally {
        database.close()
    }
}

private fun notify(context: Context, title: String, body: String) {
    val manager = context.getSystemService(NotificationManager::class.java)
    val channelId = "seat-alerts"
    manager.createNotificationChannel(NotificationChannel(channelId, "Seat alerts", NotificationManager.IMPORTANCE_DEFAULT))
    val notification = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_stat_schedule)
        .setContentTitle(title)
        .setContentText(body)
        .setAutoCancel(true)
        .build()
    manager.notify(title.hashCode(), notification)
}

class SeatCheckWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    private val banner: BannerProvider,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params, appBannerProvider())

    override suspend fun doWork(): Result = checkWatchedSeats(applicationContext, banner)

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SeatCheckWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("seat-alerts", ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
