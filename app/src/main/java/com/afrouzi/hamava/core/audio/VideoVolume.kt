/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * The stream the dub plays on. This is the only place to change if a phone needs another one;
 * see StreamLab in the debug sources.
 */
object DubStream {
    const val USAGE = AudioAttributes.USAGE_ALARM
    const val STREAM = AudioManager.STREAM_ALARM
}

/** The app-wide [VideoVolumeController], fed with volume keys and output changes. */
class VideoVolume private constructor(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Volatile
    private var listener: Listener? = null

    private val controller = VideoVolumeController(
        volumes = AndroidVolumes(),
        store = PrefsStore(context),
        onDubGain = { gain ->
            dubGain = gain
            listener?.onDubGain(gain)
        }
    )

    @Volatile
    private var dubGain = 1f

    interface Listener {
        fun onDubGain(gain: Float)

        /** The alarm stream may also use the speaker, so the dub is tied to the media output. */
        fun onOutputChanged(device: AudioDeviceInfo?)
    }

    /** False on devices with a fixed volume, such as some TVs and cars. */
    val isSupported: Boolean get() = !audioManager.isVolumeFixed

    init {
        val handler = Handler(Looper.getMainLooper())
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = guarded { controller.sync() }
            },
            IntentFilter(VOLUME_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        audioManager.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onDevices()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onDevices()
        }, handler)
        // A session that ended in a crash is undone here, when the process starts again.
        guarded { controller.sync() }
    }

    private fun onDevices() {
        guarded { controller.sync() }
        listener?.onOutputChanged(mediaOutput())
    }

    fun engage(videoRatio: Float, listener: Listener) {
        this.listener = listener
        guarded { controller.engage(videoRatio) }
        listener.onDubGain(dubGain)
        listener.onOutputChanged(mediaOutput())
    }

    fun setRatio(videoRatio: Float) = guarded { controller.setRatio(videoRatio) }

    fun release() {
        listener = null
        guarded { controller.release() }
    }

    /** Do-not-disturb rules can refuse a volume change; dubbing goes on without it. */
    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (e: RuntimeException) {
            Log.w("HamAva", "Volume change refused: ${e.message}")
        }
    }

    private fun mediaOutput(): AudioDeviceInfo? {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // During playback capture the submix can be listed too.
            return audioManager.getAudioDevicesForAttributes(MEDIA)
                .firstOrNull { it.type in OUTPUT_PRIORITY }
                ?.let { current -> outputs.firstOrNull { it.id == current.id } }
        }
        return OUTPUT_PRIORITY.firstNotNullOfOrNull { type -> outputs.firstOrNull { it.type == type } }
    }

    private inner class AndroidVolumes : SystemVolumes {
        override val outputId: String
            get() = mediaOutput()?.let { "${it.type}" } ?: "unknown"
        override val mediaMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        override val dubMax = audioManager.getStreamMaxVolume(DubStream.STREAM)
        override var media: Int
            get() = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            set(value) = audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
        override var dub: Int
            get() = audioManager.getStreamVolume(DubStream.STREAM)
            set(value) = audioManager.setStreamVolume(DubStream.STREAM, value, 0)

        override fun mediaDb(index: Int) = db(AudioManager.STREAM_MUSIC, index, mediaMax)
        override fun dubDb(index: Int) = db(DubStream.STREAM, index, dubMax)

        private fun db(stream: Int, index: Int, max: Int): Float {
            val type = mediaOutput()?.type ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            val db = runCatching { audioManager.getStreamVolumeDb(stream, index, type) }.getOrNull()
            // A typical curve, for outputs whose real one is not available.
            return if (db == null || db.isNaN()) (index.toFloat() / max - 1f) * 50f else db.coerceAtLeast(-120f)
        }
    }

    private class PrefsStore(context: Context) : VolumeStore {
        private val prefs = context.getSharedPreferences("hamava_volume_restore", Context.MODE_PRIVATE)

        override fun load(): Map<String, VolumeEntry> = prefs.all.mapNotNull { (id, value) ->
            val numbers = (value as? String)?.split(',')?.mapNotNull(String::toIntOrNull)
            if (numbers?.size == 4) id to VolumeEntry(numbers[0], numbers[1], numbers[2], numbers[3]) else null
        }.toMap()

        /** Synchronous on purpose: it has to be on disk before the volume moves. */
        @SuppressLint("ApplySharedPref")
        override fun save(entries: Map<String, VolumeEntry>) {
            prefs.edit().clear().apply {
                entries.forEach { (id, e) -> putString(id, "${e.userMedia},${e.setMedia},${e.userDub},${e.setDub}") }
            }.commit()
        }
    }

    companion object {
        /** Not in the public SDK, but sent by every Android version. */
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"

        private val MEDIA = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()

        private val OUTPUT_PRIORITY = listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        )

        @Volatile
        private var instance: VideoVolume? = null

        fun get(context: Context): VideoVolume = instance ?: synchronized(this) {
            instance ?: VideoVolume(context.applicationContext).also { instance = it }
        }
    }
}
