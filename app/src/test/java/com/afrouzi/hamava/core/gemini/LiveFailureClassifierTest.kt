/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import org.junit.Assert.assertEquals
import org.junit.Test

/** The first three reasons were recorded from the real service on 2026-12-25. */
class LiveFailureClassifierTest {

    @Test
    fun recordedCloseReasons() {
        assertClose(LiveFailure.KEY_INVALID, 1007, "API key not valid. Please pass a valid API key.")
        assertClose(LiveFailure.QUOTA_EXCEEDED, 1011, "You exceeded your current quota, please check your plan")
        assertClose(
            LiveFailure.MODEL_UNAVAILABLE, 1008,
            "models/x is not found for API version v1beta, or is not supported for bidiGenerateContent."
        )
    }

    @Test
    fun documentedCloseReasons() {
        assertClose(LiveFailure.INACTIVITY, 1008, "Session closed due to client inactivity.")
        assertClose(LiveFailure.REGION_UNSUPPORTED, 1007, "User location is not supported for the API use.")
        assertClose(LiveFailure.BAD_REQUEST, 1007, "Request contains an invalid argument.")
        assertClose(LiveFailure.SERVER, 1011, "Internal error encountered.")
        assertClose(LiveFailure.NETWORK, 1001, "")
    }

    @Test
    fun httpUpgradeErrors() {
        assertEquals(LiveFailure.NETWORK, LiveFailureClassifier.fromHttp(null, null))
        assertEquals(LiveFailure.REGION_UNSUPPORTED, LiveFailureClassifier.fromHttp(403, "<html>Forbidden</html>"))
        assertEquals(LiveFailure.KEY_INVALID, LiveFailureClassifier.fromHttp(400, "API key not valid"))
        assertEquals(LiveFailure.QUOTA_EXCEEDED, LiveFailureClassifier.fromHttp(429, ""))
        assertEquals(LiveFailure.SERVER, LiveFailureClassifier.fromHttp(503, ""))
    }

    private fun assertClose(expected: LiveFailure, code: Int, reason: String) =
        assertEquals(expected, LiveFailureClassifier.fromClose(code, reason))
}
