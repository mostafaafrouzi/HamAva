/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoVolumeControllerTest {

    /** Media 0..15 and alarm 1..7, both spanning -50..0 dB, with separate indexes per output. */
    private class FakeVolumes : SystemVolumes {
        override var outputId = "speaker"
        val mediaByOutput = mutableMapOf("speaker" to 10, "bt" to 6)
        val dubByOutput = mutableMapOf("speaker" to 2, "bt" to 2)
        var beforeChange: () -> Unit = {}
        override val mediaMax = 15
        override val dubMax = 7
        override var media: Int
            get() = mediaByOutput.getValue(outputId)
            set(value) { beforeChange(); mediaByOutput[outputId] = value }
        override var dub: Int
            get() = dubByOutput.getValue(outputId)
            set(value) { beforeChange(); dubByOutput[outputId] = value }
        override fun mediaDb(index: Int) = (index / 15f - 1) * 50
        override fun dubDb(index: Int) = (index / 7f - 1) * 50
    }

    private class FakeStore : VolumeStore {
        var entries = emptyMap<String, VolumeEntry>()
        override fun load() = entries
        override fun save(entries: Map<String, VolumeEntry>) { this.entries = entries }
    }

    private val volumes = FakeVolumes()
    private val store = FakeStore()
    private var gain = -1f
    private fun controller() = VideoVolumeController(volumes, store) { gain = it }

    @Test
    fun ratioMovesOnlyTheVideo() {
        val controller = controller()
        controller.engage(0f)
        assertEquals(0, volumes.media)
        val dub = volumes.dub
        val dubGain = gain
        listOf(0.004f to 0, 0.01f to 1, 0.2f to 2, 0.5f to 5, 1f to 10).forEach { (ratio, expected) ->
            controller.setRatio(ratio)
            assertEquals(expected, volumes.media)
            assertEquals(dub, volumes.dub)
            assertEquals(dubGain, gain, 0f)
        }
    }

    @Test
    fun dubIsAsLoudAsTheUsersMediaVolume() {
        controller().engage(0f)
        val dubDb = volumes.dubDb(volumes.dub) + 20 * kotlin.math.log10(gain)
        assertEquals(volumes.mediaDb(10), dubDb, 0.01f)
    }

    @Test
    fun alarmIsNeverLowered() {
        volumes.dub = 7
        controller().engage(0f)
        assertEquals(7, volumes.dub)
        assertTrue(gain < 1f)
    }

    @Test
    fun releaseBringsBothVolumesBack() {
        val controller = controller()
        controller.engage(0f)
        controller.setRatio(0.4f)
        controller.release()
        assertEquals(10, volumes.media)
        assertEquals(2, volumes.dub)
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun userVolumesAreStoredBeforeAnythingChanges() {
        volumes.beforeChange = {
            val entry = store.entries.getValue("speaker")
            assertEquals(10, entry.userMedia)
            assertEquals(2, entry.userDub)
            volumes.beforeChange = {}
        }
        controller().engage(0f)
    }

    @Test
    fun newProcessUndoesACrashedSession() {
        controller().engage(0f)
        controller().sync()
        assertEquals(10, volumes.media)
        assertEquals(2, volumes.dub)
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun volumeTheUserFixedAfterACrashIsKept() {
        controller().engage(0f)
        volumes.media = 4
        controller().sync()
        assertEquals(4, volumes.media)
        assertEquals(2, volumes.dub)
    }

    @Test
    fun volumeKeyMovesTheOverallLoudness() {
        val controller = controller()
        controller.engage(0f)
        val before = volumes.dubDb(volumes.dub) + 20 * kotlin.math.log10(gain)
        volumes.media = 1
        controller.sync()
        assertEquals("the video stays muted", 0, volumes.media)
        val after = volumes.dubDb(volumes.dub) + 20 * kotlin.math.log10(gain)
        assertTrue(after > before)
        controller.release()
        assertEquals(11, volumes.media)
    }

    @Test
    fun ownChangesAreNotMistakenForTheUsers() {
        val controller = controller()
        controller.engage(0.2f)
        repeat(3) { controller.sync() }
        controller.release()
        assertEquals(10, volumes.media)
    }

    @Test
    fun eachOutputGetsItsOwnVolumeBack() {
        val controller = controller()
        controller.engage(0f)
        volumes.outputId = "bt"
        controller.sync()
        assertEquals(0, volumes.media)
        controller.release()
        assertEquals(6, volumes.media)
        // Headphones are removed after the session.
        volumes.outputId = "speaker"
        controller.sync()
        assertEquals(10, volumes.media)
        assertEquals(2, volumes.dub)
    }

    @Test
    fun mutedPhoneStaysMuted() {
        volumes.media = 0
        controller().engage(0.5f)
        assertEquals(0, volumes.media)
        assertEquals(0f, gain, 0f)
    }
}
