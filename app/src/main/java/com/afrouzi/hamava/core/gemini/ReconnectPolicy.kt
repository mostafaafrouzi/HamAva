/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import kotlin.random.Random

/** What the session should do after a failure. */
sealed interface ReconnectAction {
    /** Reconnect after [delayMs] with the current key and model of the policy. */
    data class Retry(val delayMs: Long) : ReconnectAction
    data class GiveUp(val failure: LiveFailure) : ReconnectAction
}

/**
 * Decides how to recover from each [LiveFailure].
 *
 * Attempts are only forgotten by [onStable], which the session calls once a connection has proven
 * itself. Forgetting them as soon as the socket opens would retry forever, because key and quota
 * errors arrive after a successful open. Not thread-safe: use from one thread.
 */
class ReconnectPolicy(
    private val keyCount: Int,
    private val modelCount: Int,
    private val random: Random = Random.Default
) {
    var keyIndex = 0
        private set
    var modelIndex = 0
        private set

    private val invalidKeys = mutableSetOf<Int>()
    private val exhaustedKeys = mutableSetOf<Int>()
    private var transientAttempts = 0
    private var quotaRetries = 0

    fun onStable() {
        transientAttempts = 0
        quotaRetries = 0
        exhaustedKeys.clear()
    }

    fun onFailure(failure: LiveFailure): ReconnectAction = when (failure) {
        LiveFailure.KEY_INVALID -> {
            invalidKeys += keyIndex
            if (moveToUsableKey()) ReconnectAction.Retry(0) else giveUpOnKeys()
        }

        LiveFailure.QUOTA_EXCEEDED -> {
            exhaustedKeys += keyIndex
            when {
                moveToUsableKey() -> ReconnectAction.Retry(0)
                // The per-minute quota recovers on its own, so give it a short chance.
                quotaRetries < QUOTA_DELAYS_MS.size -> {
                    exhaustedKeys.clear()
                    moveToUsableKey()
                    ReconnectAction.Retry(QUOTA_DELAYS_MS[quotaRetries++])
                }
                else -> ReconnectAction.GiveUp(LiveFailure.QUOTA_EXCEEDED)
            }
        }

        LiveFailure.MODEL_UNAVAILABLE, LiveFailure.BAD_REQUEST ->
            if (modelIndex < modelCount - 1) {
                modelIndex++
                ReconnectAction.Retry(0)
            } else {
                ReconnectAction.GiveUp(failure)
            }

        LiveFailure.REGION_UNSUPPORTED -> ReconnectAction.GiveUp(failure)

        LiveFailure.INACTIVITY -> ReconnectAction.Retry(0)

        LiveFailure.SERVER, LiveFailure.NETWORK ->
            if (transientAttempts < MAX_TRANSIENT_ATTEMPTS) {
                ReconnectAction.Retry(backoff(transientAttempts++))
            } else {
                ReconnectAction.GiveUp(failure)
            }
    }

    private fun moveToUsableKey(): Boolean {
        val next = (0 until keyCount).firstOrNull { it !in invalidKeys && it !in exhaustedKeys }
            ?: return false
        keyIndex = next
        return true
    }

    /** With no valid key left, "quota" is the more useful message if any key was merely exhausted. */
    private fun giveUpOnKeys() = ReconnectAction.GiveUp(
        if (exhaustedKeys.isNotEmpty()) LiveFailure.QUOTA_EXCEEDED else LiveFailure.KEY_INVALID
    )

    private fun backoff(attempt: Int): Long {
        val base = (BASE_DELAY_MS shl attempt).coerceAtMost(MAX_DELAY_MS)
        return base / 2 + random.nextLong(base / 2 + 1)
    }

    companion object {
        const val MAX_TRANSIENT_ATTEMPTS = 7
        private const val BASE_DELAY_MS = 500L
        private const val MAX_DELAY_MS = 10_000L
        private val QUOTA_DELAYS_MS = longArrayOf(4_000, 12_000)
    }
}
