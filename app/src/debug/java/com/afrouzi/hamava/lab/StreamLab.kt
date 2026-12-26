/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.lab

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.Visualizer
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Finds the audio usage whose volume does not follow the media volume on this phone.
 *
 * For every usage it mutes STREAM_MUSIC, plays a tone and measures it three ways:
 * - mic: what really leaves the speaker (needs a quiet room, no headphones)
 * - mix: the system output mix, which also works on an emulator
 * - cap: what playback capture receives, i.e. whether the dub would be translated again
 *
 * Only levels are kept, never recorded sound. Volumes are restored at the end.
 */
class StreamLab(
    private val context: Context,
    private val projection: MediaProjection?,
    private val log: (String) -> Unit
) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private class Candidate(val name: String, val usage: Int) {
        val attributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val stream: Int = attributes.volumeControlStream
    }

    private val candidates = listOf(
        Candidate("NAVIGATION", AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE),
        Candidate("ASSISTANT", AudioAttributes.USAGE_ASSISTANT),
        Candidate("ACCESSIBILITY", AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY),
        Candidate("ALARM", AudioAttributes.USAGE_ALARM),
        Candidate("NOTIFICATION", AudioAttributes.USAGE_NOTIFICATION),
        Candidate("VOICE_CALL", AudioAttributes.USAGE_VOICE_COMMUNICATION),
        Candidate("CALL_SIGNAL", AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING)
    )
    private val media = Candidate("MEDIA", AudioAttributes.USAGE_MEDIA)

    fun run() {
        val streams = (candidates + media).map { it.stream }.distinct()
        val saved = streams.associateWith { volume(it) }
        val mic = openMic()
        val capture = openCapture()
        val mix = runCatching {
            Visualizer(0).apply {
                scalingMode = Visualizer.SCALING_MODE_AS_PLAYED
                measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
                enabled = true
            }
        }.getOrNull()
        val meters = Meters(mic, capture, mix)
        try {
            header(mic != null, capture != null, mix != null)

            // Controls: without a clear on/off difference here the other rows mean nothing.
            setVolume(AudioManager.STREAM_MUSIC, 0.6f)
            val on = playTone(media, null, meters)
            log("CONTROL media at 60%   $on")
            setVolume(AudioManager.STREAM_MUSIC, 0f)
            val off = playTone(media, null, meters)
            log("CONTROL media at 0%    $off")
            log("music at 0 reads back as ${volume(AudioManager.STREAM_MUSIC)}")
            log("")

            val mediaRoute = on.device
            candidates.forEach { test(it, mediaRoute, meters) }
        } finally {
            listOf(mic, capture).forEach { record ->
                runCatching { record?.stop() }
                runCatching { record?.release() }
            }
            runCatching { mix?.release() }
            saved.forEach { (stream, index) ->
                if (index != null) runCatching { audio.setStreamVolume(stream, index, 0) }
            }
            val wrong = saved.filter { (stream, index) -> volume(stream) != index }
            log(if (wrong.isEmpty()) "volumes restored" else "NOT RESTORED: $wrong")
            log("DONE")
        }
    }

    private fun header(mic: Boolean, capture: Boolean, mix: Boolean) {
        log("HamAva stream lab 2")
        log("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.DISPLAY}")
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).joinToString { typeName(it) }
        log("outputs: $outputs")
        log("fixedVolume=${audio.isVolumeFixed} ringer=${audio.ringerMode} mode=${audio.mode}")
        log("meters: mic=$mic mix=$mix cap=$capture; levels in dB, tone / silence before it")
        log("")
    }

    private fun test(candidate: Candidate, mediaRoute: AudioDeviceInfo?, meters: Meters) {
        val stream = candidate.stream
        log("${candidate.name} stream=$stream range=${range(stream)}")

        setVolume(AudioManager.STREAM_MUSIC, 0.6f)
        val setError = if (stream == AudioManager.STREAM_MUSIC) null else setVolume(stream, 0.7f)
        val before = volume(stream)
        val musicBefore = volume(AudioManager.STREAM_MUSIC)
        setVolume(AudioManager.STREAM_MUSIC, 0f)
        val after = volume(stream)
        val follows = stream == AudioManager.STREAM_MUSIC || before != after
        log("  followsMedia=$follows (own volume $before -> $after, media $musicBefore -> ${volume(AudioManager.STREAM_MUSIC)})")
        if (setError != null) log("  cannot set volume: $setError")

        val default = playTone(candidate, null, meters)
        log("  default route   $default")
        // Some usages prefer the earpiece or the speaker even with headphones on.
        if (mediaRoute != null && default.device?.id != mediaRoute.id) log("  media's route   ${playTone(candidate, mediaRoute, meters)}")
        log("")
    }

    // region Volume

    private fun volume(stream: Int): Int? = runCatching { audio.getStreamVolume(stream) }.getOrNull()

    private fun range(stream: Int): String = runCatching {
        "${audio.getStreamMinVolume(stream)}..${audio.getStreamMaxVolume(stream)}"
    }.getOrDefault("?")

    /** Returns the reason when the system refuses, for example in do-not-disturb mode. */
    private fun setVolume(stream: Int, ratio: Float): String? = runCatching {
        val target = (audio.getStreamMaxVolume(stream) * ratio).roundToInt()
        audio.setStreamVolume(stream, target, 0)
        SystemClock.sleep(VOLUME_SETTLE_MS)
        val now = audio.getStreamVolume(stream)
        if (now == target) null else "asked $target, got $now"
    }.getOrElse { "${it.javaClass.simpleName}: ${it.message}" }

    // endregion

    // region Measuring

    private class Level(val tone: Float?, val noise: Float?) {
        override fun toString(): String =
            if (tone == null || noise == null) "n/a" else "%.0f/%.0f%s".format(
                java.util.Locale.US, tone, noise, if (tone > noise + AUDIBLE_DB && tone > FLOOR_DB) " HEARD" else " -"
            )
    }

    private class Result(val mic: Level, val mix: Level, val cap: Level, val device: AudioDeviceInfo?, val error: String?) {
        override fun toString(): String =
            error ?: "mic=$mic  mix=$mix  cap=$cap  out=${device?.let(::typeName) ?: "?"}"
    }

    private class Meters(val mic: AudioRecord?, val capture: AudioRecord?, val mix: Visualizer?)

    private fun playTone(candidate: Candidate, route: AudioDeviceInfo?, meters: Meters): Result {
        val quiet = measure(meters)
        val track = try {
            createTrack(candidate.attributes)
        } catch (e: Exception) {
            return Result(NONE, NONE, NONE, null, "track failed: ${e.message}")
        }
        return try {
            if (route != null && !track.setPreferredDevice(route)) {
                return Result(NONE, NONE, NONE, null, "preferred device refused")
            }
            track.play()
            SystemClock.sleep(TONE_SETTLE_MS)
            val device = track.routedDevice
            val loud = measure(meters)
            Result(
                Level(loud[0], quiet[0]), Level(loud[1], quiet[1]), Level(loud[2], quiet[2]), device, null
            )
        } finally {
            runCatching { track.stop() }
            track.release()
            SystemClock.sleep(AFTER_TONE_MS)
        }
    }

    /** Tone level at the mic, in the output mix and in the playback capture. */
    private fun measure(meters: Meters): List<Float?> {
        var mic: Float? = null
        val micReader = thread { mic = meters.mic?.let { toneLevel(it) } }
        val mix = meters.mix?.let { visualizer ->
            val peakRms = Visualizer.MeasurementPeakRms()
            if (visualizer.getMeasurementPeakRms(peakRms) == Visualizer.SUCCESS) peakRms.mRms / 100f else null
        }
        val capture = meters.capture?.let { toneLevel(it) }
        micReader.join()
        return listOf(mic, mix, capture)
    }

    /** Drops what was buffered earlier, then measures only the tone's frequency (Goertzel). */
    private fun toneLevel(record: AudioRecord): Float? {
        val samples = ShortArray(RATE * WINDOW_MS / 1000)
        while (record.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING) > 0) { /* discard */ }
        var filled = 0
        val deadline = SystemClock.elapsedRealtime() + READ_TIMEOUT_MS
        // Playback capture delivers nothing while no app plays, so this must not block.
        while (filled < samples.size && SystemClock.elapsedRealtime() < deadline) {
            val read = record.read(samples, filled, samples.size - filled, AudioRecord.READ_NON_BLOCKING)
            if (read < 0) return null
            filled += read
            if (read == 0) SystemClock.sleep(5)
        }
        if (filled < samples.size / 2) return SILENCE_DB
        val coefficient = 2 * cos(2 * PI * TONE_HZ / RATE)
        var s1 = 0.0
        var s2 = 0.0
        for (i in 0 until filled) {
            val s0 = samples[i] / 32768.0 + coefficient * s1 - s2
            s2 = s1
            s1 = s0
        }
        val power = (s1 * s1 + s2 * s2 - coefficient * s1 * s2) * 4 / (filled.toDouble() * filled)
        return (10 * log10(power.coerceAtLeast(1e-12))).toFloat()
    }

    private fun createTrack(attributes: AudioAttributes): AudioTrack {
        val pcm = ShortArray(RATE) { (sin(2 * PI * TONE_HZ * it / RATE) * 0.5 * Short.MAX_VALUE).toInt().toShort() }
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(pcm, 0, pcm.size)
        track.setLoopPoints(0, pcm.size, -1)
        return track
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? = runCatching {
        // Voice recognition input has no echo canceller, which would hide our own tone.
        AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, RATE * 2
        ).startOrRelease()
    }.getOrNull()

    /** The same usages that SystemAudioCapture listens to. */
    @SuppressLint("MissingPermission")
    private fun openCapture(): AudioRecord? = projection?.let {
        runCatching {
            AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(
                    AudioPlaybackCaptureConfiguration.Builder(it)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(RATE * 2)
                .build()
                .startOrRelease()
        }.getOrNull()
    }

    private fun AudioRecord.startOrRelease(): AudioRecord? {
        if (state == AudioRecord.STATE_INITIALIZED) {
            startRecording()
            if (recordingState == AudioRecord.RECORDSTATE_RECORDING) return this
        }
        release()
        return null
    }

    // endregion

    private companion object {
        const val RATE = 48_000
        const val TONE_HZ = 1_000
        const val WINDOW_MS = 400
        const val READ_TIMEOUT_MS = 1_200L
        const val TONE_SETTLE_MS = 500L
        const val AFTER_TONE_MS = 400L
        const val VOLUME_SETTLE_MS = 250L
        const val AUDIBLE_DB = 15f
        const val FLOOR_DB = -80f
        const val SILENCE_DB = -120f
        val NONE = Level(null, null)

        fun typeName(device: AudioDeviceInfo): String = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "speaker-safe"
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "usb"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bt-a2dp"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bt-sco"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "bt-le"
            AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "submix"
            else -> "type${device.type}"
        }
    }
}
