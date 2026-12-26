/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** Follows the players of other apps through their media sessions. Used on the main thread. */
class MediaWatcher(private val context: Context, private val onJump: () -> Unit) {

    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val component = ComponentName(context, MediaAccessService::class.java)
    private val watched = mutableMapOf<MediaSession.Token, Watched>()
    private var started = false
    private var lastPlaying: MediaSession.Token? = null

    @Volatile
    private var lastPlayingAt = 0L

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { rebind(it.orEmpty()) }

    /** True while a session reports its position, so guessing from the sound is unnecessary. */
    val isFollowing: Boolean
        get() = SystemClock.elapsedRealtime() - lastPlayingAt < FOLLOWING_MS

    /** Safe to call repeatedly; the user may grant access during a session. */
    fun startIfAllowed() {
        if (!started && hasAccess(context)) {
            try {
                sessionManager.addOnActiveSessionsChangedListener(sessionsListener, component, handler)
                started = true
                rebind(sessionManager.getActiveSessions(component))
            } catch (e: SecurityException) {
                Log.w(TAG, "Media access refused: ${e.message}")
            }
        }
        if (watched.values.any { it.isPlaying }) lastPlayingAt = SystemClock.elapsedRealtime()
    }

    fun stop() {
        if (started) sessionManager.removeOnActiveSessionsChangedListener(sessionsListener)
        started = false
        watched.values.forEach { it.controller.unregisterCallback(it) }
        watched.clear()
    }

    /** True when any app has a running player of the kind that is captured. */
    fun isAnyAppPlaying(): Boolean = audioManager.activePlaybackConfigurations.any {
        it.audioAttributes.usage in CAPTURED_USAGES
    }

    /** The name of the playing app, if media access tells it. */
    fun playingAppName(): String? {
        val name = watched.values.firstOrNull { it.isPlaying }?.controller?.packageName ?: return null
        return runCatching {
            val manager = context.packageManager
            manager.getApplicationLabel(manager.getApplicationInfo(name, 0)).toString()
        }.getOrNull()
    }

    private fun rebind(controllers: List<MediaController>) {
        val tokens = controllers.map { it.sessionToken }.toSet()
        (watched.keys - tokens).forEach { token ->
            watched.remove(token)?.let { it.controller.unregisterCallback(it) }
        }
        controllers.filter { it.sessionToken !in watched }.forEach { controller ->
            val entry = Watched(controller)
            watched[controller.sessionToken] = entry
            controller.registerCallback(entry, handler)
            entry.update(controller.playbackState, controller.metadata)
        }
    }

    private inner class Watched(val controller: MediaController) : MediaController.Callback() {
        private val tracker = PlaybackTracker()
        private var hasPlayed = false
        var isPlaying = false
            private set

        override fun onPlaybackStateChanged(state: PlaybackState?) = update(state, controller.metadata)

        override fun onMetadataChanged(metadata: MediaMetadata?) = update(controller.playbackState, metadata)

        fun update(state: PlaybackState?, metadata: MediaMetadata?) {
            state ?: return
            val now = SystemClock.elapsedRealtime()
            isPlaying = state.state == PlaybackState.STATE_PLAYING
            var jumped = tracker.isJump(
                PlaybackSnapshot(
                    title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE),
                    playing = isPlaying,
                    positionMs = state.position,
                    atMs = state.lastPositionUpdateTime.takeIf { it > 0 } ?: now,
                    speed = state.playbackSpeed.takeIf { it > 0f } ?: 1f
                )
            )
            if (isPlaying) {
                hasPlayed = true
                lastPlayingAt = now
                val token = controller.sessionToken
                if (lastPlaying != null && lastPlaying != token) jumped = true
                lastPlaying = token
            }
            if (jumped && hasPlayed) onJump()
        }
    }

    companion object {
        private const val TAG = "HamAva"
        private const val FOLLOWING_MS = 10_000L
        private val CAPTURED_USAGES =
            setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)

        fun hasAccess(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(ComponentName(context, MediaAccessService::class.java))
    }
}
