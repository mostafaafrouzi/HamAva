/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.lab

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.afrouzi.hamava.HamAvaApplication
import com.afrouzi.hamava.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.concurrent.thread

/** Android 14 hands out playback capture only to a running media projection service. */
class StreamLabService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, HamAvaApplication.CHANNEL_ID)
                .setContentTitle("آزمایش صدا")
                .setSmallIcon(R.drawable.ic_tile_mic)
                .setSilent(true)
                .build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        val projection = data?.let {
            runCatching {
                getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, it)
            }.getOrNull()
        }
        projection?.registerCallback(object : MediaProjection.Callback() {}, Handler(Looper.getMainLooper()))

        thread(name = "stream-lab") {
            runLab(this, projection)
            projection?.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_DATA = "projection_data"
        private const val NOTIFICATION_ID = 7301

        val report = MutableStateFlow("")
        val running = MutableStateFlow(false)

        fun runLab(context: android.content.Context, projection: MediaProjection?) {
            if (!running.compareAndSet(false, true)) return
            report.value = ""
            try {
                StreamLab(context, projection) { line ->
                    Log.i("HamAvaLab", line)
                    report.value += line + "\n"
                }.run()
            } catch (e: Exception) {
                Log.e("HamAvaLab", "Lab failed", e)
                report.value += "FAILED: $e\n"
            } finally {
                running.value = false
            }
        }
    }
}
