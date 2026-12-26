/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import com.afrouzi.hamava.data.model.DubLanguage
import com.afrouzi.hamava.data.model.DubSettings
import com.afrouzi.hamava.data.model.DubTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSetupFactoryTest {
    private val processor = AudioChunkProcessor()

    @Test
    fun instructionNamesOnlyTheChosenLanguage() {
        for (language in DubLanguage.SUPPORTED_LANGUAGES - DubLanguage.PERSIAN) {
            for (tone in DubTone.entries) {
                val text = LiveSetupFactory.instruction(DubSettings(targetLanguage = language, dubTone = tone))
                assertTrue(text.contains(language.nameEn))
                assertFalse("$language: $text", text.contains("Persian") || text.contains("فارسی"))
            }
        }
    }

    @Test
    fun subtitlesAreRequestedOnlyWhenEnabled() {
        fun json(enabled: Boolean) =
            processor.toJson(LiveSetupFactory.create(DubSettings(enableSubtitles = enabled), "models/m"))
        assertTrue(json(true).contains(""""outputAudioTranscription":{}"""))
        assertFalse(json(false).contains("outputAudioTranscription"))
    }

    @Test
    fun regionalLanguageCodesAreSent() {
        val setup = LiveSetupFactory.create(DubSettings(targetLanguage = DubLanguage.CHINESE), "models/m")
        assertEquals("zh-Hans", setup.setup.generationConfig.translationConfig?.targetLanguageCode)
    }
}
