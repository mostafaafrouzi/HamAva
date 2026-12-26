/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyMeterTest {
    private val meter = LatencyMeter()

    /** A reply of 100 ms that is all voice. */
    private fun voice(at: Long) = meter.onReply(100, (0 until 100 step 20).toList(), at)
    private fun silence(at: Long) = meter.onReply(100, emptyList(), at)

    @Test
    fun addsTheWaitOnThePhoneToTheModelsDelay() {
        assertNull(meter.totalMs(100, 0))
        meter.onInput(true, 5_000)
        repeat(3) { silence(5_500L + it * 100) }
        meter.onReply(100, listOf(40, 60, 80), 6_600)
        // Voice from 40 ms on, so its start was due at 6640 and the reply ends 60 ms later.
        assertEquals(1_640L + 200, meter.totalMs(waitingMs = 100 + 200, nowMs = 6_600))
    }

    @Test
    fun steadySpeechKeepsTheDelay() {
        meter.onInput(true, 5_000)
        for (t in 6_600L..20_000L step 100) {
            meter.onInput(true, t)
            voice(t)
            assertEquals(1_600L, meter.totalMs(100, t))
        }
    }

    @Test
    fun aStallShowsAndGoesAwayOnceCaughtUp() {
        meter.onInput(true, 5_000)
        voice(6_600)
        // Nothing for two seconds, then everything at once.
        repeat(20) { voice(8_600) }
        assertEquals("still 2 s waiting", 3_500L, meter.totalMs(2_000, 8_600))
        assertEquals("all but 100 ms worked off", 1_600L, meter.totalMs(100, 8_600))
    }

    @Test
    fun aPauseBeforeTheFirstReplyDoesNotMoveTheMark() {
        meter.onInput(true, 5_000)
        meter.onInput(true, 7_000)
        voice(8_000)
        assertEquals(3_000L, meter.totalMs(100, 8_000))
    }

    @Test
    fun speechDuringSpeechDoesNotMoveTheMark() {
        meter.onInput(true, 5_000)
        voice(6_600)
        meter.onInput(true, 6_700)
        voice(6_700)
        assertEquals(1_600L, meter.totalMs(100, 6_700))
    }

    @Test
    fun resetForgetsTheOldScene() {
        meter.onInput(true, 5_000)
        voice(6_600)
        meter.reset()
        assertNull(meter.totalMs(0, 7_000))
    }
}
