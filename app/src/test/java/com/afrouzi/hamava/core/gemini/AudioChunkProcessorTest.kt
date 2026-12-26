/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioChunkProcessorTest {
    private val processor = AudioChunkProcessor()

    @Test
    fun audioIsSentInTheCurrentRealtimeField() {
        val json = processor.buildRealtimeInputJson(byteArrayOf(1, 2, 3, 4, 9, 9), 4)
        assertEquals(
            """{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000","data":"AQIDBA=="}}}""",
            json
        )
    }

    @Test
    fun audioAndSubtitleAreReadFromServerContent() {
        val event = processor.parse(
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000",
               "data":"AQIDBA=="}}]},"outputTranscription":{"text":" سلام"}}}"""
        )!!
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), event.audio.single())
        assertEquals(" سلام", event.text)
        assertFalse(event.setupComplete)
    }

    @Test
    fun controlMessagesAreRecognised() {
        assertTrue(processor.parse("""{"setupComplete":{}}""")!!.setupComplete)
        assertTrue(processor.parse("""{"goAway":{"timeLeft":"50s"}}""")!!.goAway)
        assertTrue(processor.parse("""{"serverContent":{"interrupted":true}}""")!!.interrupted)
    }

    @Test
    fun malformedMessagesAreIgnored() {
        assertNull(processor.parse("invalid json"))
        assertNull(processor.parse(""))
    }
}
