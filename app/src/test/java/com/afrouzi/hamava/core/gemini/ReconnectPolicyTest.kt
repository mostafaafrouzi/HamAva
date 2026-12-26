/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {

    @Test
    fun singleInvalidKeyGivesUpAtOnce() {
        val policy = ReconnectPolicy(keyCount = 1, modelCount = 2)
        assertEquals(ReconnectAction.GiveUp(LiveFailure.KEY_INVALID), policy.onFailure(LiveFailure.KEY_INVALID))
    }

    @Test
    fun exhaustedKeyIsReplacedWithoutDelay() {
        val policy = ReconnectPolicy(keyCount = 2, modelCount = 1)
        assertEquals(ReconnectAction.Retry(0), policy.onFailure(LiveFailure.QUOTA_EXCEEDED))
        assertEquals(1, policy.keyIndex)
    }

    @Test
    fun invalidKeyIsNeverTriedAgain() {
        val policy = ReconnectPolicy(keyCount = 2, modelCount = 1)
        policy.onFailure(LiveFailure.KEY_INVALID)
        policy.onStable()
        repeat(2) {
            assertTrue(policy.onFailure(LiveFailure.QUOTA_EXCEEDED) is ReconnectAction.Retry)
            assertEquals(1, policy.keyIndex)
        }
        assertEquals(ReconnectAction.GiveUp(LiveFailure.QUOTA_EXCEEDED), policy.onFailure(LiveFailure.QUOTA_EXCEEDED))
    }

    @Test
    fun networkRetriesEndUnlessTheConnectionWasStable() {
        val policy = ReconnectPolicy(keyCount = 1, modelCount = 1)
        repeat(ReconnectPolicy.MAX_TRANSIENT_ATTEMPTS) {
            assertTrue(policy.onFailure(LiveFailure.NETWORK) is ReconnectAction.Retry)
        }
        assertEquals(ReconnectAction.GiveUp(LiveFailure.NETWORK), policy.onFailure(LiveFailure.NETWORK))
        policy.onStable()
        assertTrue(policy.onFailure(LiveFailure.NETWORK) is ReconnectAction.Retry)
    }

    @Test
    fun unavailableModelFallsBackOnce() {
        val policy = ReconnectPolicy(keyCount = 1, modelCount = 2)
        assertEquals(ReconnectAction.Retry(0), policy.onFailure(LiveFailure.MODEL_UNAVAILABLE))
        assertEquals(1, policy.modelIndex)
        assertEquals(
            ReconnectAction.GiveUp(LiveFailure.MODEL_UNAVAILABLE),
            policy.onFailure(LiveFailure.MODEL_UNAVAILABLE)
        )
    }
}
