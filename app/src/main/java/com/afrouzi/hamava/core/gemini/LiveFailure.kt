/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

/** Why a Live API connection ended or could not be opened. */
enum class LiveFailure {
    KEY_INVALID,
    QUOTA_EXCEEDED,
    REGION_UNSUPPORTED,
    MODEL_UNAVAILABLE,
    BAD_REQUEST,
    INACTIVITY,
    SERVER,
    NETWORK
}

/**
 * Maps WebSocket close frames and HTTP upgrade errors to a [LiveFailure].
 *
 * The Live API accepts the socket first and reports key, quota and model problems afterwards in the
 * close frame, so the reason text is checked before the numeric code: 1007 and 1008 are shared by
 * several unrelated problems.
 */
object LiveFailureClassifier {

    fun fromClose(code: Int, reason: String?): LiveFailure =
        fromText(reason) ?: when (code) {
            1007 -> LiveFailure.BAD_REQUEST
            1008 -> LiveFailure.MODEL_UNAVAILABLE
            1011 -> LiveFailure.SERVER
            else -> LiveFailure.NETWORK
        }

    fun fromHttp(httpCode: Int?, body: String?): LiveFailure =
        fromText(body) ?: when (httpCode) {
            null -> LiveFailure.NETWORK
            400 -> LiveFailure.BAD_REQUEST
            401 -> LiveFailure.KEY_INVALID
            403 -> LiveFailure.REGION_UNSUPPORTED
            404 -> LiveFailure.MODEL_UNAVAILABLE
            429 -> LiveFailure.QUOTA_EXCEEDED
            in 500..599 -> LiveFailure.SERVER
            else -> LiveFailure.NETWORK
        }

    private fun fromText(raw: String?): LiveFailure? {
        val text = raw?.lowercase() ?: return null
        return when {
            "api key" in text || "api_key" in text || "unauthenticated" in text ||
                "credential" in text -> LiveFailure.KEY_INVALID
            "quota" in text || "rate limit" in text || "resource_exhausted" in text ||
                "resource has been exhausted" in text -> LiveFailure.QUOTA_EXCEEDED
            "location is not supported" in text || "region" in text -> LiveFailure.REGION_UNSUPPORTED
            "inactivity" in text -> LiveFailure.INACTIVITY
            "is not found" in text || "not supported for bidigeneratecontent" in text ->
                LiveFailure.MODEL_UNAVAILABLE
            else -> null
        }
    }
}
