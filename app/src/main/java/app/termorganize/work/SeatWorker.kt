// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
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
import app.termorganize.logic.degree.WatchItem
import app.termorganize.logic.degree.UserJson
import app.termorganize.logic.watchlist.WatchlistAlert
import app.termorganize.logic.watchlist.WatchlistComparison
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

internal suspend fun fetchWatchedCourses(
    items: List<WatchItem>,
    refresh: suspend (String, CourseKey) -> List<CourseSection>,
): Map<String, Map<CourseKey, List<CourseSection>>> {
    val live = mutableMapOf<String, MutableMap<CourseKey, List<CourseSection>>>()
    for ((term, key) in items.map { it.termCode to it.courseKey }.distinct()) {
        val sections = try {
            refresh(term, key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            continue
        }
        // A successful empty result confirms a missing CRN. A failed lookup tells us nothing.
        live.getOrPut(term) { mutableMapOf() }[key] = sections
    }
    return live
}

class SeatCheckWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    private val banner: BannerProvider,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params, appBannerProvider())

    override suspend fun doWork(): Result {
        val database = AppDatabase.create(applicationContext)
        try {
            val dao = database.userDao()
            val stored = dao.get() ?: return Result.success()
            val data = UserJson.decode(stored.json)
            if (!data.preferences.backgroundRefreshEnabled || data.watchlist.isEmpty()) return Result.success()
            val client = banner.create()
            val live = try {
                fetchWatchedCourses(data.watchlist) { term, key -> client.refreshCourse(term, key, emptyList()) }
            } finally {
                client.close()
            }
            if (live.isEmpty()) return Result.retry()
            val outcome = WatchlistComparison.compare(data.watchlist, live, System.currentTimeMillis(), partialTerms = true)
            val updated = UserJson.encode(data.copy(watchlist = outcome.items))
            // Do not restore a removed watch or overwrite edits made during the network requests.
            if (dao.replaceIfUnchanged(stored.json, updated) == 0) return Result.retry()
            outcome.alerts.forEach { notify(it) }
            return Result.success()
        } finally {
            database.close()
        }
    }

    private fun notify(alert: WatchlistAlert) {
        if (Build.VERSION.SDK_INT >= 33 &&
            applicationContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val channelId = "seat-alerts"
        manager.createNotificationChannel(NotificationChannel(channelId, "Seat alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.drawable.ic_stat_schedule)
            .setContentTitle(alert.title)
            .setContentText(alert.body)
            .setSubText(alert.termCode)
            .setAutoCancel(true)
            .build()
        manager.notify(alert.identifier, 0, notification)
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SeatCheckWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("seat-alerts", ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
