/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceGateTest {

    @Test
    fun silenceKeepsFlowingUntilTheTranslationHasCaughtUp() {
        val gate = SilenceGate(hangoverMs = 4_000, keepAliveMs = 5_000)
        assertTrue(gate.shouldSend(0.1f, 0))
        assertTrue((100L..4_000L step 100).all { gate.shouldSend(0f, it) })
    }

    @Test
    fun longSilenceSendsOnlyKeepAlives() {
        val gate = SilenceGate(hangoverMs = 4_000, keepAliveMs = 5_000)
        gate.shouldSend(0.1f, 0)
        val sent = (4_100L..64_000L step 100).count { gate.shouldSend(0f, it) }
        assertEquals(12, sent)
    }

    @Test
    fun speechAfterSilenceIsSentAtOnce() {
        val gate = SilenceGate()
        (0L..20_000L step 100).forEach { gate.shouldSend(0f, it) }
        assertTrue(gate.shouldSend(0.1f, 20_100))
    }
}
