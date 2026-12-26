/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.audio

import kotlin.math.pow
import kotlin.math.roundToInt

/** The two system volumes involved. Indexes belong to the output in use (speaker, headphones...). */
interface SystemVolumes {
    val outputId: String
    val mediaMax: Int
    val dubMax: Int
    var media: Int
    var dub: Int
    fun mediaDb(index: Int): Float
    fun dubDb(index: Int): Float
}

/** What the user had on one output, and what the app put there instead. */
data class VolumeEntry(val userMedia: Int, val setMedia: Int, val userDub: Int, val setDub: Int)

/** Must survive the death of the process. */
interface VolumeStore {
    fun load(): Map<String, VolumeEntry>
    fun save(entries: Map<String, VolumeEntry>)
}

/**
 * Sets the real loudness of the video by moving the media volume, while the dub plays on another
 * stream at the loudness the user had chosen for media.
 *
 * The user's volumes are written to [store] before anything changes, so [restore] can bring them
 * back after a crash. A volume the user has changed since then is left alone.
 */
class VideoVolumeController(
    private val volumes: SystemVolumes,
    private val store: VolumeStore,
    private val onDubGain: (Float) -> Unit
) {
    private var ratio = 1f
    private var output: String? = null
    private var entry: VolumeEntry? = null

    @get:Synchronized
    val isActive: Boolean get() = entry != null

    @Synchronized
    fun engage(videoRatio: Float) {
        ratio = videoRatio.coerceIn(0f, 1f)
        if (entry == null) {
            restore()
            begin()
        }
        apply()
    }

    @Synchronized
    fun setRatio(videoRatio: Float) {
        ratio = videoRatio.coerceIn(0f, 1f)
        if (entry != null) apply()
    }

    @Synchronized
    fun release() {
        entry = null
        output = null
        restore()
    }

    /** Call after any volume or output change that may have come from outside the app. */
    @Synchronized
    fun sync() {
        val current = entry
        if (current == null) {
            restore()
            return
        }
        if (volumes.outputId != output) {
            // The new output has its own volume; the old one is restored when it comes back.
            entry = null
            restore()
            begin()
            apply()
            return
        }
        val media = volumes.media
        val dub = volumes.dub
        if (media == current.setMedia && dub == current.setDub) return
        entry = current.copy(
            // A volume key moves the overall loudness, not the balance between video and dub.
            userMedia = (current.userMedia + media - current.setMedia).coerceIn(0, volumes.mediaMax),
            userDub = if (dub == current.setDub) current.userDub else dub
        )
        apply()
    }

    /** Puts back what an earlier session left on the current output, if anything. */
    private fun restore() {
        val id = volumes.outputId
        val entries = store.load()
        val left = entries[id] ?: return
        if (volumes.media == left.setMedia) volumes.media = left.userMedia
        if (volumes.dub == left.setDub) volumes.dub = left.userDub
        store.save(entries - id)
    }

    private fun begin() {
        output = volumes.outputId
        val media = volumes.media
        val dub = volumes.dub
        entry = VolumeEntry(media, media, dub, dub)
    }

    private fun apply() {
        val current = entry ?: return
        val media = when {
            // Below 1% the slider shows "0%", so it has to be silent.
            ratio < 0.01f || current.userMedia == 0 -> 0
            else -> (current.userMedia * ratio).roundToInt().coerceAtLeast(1)
        }
        val wantedDb = volumes.mediaDb(current.userMedia)
        // Never below the user's own level: if restoring fails, the alarm clock must still wake them.
        val dub = (current.userDub..volumes.dubMax).firstOrNull { volumes.dubDb(it) >= wantedDb }
            ?: volumes.dubMax

        val planned = current.copy(setMedia = media, setDub = dub)
        store.save(store.load() + (output!! to planned))
        if (volumes.dub != dub) volumes.dub = dub
        if (volumes.media != media) volumes.media = media

        // The system may refuse or cap a change; remember what is really there.
        val actual = planned.copy(setMedia = volumes.media, setDub = volumes.dub)
        if (actual != planned) store.save(store.load() + (output!! to actual))
        entry = actual

        val gain = if (current.userMedia == 0) 0f else 10f.pow((wantedDb - volumes.dubDb(actual.setDub)) / 20f)
        onDubGain(gain.coerceIn(0f, 1f))
    }
}
