/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.data.model

enum class AudioSourceType {
    MIC,
    SYSTEM
}

enum class DubTone(
    val id: String,
    val titleFa: String,
    val titleEn: String,
    val descriptionFa: String
) {
    COLLOQUIAL(
        "colloquial",
        "محاوره‌ای و عامیانه",
        "Casual / Colloquial",
        "مناسب فیلم، تیک‌تاک و یوتیوب با لحن صمیمی و اصطلاحات روزمره"
    ),
    FORMAL(
        "formal",
        "رسمی و آکادمیک",
        "Formal / Academic",
        "مناسب دوره‌های آموزشی، اخبار، سخنرانی و محیط‌های کاری"
    ),
    TECHNICAL(
        "technical",
        "فنی و تخصصی",
        "Technical / Engineering",
        "حفظ اصطلاحات تخصصی و تکنولوژی با ترجمه دقیق مهندسی"
    );

    companion object {
        fun fromId(id: String): DubTone {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: COLLOQUIAL
        }
    }
}

data class GeminiVoice(
    val id: String,
    val displayName: String,
    val description: String,
    val nameFa: String = displayName
) {
    companion object {
        val AOEDE = GeminiVoice("Aoede", "Aoede", "Clear, natural, warm (Female)", "آئوده (زن)")
        val CHARON = GeminiVoice("Charon", "Charon", "Deep, resonant, calm (Male)", "شارون (مرد)")
        val FENRIR = GeminiVoice("Fenrir", "Fenrir", "Strong, authorative (Male)", "فنریر (مرد)")
        val KORE = GeminiVoice("Kore", "Kore", "Friendly, energetic (Female)", "کوره (زن)")
        val PUCK = GeminiVoice("Puck", "Puck", "Playful, lively (Male)", "پوک (مرد)")
        val ZEPHYR = GeminiVoice("Zephyr", "Zephyr", "Gentle, balanced (Neutral)", "زفیر (خنثی)")

        val ALL_VOICES = listOf(AOEDE, CHARON, FENRIR, KORE, PUCK, ZEPHYR)

        fun fromId(id: String): GeminiVoice {
            return ALL_VOICES.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AOEDE
        }
    }
}

object GeminiConstants {
    const val DEFAULT_MODEL = "models/gemini-4-live-translate"
    const val PREVIOUS_DEFAULT_MODEL = "models/gemini-3.5-live-translate-preview"

    /** Only live-translate models: conversational Live models connect but do not dub. */
    val AVAILABLE_MODELS = listOf(
        DEFAULT_MODEL to "Gemini 4 Live Translate",
        PREVIOUS_DEFAULT_MODEL to "Gemini 3.5 Live Translate"
    )

    const val LIVE_API_WS_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val SAMPLE_RATE_IN = 16000
    const val SAMPLE_RATE_OUT = 24000

    /** The chunk length Google recommends for live translation. */
    const val CHUNK_MS = 100
    const val CHUNK_BYTES = (SAMPLE_RATE_IN * 2 * CHUNK_MS) / 1000
}

data class DubSettings(
    val apiKey: String = "",
    val fallbackApiKeys: List<String> = emptyList(),
    val targetLanguage: DubLanguage = DubLanguage.PERSIAN,
    val sourceLanguage: String = "auto",
    val voice: GeminiVoice = GeminiVoice.AOEDE,
    val model: String = GeminiConstants.DEFAULT_MODEL,
    val audioSource: AudioSourceType = AudioSourceType.SYSTEM,
    val appTheme: String = "system",
    val appLanguage: String = "fa",
    val dubVolumeRatio: Float = 1.0f,
    val originalAudioVolume: Float = 0.20f,
    val lowLatencyMode: Boolean = true,
    val enableFloatingOverlay: Boolean = true,
    val enableSubtitles: Boolean = true,
    val dubTone: DubTone = DubTone.COLLOQUIAL,
    val enableAec: Boolean = true,
    val silenceSuppression: Boolean = true,
    val proxyType: String = "NONE", // NONE, HTTP, SOCKS
    val proxyHost: String = "",
    val proxyPort: Int = 0
)
