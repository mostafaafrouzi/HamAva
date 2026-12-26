/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.gemini

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParseException
import java.util.Base64

/** The parts of a server message the app acts on. */
class LiveEvent(
    val setupComplete: Boolean,
    val audio: List<ByteArray>,
    val text: String?,
    val interrupted: Boolean,
    val goAway: Boolean
)

/** Converts between Live API JSON and app data. */
class AudioChunkProcessor(
    private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()
) {
    fun toJson(message: Any): String = gson.toJson(message)

    /** Wraps 16 kHz mono PCM in a realtime input message. */
    fun buildRealtimeInputJson(pcmBuffer: ByteArray, length: Int): String {
        val bytes = if (length == pcmBuffer.size) pcmBuffer else pcmBuffer.copyOf(length)
        return gson.toJson(
            GeminiRealtimeInputMessage(
                GeminiRealtimeInput(
                    audio = GeminiAudioBlob(data = Base64.getEncoder().encodeToString(bytes))
                )
            )
        )
    }

    /** Returns null for malformed messages. */
    fun parse(json: String): LiveEvent? {
        val message = try {
            gson.fromJson(json, GeminiServerMessage::class.java)
        } catch (e: JsonParseException) {
            null
        } ?: return null
        val content = message.serverContent
        return LiveEvent(
            setupComplete = message.setupComplete != null,
            audio = content?.modelTurn?.parts.orEmpty()
                .mapNotNull { it.inlineData?.data }
                .mapNotNull(::decode),
            text = content?.outputTranscription?.text?.takeIf { it.isNotEmpty() },
            interrupted = content?.interrupted == true,
            goAway = message.goAway != null
        )
    }

    private fun decode(base64: String): ByteArray? = try {
        Base64.getMimeDecoder().decode(base64).takeIf { it.isNotEmpty() }
    } catch (e: IllegalArgumentException) {
        null
    }
}
