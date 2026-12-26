/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import com.afrouzi.hamava.core.utils.AudioUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

class ResamplerTest {

    private fun tone(hz: Int, rate: Int, channels: Int, ms: Int = 1_000): ByteArray {
        val out = ByteArray(rate * ms / 1_000 * channels * 2)
        for (i in 0 until out.size / 2) {
            val value = (10_000 * sin(2 * PI * hz * (i / channels) / rate)).toInt()
            out[2 * i] = value.toByte()
            out[2 * i + 1] = (value shr 8).toByte()
        }
        return out
    }

    /** Level after resampling relative to before, ignoring the filter's start. */
    private fun gainDb(hz: Int, rate: Int, channels: Int): Double {
        val input = tone(hz, rate, channels)
        val output = Resampler(rate, channels).process(input, input.size)
        val steady = output.copyOfRange(1_600, output.size)
        val rms = AudioUtils.calculateRms(steady, steady.size).coerceAtLeast(1e-6f)
        return 20 * log10(rms / AudioUtils.calculateRms(input, input.size).toDouble())
    }

    @Test
    fun speechPassesUnchanged() {
        for (rate in listOf(48_000, 44_100, 96_000)) for (hz in listOf(200, 1_000, 3_400, 6_000)) {
            assertEquals("$hz Hz at $rate", 0.0, gainDb(hz, rate, 2), 0.2)
        }
    }

    @Test
    fun soundThatWouldFoldBackIsRemoved() {
        for (rate in listOf(48_000, 44_100, 96_000)) for (hz in listOf(9_000, 10_000, 15_000, 20_000)) {
            assertTrue("$hz Hz at $rate: ${gainDb(hz, rate, 2)} dB", gainDb(hz, rate, 2) < -60)
        }
    }

    @Test
    fun chunkBordersLeaveNoTrace() {
        for (rate in listOf(48_000, 44_100)) {
            val input = tone(1_000, rate, 2)
            val whole = Resampler(rate, 2).process(input, input.size)
            val chunked = Resampler(rate, 2)
            val size = rate / 50 * 4
            var joined = ByteArray(0)
            for (start in input.indices step size) {
                val part = input.copyOfRange(start, minOf(start + size, input.size))
                joined += chunked.process(part, part.size)
            }
            assertArrayEquals(whole, joined)
            assertEquals(32_000.0, whole.size.toDouble(), 200.0)
        }
    }

    @Test
    fun matchingRateOnlyMixesChannels() {
        val input = tone(1_000, 16_000, 2)
        assertArrayEquals(tone(1_000, 16_000, 1), Resampler(16_000, 2).process(input, input.size))
    }
}
