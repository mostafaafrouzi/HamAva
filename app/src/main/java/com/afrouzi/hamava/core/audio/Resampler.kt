/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns 16-bit PCM of any rate into 16 kHz mono with a windowed-sinc low-pass filter.
 *
 * Without the filter, everything above 8 kHz folds back into the speech band as noise. It keeps
 * state, so one instance must be fed one continuous stream.
 */
class Resampler(
    private val sourceRate: Int,
    private val channels: Int,
    targetRate: Int = 16_000
) {
    private val divisor = gcd(sourceRate, targetRate)
    private val up = targetRate / divisor
    private val down = sourceRate / divisor
    private val half = ceil(sourceRate * HALF_TAPS_AT_48K / 48_000.0).toInt().coerceAtLeast(HALF_TAPS_AT_48K / 2)
    private val filters: Array<FloatArray>? = if (up == down) null else Array(up, ::designFilter)

    /** Mono samples not yet fully used; starts with silence for the filter's first half. */
    private var pending = FloatArray(half - 1)
    private var position = (half - 1).toLong() * up

    fun process(input: ByteArray, length: Int): ByteArray {
        val mono = toMono(input, length)
        val filters = filters ?: return toBytes(mono, mono.size)
        val samples = pending + mono
        val out = FloatArray((mono.size.toLong() * up / down).toInt() + 2)
        var count = 0
        while (true) {
            val center = (position / up).toInt()
            if (center + half >= samples.size) break
            val filter = filters[(position % up).toInt()]
            var sum = 0f
            var at = center - half + 1
            for (tap in filter) sum += tap * samples[at++]
            out[count++] = sum
            position += down
        }
        val used = ((position / up).toInt() - half + 1).coerceAtMost(samples.size)
        pending = samples.copyOfRange(used, samples.size)
        position -= used.toLong() * up
        return toBytes(out, count)
    }

    private fun toMono(input: ByteArray, length: Int): FloatArray {
        val frames = length / (2 * channels)
        var at = 0
        return FloatArray(frames) {
            var sum = 0
            repeat(channels) {
                sum += (input[at + 1].toInt() shl 8) or (input[at].toInt() and 0xFF)
                at += 2
            }
            sum.toFloat() / channels
        }
    }

    private fun toBytes(samples: FloatArray, count: Int): ByteArray {
        val bytes = ByteArray(count * 2)
        for (i in 0 until count) {
            val value = samples[i].roundToInt().coerceIn(-32_768, 32_767)
            bytes[2 * i] = value.toByte()
            bytes[2 * i + 1] = (value shr 8).toByte()
        }
        return bytes
    }

    private fun designFilter(phase: Int): FloatArray {
        val cutoff = min(CUTOFF_HZ, 0.45 * sourceRate) / sourceRate
        val taps = DoubleArray(2 * half) { k ->
            val t = k - (half - 1) - phase.toDouble() / up
            val x = 2 * PI * cutoff * t
            val sinc = if (x == 0.0) 1.0 else sin(x) / x
            val r = t / half
            sinc * bessel(KAISER_BETA * sqrt((1 - r * r).coerceAtLeast(0.0)))
        }
        val sum = taps.sum()
        return FloatArray(taps.size) { (taps[it] / sum).toFloat() }
    }

    /** Modified Bessel function of order zero, which shapes the Kaiser window. */
    private fun bessel(x: Double): Double {
        var term = 1.0
        var sum = 1.0
        var n = 1
        while (term > sum * 1e-10) {
            term *= (x / (2 * n)) * (x / (2 * n))
            sum += term
            n++
        }
        return sum
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    private companion object {
        const val HALF_TAPS_AT_48K = 64
        const val CUTOFF_HZ = 7_600.0
        const val KAISER_BETA = 7.0
    }
}
