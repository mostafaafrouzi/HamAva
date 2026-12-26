/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

import com.afrouzi.hamava.core.media.CutDetector.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CutDetectorTest {
    private val detector = CutDetector(sampleRate = 48_000, channels = 2)
    private var frame = 0L
    private var pcm = ByteArray(0)
    private var fed = 0
    private val events = mutableListOf<Event>()

    /** Appends a tone whose level goes from [from] to [to]; 0 is digital silence. */
    private fun play(ms: Int, from: Float, to: Float = from) {
        val frames = 48 * ms
        val bytes = ByteArray(frames * 4)
        for (i in 0 until frames) {
            val level = from + (to - from) * i / frames
            val value = (32_767 * level * sin(2 * PI * 317 * frame++ / 48_000)).toInt()
            for (channel in 0..1) {
                bytes[4 * i + 2 * channel] = value.toByte()
                bytes[4 * i + 2 * channel + 1] = (value shr 8).toByte()
            }
        }
        pcm += bytes
        while (pcm.size - fed >= SLICE) {
            detector.onSlice(pcm.copyOfRange(fed, fed + SLICE), SLICE, (fed / 192).toLong())?.let { events += it }
            fed += SLICE
        }
    }

    @Test
    fun aQuickSeekInALocalFileIsAJump() {
        play(1_007, 0.05f)
        play(12, 0f)
        play(500, 0.05f)
        assertEquals(listOf(Event.JUMP), events)
    }

    @Test
    fun aSlowSeekHoldsTheDubUntilSoundReturns() {
        play(1_000, 0.05f)
        play(300, 0f)
        assertEquals(listOf(Event.HOLD), events)
        play(100, 0.05f)
        assertEquals(listOf(Event.HOLD, Event.JUMP), events)
    }

    @Test
    fun androidsShortFadeBeforeACutIsStillACut() {
        play(1_000, 0.18f)
        play(25, 0.18f, 0.01f)
        play(1_090, 0f)
        play(500, 0.1f)
        assertEquals(listOf(Event.HOLD, Event.RELEASE, Event.JUMP), events)
    }

    @Test
    fun aPauseLetsTheDubFinish() {
        play(1_000, 0.05f)
        play(10_000, 0f)
        play(500, 0.05f)
        assertEquals(listOf(Event.HOLD, Event.RELEASE), events)
    }

    @Test
    fun soundThatFadesIntoSilenceIsNotACut() {
        play(1_000, 0.05f)
        play(100, 0.05f, 0f)
        play(300, 0f)
        play(500, 0.05f)
        assertTrue(events.isEmpty())
    }

    @Test
    fun continuousSoundHasNoCuts() {
        play(5_000, 0.001f)
        play(5_000, 0.9f)
        assertTrue(events.isEmpty())
    }

    @Test
    fun constantlyCutSoundDoesNotKeepRestartingTheDub() {
        repeat(100) {
            play(200, 0.05f)
            play(20, 0f)
        }
        assertEquals(3, events.count { it == Event.JUMP })
    }

    private companion object {
        const val SLICE = 48 * 20 * 4
    }
}
