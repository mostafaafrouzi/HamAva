/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import android.content.Context
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.afrouzi.hamava.core.gemini.AndroidNetworkMonitor
import com.afrouzi.hamava.core.gemini.GeminiLiveSession
import com.afrouzi.hamava.core.gemini.LiveFailure
import com.afrouzi.hamava.core.media.BlockedSourceDetector
import com.afrouzi.hamava.core.media.CutDetector
import com.afrouzi.hamava.core.media.MediaWatcher
import com.afrouzi.hamava.core.subtitle.SubtitleAssembler
import com.afrouzi.hamava.core.utils.AudioUtils
import com.afrouzi.hamava.data.model.AudioSourceType
import com.afrouzi.hamava.data.model.DubError
import com.afrouzi.hamava.data.model.DubNotice
import com.afrouzi.hamava.data.model.DubSettings
import com.afrouzi.hamava.data.model.DubStatus
import com.afrouzi.hamava.data.model.GeminiConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** Connects audio capture, the translation session and playback for one dubbing session. */
class AudioPipeline(
    private val settings: DubSettings,
    private val mediaProjection: MediaProjection?,
    private val context: Context
) {
    private val _status = MutableStateFlow(DubStatus.IDLE)
    val status: StateFlow<DubStatus> = _status.asStateFlow()

    private val _latency = MutableStateFlow(0L)
    val latency: StateFlow<Long> = _latency.asStateFlow()

    private val _inputRms = MutableStateFlow(0f)
    val inputRms: StateFlow<Float> = _inputRms.asStateFlow()

    private val _outputRms = MutableStateFlow(0f)
    val outputRms: StateFlow<Float> = _outputRms.asStateFlow()

    private val _subtitle = MutableStateFlow("")
    val subtitle: StateFlow<String> = _subtitle.asStateFlow()

    private val _error = MutableStateFlow<DubError?>(null)
    val error: StateFlow<DubError?> = _error.asStateFlow()

    private val _notice = MutableStateFlow<DubNotice?>(null)
    /** A problem the user can solve while the session goes on. */
    val notice: StateFlow<DubNotice?> = _notice.asStateFlow()

    private var session: GeminiLiveSession? = null
    private var micCapture: AudioCapture? = null
    private var systemCapture: SystemAudioCapture? = null
    private var player: AudioPlayer? = null

    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)

    /** Without a translation the user should at least hear the video again. */
    private val handler = Handler(Looper.getMainLooper())
    private val endDubbingOnOutage = Runnable { player?.endDubbing() }

    private val silenceGate = SilenceGate()
    private val latencyMeter = LatencyMeter()
    private val subtitles = SubtitleAssembler()

    private val mediaWatcher = MediaWatcher(context) { resync("player position") }
    private var cutDetector: CutDetector? = null
    private val blockedDetector = BlockedSourceDetector()

    @Volatile
    private var epoch = 0

    @Volatile
    private var lastResyncAt = 0L

    @Volatile
    private var heardSignal = false

    @Volatile
    private var isConnected = false

    private val watchSource = object : Runnable {
        override fun run() {
            mediaWatcher.startIfAllowed()
            checkBlockedSource()
            handler.postDelayed(this, SOURCE_CHECK_MS)
        }
    }

    @Volatile
    private var lastVoiceOutAt = 0L

    fun start(): Boolean {
        if (!isRunning.compareAndSet(false, true)) return true
        Log.d(TAG, "Pipeline starting: source=${settings.audioSource}, target=${settings.targetLanguage.code}")

        if (settings.apiKey.isBlank() && settings.fallbackApiKeys.none { it.isNotBlank() }) {
            return failStart(DubError.ApiKeyMissing)
        }

        val newPlayer = AudioPlayer(
            context = context,
            videoVolume = VideoVolume.get(context)
                .takeIf { settings.audioSource == AudioSourceType.SYSTEM && it.isSupported },
            onOutputRmsCalculated = ::onOutput,
            onError = { Log.e(TAG, "AudioPlayer error: $it") }
        )
        player = newPlayer
        if (!newPlayer.start()) return failStart(DubError.AudioTrackError("Playback initialization failed"))
        newPlayer.setVolume(settings.dubVolumeRatio)
        newPlayer.setOriginalAudioVolume(settings.originalAudioVolume)

        if (!startCapture()) return false

        session = GeminiLiveSession(
            settings = settings,
            listener = SessionListener(),
            networkMonitor = AndroidNetworkMonitor(context)
        ).also { it.connect() }
        return true
    }

    private fun startCapture(): Boolean {
        if (settings.audioSource == AudioSourceType.SYSTEM) {
            val projection = mediaProjection
                ?: return failStart(DubError.MediaProjectionError("MediaProjection is required for system audio"))
            val capture = SystemAudioCapture(
                mediaProjection = projection,
                context = context,
                onAudioChunkCaptured = ::onCaptured,
                onSlice = ::onSourceSlice,
                onError = { Log.e(TAG, "System capture error: $it") }
            )
            systemCapture = capture
            handler.post(watchSource)
            return capture.start() ||
                failStart(DubError.AudioRecordError("System audio capture failed to start"))
        }
        val capture = AudioCapture(
            enableAec = settings.enableAec,
            onAudioChunkCaptured = ::onCaptured,
            onError = { Log.e(TAG, "Microphone error: $it") }
        )
        micCapture = capture
        return capture.start() || failStart(DubError.AudioRecordError("Microphone capture failed to start"))
    }

    private fun failStart(error: DubError): Boolean {
        Log.e(TAG, "Pipeline could not start: ${error.getUserMessage(false)}")
        stop()
        _error.value = error
        _status.value = DubStatus.ERROR
        return false
    }

    private fun onCaptured(chunk: ByteArray, length: Int, rms: Float) {
        if (!isRunning.get() || isPaused.get()) return
        val now = SystemClock.elapsedRealtime()
        val isVoice = silenceGate.isVoice(rms)
        _inputRms.value = rms
        latencyMeter.onInput(isVoice, now - GeminiConstants.CHUNK_MS)
        if (now - lastVoiceOutAt > SPEAKING_HOLD_MS) {
            _status.compareAndSet(DubStatus.ACTIVE_SPEAKING, DubStatus.ACTIVE_LISTENING)
        }
        if (settings.silenceSuppression && !silenceGate.shouldSend(rms, now)) return
        session?.sendAudio(if (length == chunk.size) chunk else chunk.copyOf(length), isVoice)
    }

    /** The model streams silence between sentences, so only audible output counts as speaking. */
    private fun onOutput(rms: Float) {
        _outputRms.value = rms
        val isVoice = rms >= OUTPUT_VOICE_RMS
        val now = SystemClock.elapsedRealtime()
        if (isVoice) {
            player?.let { latencyMeter.totalMs(it.playoutDelayMs(), now) }?.let { _latency.value = it / 100 * 100 }
            lastVoiceOutAt = now
            _status.compareAndSet(DubStatus.ACTIVE_LISTENING, DubStatus.ACTIVE_SPEAKING)
        }
    }

    /**
     * Starts afresh because the video is somewhere else now. Everything about the old scene stops
     * at once, and replies that still arrive for it are recognised by their epoch and dropped.
     */
    @Synchronized
    fun resync(reason: String) {
        val session = session ?: return
        if (!isRunning.get() || isPaused.get() || _status.value == DubStatus.ERROR) return
        lastResyncAt = SystemClock.elapsedRealtime()
        epoch = session.resync()
        player?.startEpoch(epoch)
        synchronized(subtitles) {
            subtitles.clear()
            _subtitle.value = ""
        }
        latencyMeter.reset()
        _latency.value = 0
        Log.d(TAG, "Resync #$epoch: $reason, took ${SystemClock.elapsedRealtime() - lastResyncAt} ms")
    }

    /** Runs on the capture thread for every 20 ms of raw sound. */
    private fun onSourceSlice(pcm: ByteArray, sampleRate: Int, channels: Int) {
        if (pcm.any { it.toInt() != 0 }) {
            heardSignal = true
            if (_notice.value != null) handler.post(::checkBlockedSource)
        }
        if (!isRunning.get() || isPaused.get()) return
        val now = SystemClock.elapsedRealtime()
        val detector = cutDetector ?: CutDetector(sampleRate, channels).also { cutDetector = it }
        val event = detector.onSlice(pcm, pcm.size, now) ?: return
        // The player itself is the better witness, and a seek must not count twice.
        val isKnown = mediaWatcher.isFollowing || now - lastResyncAt < SAME_JUMP_MS
        when {
            event == CutDetector.Event.HOLD && !isKnown -> player?.setHeld(true)
            event == CutDetector.Event.JUMP && !isKnown -> resync("gap in the sound")
            else -> player?.setHeld(false)
        }
    }

    private fun checkBlockedSource() {
        if (!isRunning.get()) return
        val signal = heardSignal
        heardSignal = false
        val isBlocked = !isPaused.get() && blockedDetector.isBlocked(
            hasSignal = signal,
            appIsPlaying = mediaWatcher.isAnyAppPlaying(),
            nowMs = SystemClock.elapsedRealtime()
        )
        if (isBlocked == (_notice.value != null)) return
        Log.d(TAG, "Source blocked: $isBlocked")
        _notice.value = if (isBlocked) DubNotice.NoSourceSound(mediaWatcher.playingAppName()) else null
        // There is nothing to dub, so the user should at least hear the original.
        if (isBlocked) player?.endDubbing() else if (isConnected) player?.beginDubbing()
    }

    private inner class SessionListener : GeminiLiveSession.Listener {
        override fun onConnecting() {
            isConnected = false
            latencyMeter.reset()
            setStatusUnlessPaused(DubStatus.CONNECTING)
            // Repeated attempts must not postpone it, and a quick reconnect should not be heard.
            if (!handler.hasCallbacks(endDubbingOnOutage)) {
                handler.postDelayed(endDubbingOnOutage, OUTAGE_GRACE_MS)
            }
        }

        override fun onReady() {
            isConnected = true
            handler.removeCallbacks(endDubbingOnOutage)
            if (isRunning.get() && _notice.value == null) player?.beginDubbing()
            setStatusUnlessPaused(DubStatus.ACTIVE_LISTENING)
        }

        override fun onAudio(pcm24k: ByteArray, epoch: Int) {
            val player = player ?: return
            if (isPaused.get() || epoch != this@AudioPipeline.epoch) return
            val bytesPerMs = GeminiConstants.SAMPLE_RATE_OUT * 2 / 1_000
            val frameBytes = bytesPerMs * JitterBuffer.FRAME_MS
            val voiceAt = (0..pcm24k.size - frameBytes step frameBytes).filter { start ->
                val frame = pcm24k.copyOfRange(start, start + frameBytes)
                AudioUtils.calculateRms(frame, frameBytes) >= OUTPUT_VOICE_RMS
            }.map { it / bytesPerMs }
            latencyMeter.onReply(pcm24k.size / bytesPerMs, voiceAt, SystemClock.elapsedRealtime())
            player.playChunk(pcm24k, epoch)
        }

        override fun onText(text: String, epoch: Int) {
            if (isPaused.get()) return
            synchronized(subtitles) {
                if (epoch != this@AudioPipeline.epoch) return
                _subtitle.value = subtitles.append(text, SystemClock.elapsedRealtime())
            }
        }

        override fun onInterrupted() {
            player?.flush()
        }

        override fun onFatal(failure: LiveFailure) {
            player?.endDubbing()
            _error.value = DubError.from(failure)
            _status.value = DubStatus.ERROR
        }
    }

    private fun setStatusUnlessPaused(status: DubStatus) {
        if (isRunning.get() && !isPaused.get()) _status.value = status
    }

    fun pause() {
        if (!isRunning.get() || !isPaused.compareAndSet(false, true)) return
        player?.pause()
        session?.suspendStreaming()
        _status.value = DubStatus.PAUSED
        _inputRms.value = 0f
        _outputRms.value = 0f
    }

    fun resume() {
        if (!isRunning.get() || !isPaused.compareAndSet(true, false)) return
        player?.resume()
        _status.value = DubStatus.CONNECTING
        session?.resumeStreaming()
    }

    fun setOriginalVolume(volume: Float) {
        player?.setOriginalAudioVolume(volume)
    }

    fun stop() {
        isRunning.set(false)
        isPaused.set(false)
        handler.removeCallbacks(endDubbingOnOutage)
        handler.removeCallbacks(watchSource)
        mediaWatcher.stop()
        micCapture?.stop()
        micCapture = null
        systemCapture?.stop()
        systemCapture = null
        session?.close()
        session = null
        player?.stop()
        player = null
        _status.value = DubStatus.IDLE
        _inputRms.value = 0f
        _outputRms.value = 0f
        _subtitle.value = ""
        _notice.value = null
    }

    private companion object {
        const val TAG = "HamAva"
        const val OUTPUT_VOICE_RMS = 0.005f
        const val SPEAKING_HOLD_MS = 900L
        const val OUTAGE_GRACE_MS = 5_000L
        const val SOURCE_CHECK_MS = 1_000L
        const val SAME_JUMP_MS = 1_500L
    }
}
