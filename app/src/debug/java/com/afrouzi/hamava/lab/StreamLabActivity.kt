/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.lab

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.concurrent.thread

/** One button that runs [StreamLab] and one that shares its report. */
class StreamLabActivity : ComponentActivity() {

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            startForegroundService(
                Intent(this, StreamLabService::class.java).putExtra(StreamLabService.EXTRA_DATA, data)
            )
        } else {
            // The volume part is still useful without playback capture.
            thread { StreamLabService.runLab(applicationContext, null) }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { requestProjection() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val help = TextView(this).apply {
            text = "هدفون را جدا کنید و در جای ساکت باشید. حدود ۳۰ ثانیه چند بوق پخش می‌شود. " +
                "در این مدت از صفحه خارج نشوید و دکمه صدا را نزنید. صدایی ذخیره نمی‌شود."
            textSize = 16f
        }
        val start = Button(this).apply {
            text = "شروع آزمایش"
            setOnClickListener { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        }
        val share = Button(this).apply {
            text = "ارسال گزارش"
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, StreamLabService.report.value)
                startActivity(Intent.createChooser(send, null))
            }
        }
        val output = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            textDirection = View.TEXT_DIRECTION_LTR
            setTextIsSelectable(true)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(help)
            addView(start)
            addView(share)
            addView(ScrollView(context).apply { addView(output) })
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left + 32, bars.top + 32, bars.right + 32, bars.bottom)
            insets
        }
        setContentView(root)

        lifecycleScope.launch {
            combine(StreamLabService.report, StreamLabService.running, ::Pair).collect { (report, running) ->
                output.text = report
                start.isEnabled = !running
                share.isEnabled = !running && report.isNotEmpty()
            }
        }
    }

    private fun requestProjection() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
        )
    }
}
