/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import com.afrouzi.hamava.data.model.DubLanguage
import com.afrouzi.hamava.data.model.DubSettings
import com.afrouzi.hamava.data.model.DubTone

/** Builds the first message of a Live API session. */
object LiveSetupFactory {

    fun create(settings: DubSettings, model: String): GeminiLiveSetupMessage = GeminiLiveSetupMessage(
        setup = GeminiSetupConfig(
            model = model,
            generationConfig = GeminiGenerationConfig(
                responseModalities = listOf("AUDIO"),
                speechConfig = GeminiSpeechConfig(
                    voiceConfig = GeminiVoiceConfig(
                        prebuiltVoiceConfig = GeminiPrebuiltVoiceConfig(voiceName = settings.voice.id)
                    )
                ),
                translationConfig = GeminiTranslationConfig(
                    targetLanguageCode = settings.targetLanguage.apiCode
                )
            ),
            systemInstruction = GeminiSystemInstruction(
                parts = listOf(GeminiPartText(text = instruction(settings)))
            ),
            outputAudioTranscription = if (settings.enableSubtitles) emptyMap() else null
        )
    )

    /** The instruction must name the same language as the translation config, or it is ignored. */
    internal fun instruction(settings: DubSettings): String = buildString {
        val language = settings.targetLanguage.nameEn
        append("Translate the speech you hear into $language as a professional dubbing artist. ")
        append(toneInstruction(settings.dubTone, language))
        if (settings.targetLanguage == DubLanguage.PERSIAN) append(persianHint(settings.dubTone))
        if (settings.lowLatencyMode) {
            append(" Translate in short phrases as the speech arrives instead of waiting for full sentences.")
        }
        append(" Keep the speaker's emotion and energy. Say only the translation.")
    }

    private fun toneInstruction(tone: DubTone, language: String): String = when (tone) {
        DubTone.COLLOQUIAL ->
            "Use natural, everyday spoken $language and translate slang into its natural equivalent."
        DubTone.FORMAL ->
            "Use formal, eloquent and grammatically careful $language."
        DubTone.TECHNICAL ->
            "Use professional $language and keep established technical terms in their usual form."
    }

    private fun persianHint(tone: DubTone): String = when (tone) {
        DubTone.COLLOQUIAL -> " (فارسی محاوره‌ای)"
        DubTone.FORMAL -> " (فارسی رسمی و فصیح)"
        DubTone.TECHNICAL -> " (فارسی تخصصی)"
    }
}
