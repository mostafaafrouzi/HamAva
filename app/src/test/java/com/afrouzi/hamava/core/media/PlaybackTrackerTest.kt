/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTrackerTest {
    private val tracker = PlaybackTracker()
    private fun report(position: Long, at: Long, playing: Boolean = true, title: String? = "a", speed: Float = 1f) =
        tracker.isJump(PlaybackSnapshot(title, playing, position, at, speed))

    @Test
    fun normalPlaybackPauseAndResumeAreNotJumps() {
        assertFalse(report(0, 1_000))
        assertFalse(report(10_000, 11_000))
        assertFalse(report(12_000, 13_000, playing = false))
        assertFalse(report(12_000, 60_000))
        assertFalse(report(13_100, 61_000))
    }

    @Test
    fun seekingEitherWayIsAJump() {
        report(60_000, 0)
        assertTrue(report(71_000, 1_000))
        assertTrue(report(62_000, 2_000))
        assertFalse(report(63_000, 3_000))
    }

    @Test
    fun seekingWhilePausedOrBufferingIsAJump() {
        report(60_000, 0)
        report(61_000, 1_000, playing = false)
        assertTrue(report(20_000, 5_000, playing = false))
        assertFalse(report(20_000, 9_000))
    }

    @Test
    fun fasterPlaybackIsNotAJump() {
        report(0, 0, speed = 2f)
        assertFalse(report(20_000, 10_000, speed = 2f))
    }

    @Test
    fun anotherVideoIsAJumpButALateTitleIsNot() {
        report(0, 0, title = null)
        assertFalse(report(1_000, 1_000, title = "a"))
        assertFalse(report(2_000, 2_000, title = null))
        assertTrue(report(3_000, 3_000, title = "b"))
    }

    @Test
    fun unknownPositionIsIgnored() {
        report(50_000, 0)
        assertFalse(report(-1, 1_000))
        assertFalse(report(52_000, 2_000))
    }
}
