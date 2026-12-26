/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.subtitle

/**
 * Joins the small text pieces streamed by the model into live captions of at most two lines: the
 * last finished line and the one being spoken. Not thread-safe.
 */
class SubtitleAssembler(
    private val maxLineChars: Int = 90,
    private val newLineGapMs: Long = 2_500
) {
    private var previous = ""
    private val current = StringBuilder()
    private var lineFinished = false
    private var lastPieceAt = 0L

    /** Adds a piece and returns the text that should be on screen now. */
    fun append(piece: String, nowMs: Long): String {
        if (nowMs - lastPieceAt > newLineGapMs) lineFinished = true
        lastPieceAt = nowMs
        var start = 0
        for (i in piece.indices) {
            val next = piece.getOrNull(i + 1)
            if (piece[i] in SENTENCE_END && (next == null || next.isWhitespace())) {
                add(piece.substring(start, i + 1))
                lineFinished = true
                start = i + 1
            }
        }
        if (start < piece.length) add(piece.substring(start))
        return listOf(previous, current.toString().trim()).filter { it.isNotEmpty() }.joinToString("\n")
    }

    fun clear() {
        previous = ""
        current.clear()
        lineFinished = false
    }

    private fun add(text: String) {
        if (text.isBlank()) return
        val tooLong = current.length + text.length > maxLineChars && text.first().isWhitespace()
        if (current.isNotBlank() && (lineFinished || tooLong)) {
            previous = current.toString().trim()
            current.clear()
        }
        lineFinished = false
        current.append(text)
    }

    private companion object {
        val SENTENCE_END = setOf('.', '!', '?', '؟', '…', '。', '！', '？', '۔', '।')
    }
}
