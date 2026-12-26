/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.SystemClock
import android.util.Log
import com.afrouzi.hamava.core.utils.AudioUtils
import com.afrouzi.hamava.data.model.GeminiConstants
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * @param videoVolume controls the video's real loudness while the dub plays on [DubStream].
 * Null when no video plays on this phone (microphone mode) or its volume is fixed; the dub then
 * uses the media stream and can only ask other apps to duck.
 */
class AudioPlayer(
    private val context: Context? = null,
    private val videoVolume: VideoVolume? = null,
    private val onOutputRmsCalculated: (Float) -> Unit,
    private val onError: (String) -> Unit
) {

    private var audioTrack: AudioTrack? = null
    private val isPlaying = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private var volumeRatio: Float = 1.0f
    private var matchGain: Float = 1.0f
    private var isDubbing = false

    private val audioManager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var isFocusHeld = false

    private val playbackScope = CoroutineScope(Dispatchers.IO + Job())
    private var playbackJob: Job? = null
    private val buffer = JitterBuffer(GeminiConstants.SAMPLE_RATE_OUT)

    /** Guards the track, so that nothing old can be written after a flush. */
    private val trackLock = Any()
    private var framesWritten = 0L
    private val timestamp = AudioTimestamp()

    @Volatile
    private var isHeld = false

    fun start(): Boolean {
        if (isPlaying.get()) return true

        val sampleRate = GeminiConstants.SAMPLE_RATE_OUT // 24kHz
        val channelConfig = AudioFormat.CHANNEL_OUT_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT

        val minBufferSize = AudioTrack.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        if (minBufferSize == AudioTrack.ERROR || minBufferSize == AudioTrack.ERROR_BAD_VALUE) {
            onError("Unsupported audio playback buffer configuration")
            return false
        }

        try {
            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(
                            if (videoVolume != null) DubStream.USAGE
                            else AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
                        )
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(audioFormat)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelConfig)
                        .build()
                )
                .setBufferSizeInBytes((minBufferSize * 2).coerceAtLeast(1920))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (audioTrack?.state != AudioTrack.STATE_INITIALIZED) {
                onError("Failed to initialize AudioTrack")
                return false
            }

            audioTrack?.play()
            isPlaying.set(true)
            isPaused.set(false)
            startPlaybackWorker()
            Log.d("HamAva", "AudioPlayer started with optimized low-latency buffer")
            return true
        } catch (e: Exception) {
            onError("AudioTrack exception: ${e.localizedMessage}")
            stop()
            return false
        }
    }

    private fun startPlaybackWorker() {
        playbackJob?.cancel()
        playbackJob = playbackScope.launch {
            var speed = 1f
            var frameCount = 0
            var loudest = 0f
            while (isPlaying.get()) {
                val frame = if (isPaused.get() || isHeld) null else buffer.poll(SystemClock.elapsedRealtime())
                if (frame == null) {
                    delay(IDLE_POLL_MS)
                    continue
                }
                val pcm = AudioUtils.applyGain(frame.pcm, frame.pcm.size, volumeRatio.coerceAtLeast(1f))
                try {
                    if (buffer.speed != speed) {
                        speed = buffer.speed
                        audioTrack?.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
                        Log.d("HamAva", "AudioPlayer: speed $speed, backlog ${buffer.backlogMs} ms")
                    }
                    writeWhenCurrent(frame, pcm)
                } catch (e: IllegalStateException) {
                    Log.w("HamAva", "AudioPlayer: ${e.message}")
                    delay(IDLE_POLL_MS)
                }
                loudest = maxOf(loudest, frame.rms)
                if (++frameCount % FRAMES_PER_REPORT == 0) {
                    onOutputRmsCalculated(loudest)
                    loudest = 0f
                }
            }
        }
    }

    /** Waits out a hold with the frame in hand, unless the scene it belongs to is over. */
    private suspend fun writeWhenCurrent(frame: JitterBuffer.Frame, pcm: ByteArray) {
        while (isPlaying.get() && !isPaused.get()) {
            synchronized(trackLock) {
                if (frame.epoch != buffer.epoch) return
                if (!isHeld) {
                    val written = audioTrack?.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING) ?: 0
                    if (written > 0) framesWritten += written / 2
                    return
                }
            }
            delay(IDLE_POLL_MS)
        }
    }

    /** How long a sample that arrives now will wait before it is heard. */
    fun playoutDelayMs(): Long = synchronized(trackLock) {
        val track = audioTrack ?: return 0
        val framesPerMs = GeminiConstants.SAMPLE_RATE_OUT / 1_000
        try {
            val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val queuedMs = (framesWritten - head).coerceIn(0, track.bufferSizeInFrames.toLong()) / framesPerMs
            // Mixer, codec and Bluetooth: what has left the track but is not audible yet.
            val outputMs = if (track.getTimestamp(timestamp)) {
                val sinceMs = (System.nanoTime() - timestamp.nanoTime) / 1_000_000
                ((head - timestamp.framePosition) / framesPerMs - sinceMs).coerceIn(0, MAX_OUTPUT_DELAY_MS)
            } else {
                0
            }
            buffer.backlogMs + queuedMs + outputMs
        } catch (e: IllegalStateException) {
            0
        }
    }

    /** Fades out and drops all sound of earlier epochs, including what the track already holds. */
    fun startEpoch(epoch: Int) {
        buffer.startEpoch(epoch)
        dropTrackAudio()
    }

    /** Stops the sound for a moment without losing it, while it is unclear whether the video jumped. */
    fun setHeld(held: Boolean) = synchronized(trackLock) {
        if (isHeld == held) return@synchronized
        isHeld = held
        if (isPaused.get()) return@synchronized
        try {
            if (held) audioTrack?.pause() else audioTrack?.play()
        } catch (e: IllegalStateException) {
            // The track is being torn down.
        }
    }

    private fun dropTrackAudio() = synchronized(trackLock) {
        isHeld = false
        try {
            audioTrack?.setVolume(0f)
            // The mixer ramps to the new volume, which avoids a click.
            SystemClock.sleep(FADE_MS)
            audioTrack?.pause()
            audioTrack?.flush()
            framesWritten = 0
            applyTrackVolume()
            if (isPlaying.get() && !isPaused.get()) audioTrack?.play()
        } catch (e: IllegalStateException) {
            // The track is being torn down.
        }
    }

    private var originalVolumeRatio: Float = 0.20f

    fun setOriginalAudioVolume(ratio: Float) {
        originalVolumeRatio = ratio.coerceIn(0f, 1f)
        if (!isDubbing) return
        if (videoVolume != null) videoVolume.setRatio(originalVolumeRatio) else applyDucking()
    }

    /** Lowers the video. Call it only while a translation is really coming. */
    @Synchronized
    fun beginDubbing() {
        if (!isPlaying.get() || isPaused.get()) return
        isDubbing = true
        if (videoVolume != null) videoVolume.engage(originalVolumeRatio, volumeListener) else applyDucking()
    }

    /** Gives the user their own volume back. */
    @Synchronized
    fun endDubbing() {
        if (!isDubbing) return
        isDubbing = false
        videoVolume?.release()
        abandonDuckingFocus()
    }

    private val volumeListener = object : VideoVolume.Listener {
        override fun onDubGain(gain: Float) {
            matchGain = gain
            applyTrackVolume()
        }

        override fun onOutputChanged(device: AudioDeviceInfo?) {
            try {
                audioTrack?.preferredDevice = device
            } catch (e: Exception) {
                // The track is being torn down.
            }
        }
    }

    private fun applyDucking() {
        // Never ask for exclusive focus: many players pause on it, which would end the dubbing.
        if (originalVolumeRatio >= 0.85f) abandonDuckingFocus() else requestDuckingFocus()
    }

    @Synchronized
    private fun requestDuckingFocus() {
        if (isFocusHeld) return
        val request = audioFocusRequest ?: AudioFocusRequest
            .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { change ->
                if (change != AudioManager.AUDIOFOCUS_GAIN) isFocusHeld = false
            }
            .build()
            .also { audioFocusRequest = it }
        isFocusHeld = audioManager?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    /** Always abandons, because a request that lost focus still waits in the system's stack. */
    @Synchronized
    private fun abandonDuckingFocus() {
        audioFocusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        audioFocusRequest = null
        isFocusHeld = false
    }

    fun playChunk(pcm24kBytes: ByteArray, epoch: Int) {
        if (!isPlaying.get() || isPaused.get() || audioTrack == null) return
        if (videoVolume == null && isDubbing && !isFocusHeld) applyDucking()
        buffer.offer(pcm24kBytes, epoch, SystemClock.elapsedRealtime())
    }

    /** Drops translated audio that has not been played yet. */
    fun flush() {
        buffer.clear()
        dropTrackAudio()
    }

    fun pause() {
        if (!isPlaying.get() || isPaused.get()) return
        Log.d("HamAva", "AudioPlayer: pause")
        isPaused.set(true)
        flush()
        endDubbing()
    }

    fun resume() {
        if (!isPlaying.get() || !isPaused.get()) return
        Log.d("HamAva", "AudioPlayer: resume")
        isPaused.set(false)
        try {
            audioTrack?.play()
        } catch (e: Exception) {
            // Ignore
        }
    }

    fun setVolume(volume: Float) {
        volumeRatio = volume.coerceIn(0f, 1.5f)
        applyTrackVolume()
    }

    /** Anything above 100% is amplified in the samples, because a track cannot exceed 1. */
    private fun applyTrackVolume() {
        try {
            audioTrack?.setVolume(volumeRatio.coerceAtMost(1f) * matchGain)
        } catch (e: Exception) {
            // Ignore
        }
    }

    fun stop() {
        isPlaying.set(false)
        isPaused.set(false)
        playbackJob?.cancel()
        playbackJob = null
        flush()
        endDubbing()
        synchronized(trackLock) {
            audioTrack?.release()
            audioTrack = null
        }
    }

    fun isPlaying(): Boolean = isPlaying.get()
    fun isPaused(): Boolean = isPaused.get()

    private companion object {
        const val IDLE_POLL_MS = 5L
        const val FADE_MS = 15L
        const val FRAMES_PER_REPORT = 5
        const val MAX_OUTPUT_DELAY_MS = 500L
    }
}
