/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

import kotlin.math.abs

/**
 * Guesses seeks from the sound alone, for users who have not granted media access.
 *
 * A player that seeks empties its buffer: the sound is cut off mid-wave into digital silence and
 * returns a moment later, after 10 ms for a local file or much longer for a stream. Recorded
 * silence is different, because it fades out first; Android's own fade before a cut is shorter than
 * [FADE_STRETCHES]. A pause begins like a seek, so the dub is only
 * held at first and plays to its end if the sound does not return soon.
 */
class CutDetector(
    sampleRate: Int,
    private val channels: Int,
    cutPeak: Float = 0.004f,
    private val maxJumps: Int = 3,
    private val jumpWindowMs: Long = 20_000,
    private val restMs: Long = 60_000
) {
    enum class Event { HOLD, RELEASE, JUMP }

    private val perMs = sampleRate / 1_000
    private val threshold = (cutPeak * Short.MAX_VALUE).toInt()
    private val jumps = ArrayDeque<Long>()
    private var restUntil = 0L

    private var zeroFrames = 0L
    private var abrupt = false
    private var held = false

    /** The loudest sample of each of the latest stretches of 5 ms, in a ring. */
    private val peaks = IntArray(FADE_STRETCHES + BODY_STRETCHES)
    private var newest = 0
    private var framesInNewest = 0

    /** Takes interleaved 16-bit PCM that ends at [nowMs]. */
    fun onSlice(pcm: ByteArray, length: Int, nowMs: Long): Event? {
        var event: Event? = null
        val frameBytes = channels * 2
        for (start in 0..length - frameBytes step frameBytes) {
            var loudest = 0
            for (at in start until start + frameBytes step 2) {
                loudest = maxOf(loudest, abs((pcm[at + 1].toInt() shl 8) or (pcm[at].toInt() and 0xFF)))
            }
            if (loudest == 0) {
                if (zeroFrames++ == 0L) abrupt = wasLoudUntilNow()
            } else {
                if (zeroFrames >= MIN_GAP_MS * perMs) event = onSoundReturned(nowMs) ?: event
                zeroFrames = 0
                measure(loudest)
            }
        }
        return event ?: onGapGrowing()
    }

    private fun measure(loudest: Int) {
        peaks[newest] = maxOf(peaks[newest], loudest)
        if (++framesInNewest >= STRETCH_MS * perMs) {
            newest = (newest + 1) % peaks.size
            peaks[newest] = 0
            framesInNewest = 0
        }
    }

    private fun wasLoudUntilNow(): Boolean {
        var end = 0
        var body = 0
        for (age in peaks.indices) {
            val peak = peaks[(newest - age + peaks.size) % peaks.size]
            if (age < FADE_STRETCHES) end = maxOf(end, peak) else body = maxOf(body, peak)
        }
        return end >= threshold && end >= body * MIN_END_TO_BODY
    }

    private fun onSoundReturned(nowMs: Long): Event? {
        val wasHeld = held
        held = false
        peaks.fill(0)
        framesInNewest = 0
        if (abrupt && zeroFrames <= MAX_GAP_MS * perMs && nowMs >= restUntil) {
            // Games and stuttering players cut their sound all the time. Dubbing must survive that.
            jumps += nowMs
            while (nowMs - jumps.first() > jumpWindowMs) jumps.removeFirst()
            if (jumps.size <= maxJumps) return Event.JUMP
            restUntil = nowMs + restMs
            jumps.clear()
        }
        return if (wasHeld) Event.RELEASE else null
    }

    private fun onGapGrowing(): Event? {
        val gapMs = zeroFrames / perMs
        return when {
            held && gapMs >= PAUSE_AFTER_MS -> { held = false; Event.RELEASE }
            abrupt && !held && gapMs in HOLD_AFTER_MS until PAUSE_AFTER_MS -> { held = true; Event.HOLD }
            else -> null
        }
    }

    private companion object {
        const val STRETCH_MS = 5
        const val FADE_STRETCHES = 5
        const val BODY_STRETCHES = 20
        const val MIN_END_TO_BODY = 0.35f
        const val MIN_GAP_MS = 8L
        const val HOLD_AFTER_MS = 40L
        const val PAUSE_AFTER_MS = 700L
        /** By then the model has finished the old scene anyway. */
        const val MAX_GAP_MS = 4_000L
    }
}
