/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.subtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleAssemblerTest {

    /** Pieces recorded from the real service. */
    @Test
    fun showsTheLastSentenceAboveTheCurrentOne() {
        val subtitles = SubtitleAssembler()
        val pieces = listOf("اما", " قایق توس", " روی", " تخته‌های صاف سر خورد. چسب", " ورق را به")
        val last = pieces.mapIndexed { i, piece -> subtitles.append(piece, i * 1_000L) }.last()
        assertEquals("اما قایق توس روی تخته‌های صاف سر خورد.\nچسب ورق را به", last)
    }

    @Test
    fun aLongPauseStartsANewLine() {
        val subtitles = SubtitleAssembler()
        subtitles.append("one", 1_000)
        assertEquals("one\ntwo", subtitles.append(" two", 9_000))
    }

    @Test
    fun numbersAreNotSplit() {
        assertEquals("نسخه 3.5 آمد", SubtitleAssembler().append("نسخه 3.5 آمد", 0))
    }

    @Test
    fun neverShowsMoreThanTwoLines() {
        val subtitles = SubtitleAssembler(maxLineChars = 20)
        repeat(50) { assertTrue(subtitles.append(" word$it", it * 100L).lines().size <= 2) }
    }
}
