/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JitterBufferTest {
    private val buffer = JitterBuffer(sampleRate = 24_000)

    private fun sound(ms: Int, value: Int = 0x10) = ByteArray(24 * 2 * ms) { if (it % 2 == 1) value.toByte() else 0 }
    private fun silence(ms: Int) = ByteArray(24 * 2 * ms)

    @Test
    fun oldSceneIsNeverPlayedAfterAJump() {
        buffer.offer(sound(500, value = 0x10), fromEpoch = 0, nowMs = 0)
        assertNotNull(buffer.poll(0))
        buffer.startEpoch(1)
        assertFalse("late reply of the old scene", buffer.offer(sound(500, value = 0x10), 0, 10))
        assertNull(buffer.poll(1_000))
        assertTrue(buffer.offer(sound(200, value = 0x20), 1, 1_000))
        val frame = buffer.poll(1_000)!!
        assertEquals(1, frame.epoch)
        assertEquals(0x20.toByte(), frame.pcm[1])
    }

    @Test
    fun waitsForALittleSoundButNotForever() {
        buffer.offer(sound(40), 0, 0)
        assertNull(buffer.poll(50))
        assertNotNull(buffer.poll(200))
    }

    @Test
    fun oddChunkSizesLoseNothing() {
        repeat(10) { buffer.offer(ByteArray(1_000) { 1 }, 0, 0) }
        var bytes = 0
        while (true) bytes += (buffer.poll(1_000) ?: break).pcm.size
        assertEquals(10_000 / 960 * 960, bytes)
    }

    @Test
    fun normalFlowIsPlayedUntouched() {
        buffer.offer(sound(120) + silence(80), 0, 0)
        repeat(100) { i ->
            assertNotNull(buffer.poll(i * 20L))
            assertEquals(1f, buffer.speed, 0f)
            buffer.offer(if (i % 50 < 25) sound(20) else silence(20), 0, i * 20L)
        }
        assertEquals(200, buffer.backlogMs)
    }

    @Test
    fun backlogIsWorkedOffByShorteningSilence() {
        buffer.offer(sound(300) + silence(1_500) + sound(300), 0, 0)
        val frames = generateSequence { buffer.poll(0) }.toList()
        assertEquals("all speech survives", 30, frames.count { it.rms > 0.01f })
        assertTrue("silence is cut, not removed", frames.count { it.rms < 0.01f } in 6..20)
    }

    @Test
    fun continuousSpeechCatchesUpByPlayingFaster() {
        buffer.offer(sound(2_000), 0, 0)
        var now = 0.0
        var sent = 0.0
        while (buffer.backlogMs > 300 && now < 60_000) {
            buffer.poll(now.toLong())
            now += 20 / buffer.speed
            while (sent + 20 <= now) { buffer.offer(sound(20), 0, now.toLong()); sent += 20 }
        }
        assertTrue("took $now ms", now < 16_000)
        repeat(20) { buffer.poll(now.toLong()) }
        assertEquals(1f, buffer.speed, 0f)
    }

    @Test
    fun thirtyMinutesWithNetworkStallsDoNotAddUp() {
        var now = 0.0
        var sent = 0L
        var worst = 0
        while (now < 1_800_000) {
            // The network stops for two seconds every minute, then delivers everything at once.
            val stalled = now.toLong() % 60_000 in 30_000..32_000
            if (!stalled) while (sent + 20 <= now) {
                buffer.offer(if (sent % 5_000 < 4_500) sound(20) else silence(20), 0, now.toLong())
                sent += 20
            }
            val played = buffer.poll(now.toLong())
            now += if (played == null) 5.0 else 20 / buffer.speed.toDouble()
            if (now.toLong() % 60_000 in 25_000..29_000) worst = maxOf(worst, buffer.backlogMs)
        }
        assertTrue("backlog before the next stall was $worst ms", worst <= 300)
    }

    @Test
    fun backlogHasAHardLimit() {
        repeat(100) { buffer.offer(sound(500), 0, 0) }
        assertTrue(buffer.backlogMs <= 6_000)
    }
}
