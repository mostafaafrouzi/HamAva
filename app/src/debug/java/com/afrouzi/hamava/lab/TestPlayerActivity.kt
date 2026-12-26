/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.lab

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * A video player stand-in for tests, driven by adb:
 * `am start -n <app>/com.afrouzi.hamava.lab.TestPlayerActivity -d <uri>` with
 * `--ez session true` for a media session, `--ez blocked true` to forbid capture as Chrome does,
 * and later `--ei seek <ms>` (`--ei gap <ms>` adds the pause of a video that has to load) or `--ez toggle true`.
 */
class TestPlayerActivity : ComponentActivity() {
    private var player: MediaPlayer? = null
    private var session: MediaSession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Test player"; textSize = 24f })
        open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val player = player
        when {
            player != null && intent.hasExtra("seek") -> {
                Log.i(TAG, "seek requested")
                val gapMs = intent.getIntExtra("gap", 0)
                if (gapMs > 0) player.pause()
                player.seekTo(intent.getIntExtra("seek", 0).toLong(), MediaPlayer.SEEK_CLOSEST)
                if (gapMs > 0) window.decorView.postDelayed({ player.start(); report() }, gapMs.toLong())
            }
            player != null && intent.hasExtra("toggle") -> {
                if (player.isPlaying) player.pause() else player.start()
                Log.i(TAG, "playing=${player.isPlaying}")
                report()
            }
            else -> open(intent)
        }
    }

    private fun open(intent: Intent) {
        close()
        val uri = intent.data ?: return
        val policy = if (intent.getBooleanExtra("blocked", false)) {
            AudioAttributes.ALLOW_CAPTURE_BY_NONE
        } else {
            AudioAttributes.ALLOW_CAPTURE_BY_ALL
        }
        if (intent.getBooleanExtra("session", false)) {
            session = MediaSession(this, TAG).apply {
                setMetadata(
                    MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "$uri").build()
                )
                isActive = true
            }
        }
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setAllowedCapturePolicy(policy).build()
            )
            setDataSource(this@TestPlayerActivity, uri)
            setOnSeekCompleteListener { report() }
            prepare()
            start()
        }
        report()
    }

    private fun report() {
        val player = player ?: return
        val state = if (player.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setState(state, player.currentPosition.toLong(), 1f, SystemClock.elapsedRealtime())
                .build()
        )
    }

    private fun close() {
        player?.release()
        player = null
        session?.release()
        session = null
    }

    override fun onDestroy() {
        close()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "HamAvaTest"
    }
}
