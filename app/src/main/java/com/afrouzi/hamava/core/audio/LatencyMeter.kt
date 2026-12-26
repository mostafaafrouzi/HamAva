/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

/**
 * Measures the delay between a word leaving the video and its translation leaving the speaker.
 *
 * The model answers with one continuous stream that runs at the pace of its input. When speech
 * starts after a quiet moment, it is clear which place in the stream belongs to which moment of
 * the video. From then on, the place being heard gives the delay at any time, so network stalls and
 * catching up show at once, during long speech too.
 */
class LatencyMeter(private val quietMs: Long = 1_000) {
    private var lastVoiceIn = NEVER
    private var lastVoiceOut = NEVER
    private var pendingStart: Long? = null
    private var receivedMs = 0L

    /** When the video played what is at the very start of the stream. */
    private var streamStart: Long? = null

    /** [atMs] is when the sound was played by the video, not when it was read. */
    @Synchronized
    fun onInput(isVoice: Boolean, atMs: Long) {
        if (!isVoice) return
        val bothWereQuiet = atMs - lastVoiceIn >= quietMs && atMs - lastVoiceOut >= quietMs
        // Speech that still waits for its reply keeps the mark, even if there was a pause after it.
        val isWaiting = pendingStart?.let { atMs - it <= MAX_PLAUSIBLE_MS } ?: false
        if (bothWereQuiet && !isWaiting) pendingStart = atMs
        lastVoiceIn = atMs
    }

    /** Takes a reply of [durationMs] and the places in it, in ms, where there is voice. */
    @Synchronized
    fun onReply(durationMs: Int, voiceAt: List<Int>, nowMs: Long) {
        val start = pendingStart
        if (start != null && voiceAt.isNotEmpty()) {
            pendingStart = null
            if (nowMs + voiceAt.first() - start in 1..MAX_PLAUSIBLE_MS) {
                streamStart = start - (receivedMs + voiceAt.first())
            }
        }
        voiceAt.lastOrNull()?.let { lastVoiceOut = nowMs + it }
        receivedMs += durationMs
    }

    /** The delay of what is heard now, with [waitingMs] of sound still on the phone. */
    @Synchronized
    fun totalMs(waitingMs: Long, nowMs: Long): Long? =
        streamStart?.let { nowMs - (it + receivedMs - waitingMs) }

    @Synchronized
    fun reset() {
        lastVoiceIn = NEVER
        lastVoiceOut = NEVER
        pendingStart = null
        streamStart = null
        receivedMs = 0
    }

    private companion object {
        const val NEVER = -1_000_000_000L
        const val MAX_PLAUSIBLE_MS = 20_000L
    }
}
