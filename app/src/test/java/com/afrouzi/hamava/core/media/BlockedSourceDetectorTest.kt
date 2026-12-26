/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedSourceDetectorTest {
    private val detector = BlockedSourceDetector(afterMs = 6_000)

    @Test
    fun aPlayerWithoutSoundIsBlockedAfterAWhile() {
        assertFalse(detector.isBlocked(hasSignal = false, appIsPlaying = true, nowMs = 0))
        assertFalse(detector.isBlocked(hasSignal = false, appIsPlaying = true, nowMs = 5_900))
        assertTrue(detector.isBlocked(hasSignal = false, appIsPlaying = true, nowMs = 6_000))
        assertFalse(detector.isBlocked(hasSignal = true, appIsPlaying = true, nowMs = 6_100))
    }

    @Test
    fun silenceWithoutAPlayerIsNormal() {
        (0L..60_000L step 1_000).forEach { assertFalse(detector.isBlocked(false, false, it)) }
    }

    @Test
    fun aPauseStartsTheCountAgain() {
        detector.isBlocked(false, true, 0)
        detector.isBlocked(false, false, 5_000)
        assertFalse(detector.isBlocked(false, true, 7_000))
    }
}
