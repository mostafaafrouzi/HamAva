/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import com.afrouzi.hamava.data.model.DubSettings
import com.afrouzi.hamava.data.model.GeminiConstants
import com.google.gson.Gson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import kotlin.coroutines.resume

/** Opens a real Live session with a key, because only that proves dubbing will work. */
class LiveConnectionTester(
    private val endpoint: String = GeminiConstants.LIVE_API_WS_URL,
    private val timeoutMs: Long = 15_000
) {
    /** Returns null when the key works, otherwise the reason it does not. */
    suspend fun test(apiKey: String, settings: DubSettings): LiveFailure? {
        val client = LiveHttp.newClient(settings)
        return try {
            val result = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Result<Unit>> { continuation ->
                    fun finish(result: Result<Unit>) {
                        if (continuation.isActive) continuation.resume(result)
                    }

                    val processor = AudioChunkProcessor(Gson())
                    val socket = client.newWebSocket(
                        LiveHttp.request(endpoint, apiKey.trim()),
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                webSocket.send(processor.toJson(LiveSetupFactory.create(settings, settings.model)))
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                if (processor.parse(text)?.setupComplete == true) {
                                    finish(Result.success(Unit))
                                    webSocket.close(1000, null)
                                }
                            }

                            override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
                                onMessage(webSocket, bytes.utf8())

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(1000, null)
                                finish(failed(LiveFailureClassifier.fromClose(code, reason)))
                            }

                            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                                finish(failed(LiveHttp.failureOf(response)))
                        }
                    )
                    continuation.invokeOnCancellation { socket.cancel() }
                }
            } ?: return LiveFailure.NETWORK
            (result.exceptionOrNull() as? TestFailed)?.failure
        } finally {
            LiveHttp.release(client)
        }
    }

    private class TestFailed(val failure: LiveFailure) : Exception()

    private fun failed(failure: LiveFailure): Result<Unit> = Result.failure(TestFailed(failure))
}
