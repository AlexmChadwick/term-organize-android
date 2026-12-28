// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.termorganize.TermOrganizeApp
import app.termorganize.core.banner.BannerProvider
import app.termorganize.core.banner.appBannerProvider
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CourseSection
import app.termorganize.logic.degree.WatchItem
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

/**
 * One background check. While Android would hide alerts it leaves every baseline alone, as the Swift app
 * does, so a seat that opens in the meantime still alerts once notifications are back on.
 */
internal suspend fun checkWatchedSeats(app: TermOrganizeApp, banner: BannerProvider): ListenableWorker.Result {
    val stored = app.users.load()
    val data = stored.data
    if (!data.preferences.backgroundRefreshEnabled || data.watchlist.isEmpty()) return ListenableWorker.Result.success()
    if (!SeatAlerts.canPost(app)) return ListenableWorker.Result.success()
    val client = banner.create()
    val live = try {
        fetchWatchedCourses(data.watchlist) { term, key -> client.refreshCourse(term, key, emptyList()) }
    } finally {
        client.close()
    }
    if (live.isEmpty()) return ListenableWorker.Result.retry()
    // Notifications can be turned off during the requests.
    if (!SeatAlerts.canPost(app)) return ListenableWorker.Result.success()
    val outcome = WatchlistComparison.compare(data.watchlist, live, System.currentTimeMillis(), partialTerms = true)
    // Do not restore a removed watch or overwrite edits made during the network requests.
    if (!app.users.replaceIfUnchanged(stored, data.copy(watchlist = outcome.items))) return ListenableWorker.Result.retry()
    for (alert in outcome.alerts) {
        val item = data.watchlist.first { it.termCode == alert.termCode && it.crn == alert.crn }
        app.users.whileWatching(item) { SeatAlerts.post(app, alert) }
    }
    return ListenableWorker.Result.success()
}

class SeatCheckWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    private val banner: BannerProvider,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params, appBannerProvider())

    override suspend fun doWork(): Result = checkWatchedSeats(applicationContext as TermOrganizeApp, banner)

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SeatCheckWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("seat-alerts", ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
