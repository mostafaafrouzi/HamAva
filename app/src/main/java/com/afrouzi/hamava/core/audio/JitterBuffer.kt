/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import com.afrouzi.hamava.core.utils.AudioUtils

/**
 * Holds translated speech between the network and the speaker, and keeps it from falling behind.
 *
 * The model sends sound, silence included, at the pace of real time, so a network stall would
 * delay everything after it for good. A backlog is worked off by skipping silence first and then
 * by a slightly faster [speed]; past [maxMs] the oldest part is dropped.
 *
 * Every chunk carries the epoch it was made for. After a jump in the video only the new epoch is
 * accepted, so an old scene can never reach the speaker.
 */
class JitterBuffer(
    sampleRate: Int,
    private val startMs: Int = 120,
    private val startTimeoutMs: Long = 200,
    private val skipSilenceAboveMs: Int = 250,
    private val maxMs: Int = 6_000,
    private val keepMs: Int = 3_000,
    private val silenceRms: Float = 0.005f
) {
    class Frame(val pcm: ByteArray, val epoch: Int, val rms: Float)

    private val frameBytes = sampleRate * 2 * FRAME_MS / 1_000
    private val frames = ArrayDeque<Frame>()
    private var partial = ByteArray(0)
    private var playing = false
    private var firstAt = 0L
    private var silentRun = 0
    private var fastest = false

    @get:Synchronized
    var epoch = 0
        private set

    /** How fast playback should run right now, 1 being normal. */
    @get:Synchronized
    var speed = 1f
        private set

    @get:Synchronized
    val backlogMs: Int get() = frames.size * FRAME_MS

    @Synchronized
    fun startEpoch(value: Int) {
        epoch = value
        clear()
    }

    @Synchronized
    fun clear() {
        frames.clear()
        partial = ByteArray(0)
        playing = false
        silentRun = 0
        speed = 1f
        fastest = false
    }

    @Synchronized
    fun offer(pcm: ByteArray, fromEpoch: Int, nowMs: Long): Boolean {
        if (fromEpoch != epoch) return false
        if (frames.isEmpty()) firstAt = nowMs
        val data = if (partial.isEmpty()) pcm else partial + pcm
        var start = 0
        while (data.size - start >= frameBytes) {
            val frame = data.copyOfRange(start, start + frameBytes)
            frames += Frame(frame, epoch, AudioUtils.calculateRms(frame, frame.size))
            start += frameBytes
        }
        partial = data.copyOfRange(start, data.size)
        if (backlogMs > maxMs) while (backlogMs > keepMs) frames.removeFirst()
        return true
    }

    /** The next frame to play, or null while there is nothing or too little to start with. */
    @Synchronized
    fun poll(nowMs: Long): Frame? {
        if (frames.isEmpty()) {
            playing = false
            speed = 1f
            return null
        }
        if (!playing) {
            if (backlogMs < startMs && nowMs - firstAt < startTimeoutMs) return null
            playing = true
        }
        while (backlogMs > skipSilenceAboveMs && silentRun >= KEPT_SILENT_FRAMES && isSilent(frames.first())) {
            frames.removeFirst()
        }
        updateSpeed()
        val frame = frames.removeFirst()
        silentRun = if (isSilent(frame)) silentRun + 1 else 0
        return frame
    }

    private fun isSilent(frame: Frame) = frame.rms < silenceRms

    /** Steps with hysteresis, so the voice does not keep changing pace. */
    private fun updateSpeed() {
        val backlog = backlogMs
        fastest = backlog > FAST_ABOVE_MS || (fastest && backlog > FASTER_ABOVE_MS)
        speed = when {
            fastest -> 1.2f
            backlog > FASTER_ABOVE_MS || (speed > 1f && backlog > skipSilenceAboveMs) -> 1.1f
            else -> 1f
        }
    }

    companion object {
        const val FRAME_MS = 20
        private const val FASTER_ABOVE_MS = 600
        private const val FAST_ABOVE_MS = 1_500
        /** A short breath between sentences stays, even when catching up. */
        private const val KEPT_SILENT_FRAMES = 6
    }
}
