/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import android.util.Log
import com.afrouzi.hamava.data.model.DubSettings
import com.afrouzi.hamava.data.model.GeminiConstants
import com.google.gson.GsonBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.atomic.AtomicLong

/**
 * A self-healing Live API connection.
 *
 * All state changes run on one serial dispatcher. Every socket belongs to a generation, and events
 * from an older generation are ignored, so a dying socket can never disturb its replacement.
 *
 * An epoch is one continuous stretch of the video. It outlives reconnects and changes only when the
 * video jumps, so replies about the scene before the jump can be recognised and dropped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GeminiLiveSession(
    private val settings: DubSettings,
    private val listener: Listener,
    private val networkMonitor: NetworkMonitor? = null,
    private val endpoint: String = GeminiConstants.LIVE_API_WS_URL,
    private val timing: Timing = Timing()
) {
    interface Listener {
        fun onConnecting()
        fun onReady()
        /** [epoch] tells which scene the reply belongs to; see [resync]. */
        fun onAudio(pcm24k: ByteArray, epoch: Int)
        fun onText(text: String, epoch: Int)
        fun onInterrupted()
        /** The session gave up. Only a new session can continue. */
        fun onFatal(failure: LiveFailure)
    }

    data class Timing(
        val setupTimeoutMs: Long = 15_000,
        val stableAfterMs: Long = 30_000,
        /** Speech sent without any reply from the server before the connection counts as stuck. */
        val unansweredSpeechMs: Long = 10_000
    )

    private class Connection(val generation: Int, val socket: WebSocket)

    private val keys = (listOf(settings.apiKey) + settings.fallbackApiKeys)
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    private val models = (listOf(settings.model) + GeminiConstants.AVAILABLE_MODELS.map { it.first })
        .filter { it.isNotBlank() }.distinct()
    private val policy = ReconnectPolicy(keys.size, models.size)

    private val processor = AudioChunkProcessor(GsonBuilder().disableHtmlEscaping().create())
    private val client = LiveHttp.newClient(settings)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    // Confined to [scope].
    private var socket: WebSocket? = null
    private var timer: Job? = null
    private var openedNs = 0L

    @Volatile
    private var suspended = false

    @Volatile
    private var generation = 0

    @Volatile
    private var closed = false

    /** Set only while the server is ready for audio. */
    @Volatile
    private var ready: Connection? = null
    private val unansweredMs = AtomicLong()

    @Volatile
    private var epoch = 0
    private var lastResyncNs = System.nanoTime() - RAPID_RESYNC_MS * 1_000_000

    /** The newest audio captured while no connection is ready, so a scene keeps its first words. */
    private val pending = ArrayDeque<ByteArray>()

    fun connect() {
        scope.launch {
            if (keys.isEmpty()) {
                listener.onFatal(LiveFailure.KEY_INVALID)
                return@launch
            }
            networkMonitor?.start { onNetworkChanged() }
            open()
        }
    }

    /** Sends 16 kHz mono PCM. While the connection is not ready, only the newest audio is kept. */
    fun sendAudio(pcm16k: ByteArray, isVoice: Boolean) {
        val connection = synchronized(pending) {
            ready ?: run {
                if (closed || suspended) return
                pending += pcm16k
                if (pending.size > MAX_PENDING_CHUNKS) pending.removeFirst()
                return
            }
        }
        // Stale audio is worse than missing audio on a link that cannot keep up.
        if (connection.socket.queueSize() > MAX_QUEUED_BYTES) return
        connection.socket.send(processor.buildRealtimeInputJson(pcm16k, pcm16k.size))
        if (isVoice) {
            val chunkMs = pcm16k.size * 1_000L / (GeminiConstants.SAMPLE_RATE_IN * 2)
            if (unansweredMs.addAndGet(chunkMs) >= timing.unansweredSpeechMs) {
                unansweredMs.set(0)
                fail(connection.generation, LiveFailure.NETWORK, "no reply to speech")
            }
        }
    }

    /**
     * Forgets everything sent so far, because the video jumped. The model cannot be told to drop
     * what it is translating, so it gets a new connection. Returns the new epoch at once.
     */
    fun resync(): Int {
        val rapid: Boolean
        val current = synchronized(pending) {
            ready = null
            pending.clear()
            val now = System.nanoTime()
            rapid = now - lastResyncNs < RAPID_RESYNC_MS * 1_000_000
            lastResyncNs = now
            ++epoch
        }
        scope.launch {
            if (closed || suspended || current != epoch) return@launch
            if (!rapid) {
                open()
                return@launch
            }
            // While the user drags the seek bar, only the last position is worth a connection.
            dropSocket()
            listener.onConnecting()
            timer = scope.launch {
                delay(SCRUB_SETTLE_MS)
                timer = null
                open()
            }
        }
        return current
    }

    /** Drops the connection while the user has paused; the server would close an idle one anyway. */
    fun suspendStreaming() {
        synchronized(pending) {
            ready = null
            suspended = true
            pending.clear()
        }
        scope.launch {
            dropSocket()
        }
    }

    fun resumeStreaming() {
        suspended = false
        scope.launch {
            open()
        }
    }

    fun close() {
        closed = true
        ready = null
        scope.launch {
            networkMonitor?.stop()
            dropSocket()
            LiveHttp.release(client)
        }.invokeOnCompletion { scope.cancel() }
    }

    private fun open() {
        if (closed || suspended) return
        dropSocket()
        val current = generation
        val model = models[policy.modelIndex]
        Log.d(TAG, "Connecting: model=$model, key ${policy.keyIndex + 1}/${keys.size}")
        openedNs = System.nanoTime()
        listener.onConnecting()
        socket = client.newWebSocket(
            LiveHttp.request(endpoint, keys[policy.keyIndex]),
            SocketListener(current, epoch, model)
        )
        timer = scope.launch {
            delay(timing.setupTimeoutMs)
            fail(current, LiveFailure.NETWORK, "setup timeout")
        }
    }

    /** Retires the current generation, so its later events are ignored. */
    private fun dropSocket() {
        generation++
        ready = null
        unansweredMs.set(0)
        timer?.cancel()
        timer = null
        socket?.let { if (!it.close(1000, null)) it.cancel() }
        socket = null
    }

    private fun markReady(from: Int, fromEpoch: Int) {
        if (from != generation || fromEpoch != epoch || closed || suspended) return
        unansweredMs.set(0)
        val connection = Connection(from, socket ?: return)
        synchronized(pending) {
            pending.forEach { connection.socket.send(processor.buildRealtimeInputJson(it, it.size)) }
            pending.clear()
            ready = connection
        }
        timer?.cancel()
        timer = scope.launch {
            delay(timing.stableAfterMs)
            policy.onStable()
        }
        Log.d(TAG, "Ready after ${(System.nanoTime() - openedNs) / 1_000_000} ms")
        listener.onReady()
    }

    private fun fail(from: Int, failure: LiveFailure, detail: String) {
        scope.launch {
            if (from != generation || closed) return@launch
            Log.w(TAG, "Connection ended: $failure ($detail)")
            socket?.cancel()
            dropSocket()
            listener.onConnecting()
            // Offline time must not use up the attempts; onNetworkChanged() reconnects.
            if (failure == LiveFailure.NETWORK && networkMonitor?.isOnline == false) return@launch
            when (val action = policy.onFailure(failure)) {
                is ReconnectAction.Retry -> timer = scope.launch {
                    delay(action.delayMs)
                    // open() cancels the timer, which is this very job.
                    timer = null
                    open()
                }
                is ReconnectAction.GiveUp -> {
                    networkMonitor?.stop()
                    listener.onFatal(action.failure)
                }
            }
        }
    }

    private fun onNetworkChanged() {
        scope.launch {
            Log.d(TAG, "Network changed, reconnecting")
            open()
        }
    }

    private inner class SocketListener(
        private val own: Int,
        private val ownEpoch: Int,
        private val model: String
    ) : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(processor.toJson(LiveSetupFactory.create(settings, model)))
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())

        private fun handle(text: String) {
            if (own != generation || closed) return
            unansweredMs.set(0)
            val event = processor.parse(text) ?: return
            if (event.setupComplete) scope.launch { markReady(own, ownEpoch) }
            if (event.interrupted) listener.onInterrupted()
            event.text?.let { listener.onText(it, ownEpoch) }
            event.audio.forEach { listener.onAudio(it, ownEpoch) }
            if (event.goAway) scope.launch { if (own == generation) open() }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            fail(own, LiveFailureClassifier.fromClose(code, reason), "close $code: $reason")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(own, LiveHttp.failureOf(response), "${response?.code ?: ""} ${t.message}")
        }
    }

    private companion object {
        const val TAG = "HamAva"
        /** About three seconds of encoded audio. */
        const val MAX_QUEUED_BYTES = 130_000L
        /** Chunks last 100 ms. More would only make the translation start further behind. */
        const val MAX_PENDING_CHUNKS = 15
        const val RAPID_RESYNC_MS = 1_000L
        const val SCRUB_SETTLE_MS = 400L
    }
}
