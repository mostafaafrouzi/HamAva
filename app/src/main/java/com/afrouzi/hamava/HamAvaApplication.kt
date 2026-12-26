/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.afrouzi.hamava.core.audio.VideoVolume
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class HamAvaApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        restoreVolumeAfterCrash()
    }

    /** Creating [VideoVolume] undoes a killed session; the handler covers a crash of this process. */
    private fun restoreVolumeAfterCrash() {
        val videoVolume = VideoVolume.get(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            videoVolume.release()
            previous?.uncaughtException(thread, error)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "hamava_live_dubbing_channel"
        const val NOTIFICATION_ID = 1001
    }
}
