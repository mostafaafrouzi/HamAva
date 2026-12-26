/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.service

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.afrouzi.hamava.MainActivity
import com.afrouzi.hamava.R
import com.afrouzi.hamava.data.model.AudioSourceType
import com.afrouzi.hamava.domain.repository.SettingsRepositoryInterface
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MicTileService : TileService() {

    @Inject
    lateinit var settingsRepository: SettingsRepositoryInterface

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()

        val isRunning = DubForegroundService.isServiceRunning.value
        if (isRunning) {
            val stopIntent = Intent(this, DubForegroundService::class.java).apply {
                action = DubForegroundService.ACTION_STOP
            }
            startService(stopIntent)
        } else {
            // Android 14 only lets a visible app start using the microphone.
            openActivityAndCollapse(MainActivity.startDubbingIntent(this, AudioSourceType.MIC))
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val isRunning = DubForegroundService.isServiceRunning.value
        val settings = settingsRepository.getSettingsSnapshot()

        if (isRunning && settings.audioSource == AudioSourceType.MIC) {
            tile.state = Tile.STATE_ACTIVE
            tile.subtitle = getString(R.string.status_active)
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.subtitle = getString(R.string.status_ready)
        }
        tile.updateTile()
    }
}
