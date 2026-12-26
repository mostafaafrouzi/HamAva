/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

/**
 * Saves tokens during silence without cutting speech.
 *
 * The model translates about two seconds behind the speaker and only advances while it receives
 * audio, so silence keeps flowing for [hangoverMs] after the last voice; otherwise the end of a
 * sentence would stay stuck until someone speaks again. After that only a sparse keep-alive is sent.
 */
class SilenceGate(
    private val threshold: Float = 0.0035f,
    private val hangoverMs: Long = 4_000,
    private val keepAliveMs: Long = 5_000
) {
    private var lastVoiceAt = NEVER
    private var lastSentAt = NEVER

    fun shouldSend(rms: Float, nowMs: Long): Boolean {
        if (isVoice(rms)) lastVoiceAt = nowMs
        val send = nowMs - lastVoiceAt <= hangoverMs || nowMs - lastSentAt >= keepAliveMs
        if (send) lastSentAt = nowMs
        return send
    }

    fun isVoice(rms: Float): Boolean = rms >= threshold

    private companion object {
        const val NEVER = -1_000_000_000L
    }
}
