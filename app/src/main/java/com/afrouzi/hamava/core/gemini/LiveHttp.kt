/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import com.afrouzi.hamava.data.model.DubSettings
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** HTTP pieces shared by the dubbing session and the API key test, so both use the user's proxy. */
internal object LiveHttp {

    fun newClient(settings: DubSettings): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        // A slow or tunnelled mobile link can hold a pong for several seconds.
        .pingInterval(25, TimeUnit.SECONDS)
        .apply { proxyOf(settings)?.let { proxy(it) } }
        .build()

    fun request(endpoint: String, apiKey: String): Request =
        Request.Builder().url("$endpoint?key=$apiKey").build()

    fun failureOf(response: Response?): LiveFailure =
        LiveFailureClassifier.fromHttp(
            httpCode = response?.code,
            body = response?.let { runCatching { it.peekBody(4_096).string() }.getOrNull() }
        )

    fun release(client: OkHttpClient) {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun proxyOf(settings: DubSettings): Proxy? {
        if (settings.proxyHost.isBlank() || settings.proxyPort !in 1..65_535) return null
        val type = when (settings.proxyType) {
            "SOCKS" -> Proxy.Type.SOCKS
            "HTTP" -> Proxy.Type.HTTP
            else -> return null
        }
        return Proxy(type, InetSocketAddress(settings.proxyHost, settings.proxyPort))
    }
}
