/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import com.afrouzi.hamava.data.model.DubSettings
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Runs the session against a local server that imitates how the real service behaves. */
class GeminiLiveSessionTest {
    private val server = MockWebServer()
    private val events = LinkedBlockingQueue<String>()
    private var session: GeminiLiveSession? = null

    @After
    fun tearDown() {
        session?.close()
        runCatching { server.shutdown() }
    }

    @Test
    fun invalidKeyIsReportedQuicklyAndOnlyTriedOnce() {
        server.enqueue(closing(1007, "API key not valid. Please pass a valid API key."))
        start(DubSettings(apiKey = "bad"))
        assertEquals("fatal KEY_INVALID", awaitEvent("fatal", timeoutMs = 5_000))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun exhaustedKeyIsReplacedByTheBackupKey() {
        server.enqueue(closing(1011, "You exceeded your current quota"))
        server.enqueue(translating())
        start(DubSettings(apiKey = "first", fallbackApiKeys = listOf("second")))
        awaitEvent("ready")
        assertTrue(server.takeRequest().path!!.endsWith("key=first"))
        assertTrue(server.takeRequest().path!!.endsWith("key=second"))
    }

    @Test
    fun droppedConnectionRecovers() {
        server.enqueue(translating(closeOnAudio = true))
        server.enqueue(translating())
        start(DubSettings(apiKey = "k"))
        awaitEvent("ready")
        session!!.sendAudio(ByteArray(3_200), isVoice = true)
        awaitEvent("ready")
        session!!.sendAudio(ByteArray(3_200), isVoice = true)
        assertEquals("text hello", awaitEvent("text"))
        assertEquals("audio 4", awaitEvent("audio"))
    }

    @Test
    fun connectionThatNeverAnswersSpeechIsReplaced() {
        server.enqueue(translating(answer = false))
        server.enqueue(translating())
        start(DubSettings(apiKey = "k"), GeminiLiveSession.Timing(unansweredSpeechMs = 500))
        awaitEvent("ready")
        repeat(5) { session!!.sendAudio(ByteArray(3_200), isVoice = true) }
        awaitEvent("ready")
        assertEquals(2, server.requestCount)
    }

    @Test
    fun silenceAloneNeverReplacesTheConnection() {
        server.enqueue(translating(answer = false))
        start(DubSettings(apiKey = "k"), GeminiLiveSession.Timing(unansweredSpeechMs = 500))
        awaitEvent("ready")
        repeat(20) { session!!.sendAudio(ByteArray(3_200), isVoice = false) }
        Thread.sleep(300)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun pausingClosesTheConnectionAndResumingOpensANewOne() {
        server.enqueue(translating())
        server.enqueue(translating())
        start(DubSettings(apiKey = "k"))
        awaitEvent("ready")
        session!!.suspendStreaming()
        Thread.sleep(200)
        assertEquals(1, server.requestCount)
        session!!.resumeStreaming()
        awaitEvent("ready")
        assertEquals(2, server.requestCount)
    }

    @Test
    fun jumpOpensANewConnectionWithANewEpoch() {
        repeat(2) { server.enqueue(translating()) }
        start(DubSettings(apiKey = "k"))
        awaitEvent("ready")
        session!!.sendAudio(ByteArray(3_200), isVoice = true)
        assertEquals("epoch 0", awaitEvent("epoch"))
        assertEquals(1, session!!.resync())
        // Captured before the new connection is ready, and still translated.
        session!!.sendAudio(ByteArray(3_200), isVoice = true)
        assertEquals("epoch 1", awaitEvent("epoch"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun draggingTheSeekBarOpensOnlyOneMoreConnection() {
        repeat(6) { server.enqueue(translating()) }
        start(DubSettings(apiKey = "k"))
        awaitEvent("ready")
        session!!.resync()
        awaitEvent("ready")
        repeat(5) { session!!.resync(); Thread.sleep(50) }
        awaitEvent("ready")
        Thread.sleep(600)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun offlineTimeWaitsForTheNetworkInsteadOfGivingUp() {
        val network = FakeNetwork(isOnline = false)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(translating())
        start(DubSettings(apiKey = "k"), network = network)
        Thread.sleep(1_500)
        assertTrue("retried while offline", events.none { it == "ready" || it.startsWith("fatal") })
        network.isOnline = true
        network.change()
        awaitEvent("ready")
    }

    @Test
    fun keyTestReportsTheRealReason() = runBlocking {
        val tester = LiveConnectionTester(endpoint = server.url("/live").toString(), timeoutMs = 5_000)
        server.enqueue(closing(1007, "API key not valid. Please pass a valid API key."))
        server.enqueue(translating())
        assertEquals(LiveFailure.KEY_INVALID, tester.test("bad", DubSettings()))
        assertNull(tester.test("good", DubSettings()))
    }

    // --- helpers

    private fun start(
        settings: DubSettings,
        timing: GeminiLiveSession.Timing = GeminiLiveSession.Timing(),
        network: NetworkMonitor? = null
    ) {
        session = GeminiLiveSession(
            settings = settings,
            listener = object : GeminiLiveSession.Listener {
                override fun onConnecting() { events += "connecting" }
                override fun onReady() { events += "ready" }
                override fun onAudio(pcm24k: ByteArray, epoch: Int) {
                    events += "audio ${pcm24k.size}"
                    events += "epoch $epoch"
                }
                override fun onText(text: String, epoch: Int) { events += "text $text" }
                override fun onInterrupted() { events += "interrupted" }
                override fun onFatal(failure: LiveFailure) { events += "fatal $failure" }
            },
            networkMonitor = network,
            endpoint = server.url("/live").toString(),
            timing = timing
        ).also { it.connect() }
    }

    private fun awaitEvent(prefix: String, timeoutMs: Long = 5_000): String {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val left = (deadline - System.nanoTime()) / 1_000_000
            val event = events.poll(left.coerceAtLeast(1), TimeUnit.MILLISECONDS)
                ?: throw AssertionError("No '$prefix' event within $timeoutMs ms")
            if (event.startsWith(prefix)) return event
        }
    }

    /** Accepts the socket, then closes it after the setup message, as the real service does. */
    private fun closing(code: Int, reason: String) = MockResponse().withWebSocketUpgrade(
        object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                webSocket.close(code, reason)
            }
        }
    )

    private fun translating(answer: Boolean = true, closeOnAudio: Boolean = false) =
        MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                when {
                    "\"setup\"" in text -> webSocket.send("""{"setupComplete":{}}""")
                    closeOnAudio -> webSocket.close(1011, "Internal error encountered.")
                    answer -> webSocket.send(
                        """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"data":"AQIDBA=="}}]},
                           "outputTranscription":{"text":"hello"}}}"""
                    )
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = Unit
        })

    private class FakeNetwork(@Volatile override var isOnline: Boolean) : NetworkMonitor {
        private var listener: (() -> Unit)? = null
        override fun start(onNetworkChanged: () -> Unit) { listener = onNetworkChanged }
        override fun stop() { listener = null }
        fun change() = listener!!.invoke()
    }
}
