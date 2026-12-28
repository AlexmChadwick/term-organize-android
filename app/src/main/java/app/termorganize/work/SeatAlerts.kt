// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import app.termorganize.MainActivity
import app.termorganize.R
import app.termorganize.logic.degree.WatchItem
import app.termorganize.logic.watchlist.WatchlistAlert

/** Posts and clears seat notifications, and says whether Android would show them. */
internal object SeatAlerts {
    const val CHANNEL = "seat-alerts"

    fun canPost(context: Context): Boolean = appAllowed(context) && !channelBlocked(context)

    fun post(context: Context, alert: WatchlistAlert) {
        if (!canPost(context)) return
        val manager = manager(context)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Seat alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_schedule)
            .setContentTitle(alert.title)
            .setContentText(alert.body)
            .setSubText(alert.termCode)
            .setContentIntent(openSection(context, alert))
            .setAutoCancel(true)
            .build()
        manager.notify(alert.identifier, 0, notification)
    }

    fun cancel(context: Context, items: List<WatchItem>) {
        val manager = manager(context)
        for (item in items) for (kind in WatchlistAlert.Kind.entries) {
            manager.cancel(WatchlistAlert.identifier(kind, item.termCode, item.crn), 0)
        }
    }

    /** The settings page for whichever switch is off. */
    fun settingsIntent(context: Context): Intent =
        Intent(if (appAllowed(context) && channelBlocked(context)) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)

    // The data URI holds the term and CRN, so each section keeps its own pending intent.
    private fun openSection(context: Context, alert: WatchlistAlert): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(Intent.ACTION_VIEW, Uri.parse(alert.url), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun appAllowed(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            manager(context).areNotificationsEnabled()

    private fun channelBlocked(context: Context): Boolean =
        manager(context).getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE

    private fun manager(context: Context): NotificationManager = context.getSystemService(NotificationManager::class.java)
}
