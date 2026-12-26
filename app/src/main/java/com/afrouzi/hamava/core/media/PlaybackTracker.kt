/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

import kotlin.math.abs

/** What a player reports about itself. [positionMs] was true at [atMs] and moves on by [speed]. */
data class PlaybackSnapshot(
    val title: String?,
    val playing: Boolean,
    val positionMs: Long,
    val atMs: Long,
    val speed: Float = 1f
)

/** Tells a seek or a new video apart from normal playback of one player. */
class PlaybackTracker(private val toleranceMs: Long = 1_500) {
    private var last: PlaybackSnapshot? = null

    /** Returns true when the player is no longer where the previous reports said it would be. */
    fun isJump(now: PlaybackSnapshot): Boolean {
        val before = last
        if (now.positionMs < 0) return false
        if (before != null && now.atMs < before.atMs) return false
        // A title often arrives late, so a missing one must not count as a change.
        last = now.copy(title = now.title ?: before?.title)
        if (before == null) return false
        if (now.title != null && before.title != null && now.title != before.title) return true
        val moved = if (before.playing) ((now.atMs - before.atMs) * before.speed).toLong() else 0L
        return abs(now.positionMs - (before.positionMs + moved)) > toleranceMs
    }
}
