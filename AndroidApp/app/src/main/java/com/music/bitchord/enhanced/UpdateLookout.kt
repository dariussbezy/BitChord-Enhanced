/*
 * BitChord Enhanced: looks for a newer version twice a day, so that one is
 * known of without opening the app first.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.music.bitchord.MainActivity
import com.music.bitchord.R
import com.music.bitchord.data.AppUpdateChecker
import java.util.concurrent.TimeUnit

class UpdateLookout(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        if (AppUpdateChecker.check() == true) AppUpdateChecker.available.value?.let { tell(applicationContext, it.version) }
        // Asked again at the next turn, never sooner: this is worth no wakeups of its own.
        return Result.success()
    }

    companion object {
        private const val WORK = "update_lookout"
        private const val CHANNEL = "app_updates"
        private const val NOTICE = 7401
        private const val STORE = "bitchord_updates"
        private const val TOLD = "told_of"

        fun start(context: Context) {
            val work = PeriodicWorkRequestBuilder<UpdateLookout>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, work)
        }

        /** Once for each version, without a sound. */
        private fun tell(context: Context, version: String) {
            val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            if (store.getString(TOLD, null) == version) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.update_channel_notifications), NotificationManager.IMPORTANCE_LOW),
            )
            val open = PendingIntent.getActivity(
                context,
                NOTICE,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            manager.notify(
                NOTICE,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(context.getString(R.string.update_found, version))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
            store.edit().putString(TOLD, version).apply()
        }
    }
}
