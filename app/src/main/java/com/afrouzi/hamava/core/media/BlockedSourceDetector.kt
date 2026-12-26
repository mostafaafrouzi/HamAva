/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

/**
 * Notices an app that plays but forbids capture: Android then delivers digital silence while the
 * system still lists an active player.
 */
class BlockedSourceDetector(private val afterMs: Long = 6_000) {
    private var silentPlaybackSince = NONE

    /** [hasSignal] is true for any sound at all, however quiet. */
    fun isBlocked(hasSignal: Boolean, appIsPlaying: Boolean, nowMs: Long): Boolean {
        if (hasSignal || !appIsPlaying) {
            silentPlaybackSince = NONE
            return false
        }
        if (silentPlaybackSince == NONE) silentPlaybackSince = nowMs
        return nowMs - silentPlaybackSince >= afterMs
    }

    private companion object {
        const val NONE = -1L
    }
}
