package com.jackaroo.screencatch.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import com.jackaroo.screencatch.AppGraph
import com.jackaroo.screencatch.databinding.ActivityMainBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    private lateinit var binding: ActivityMainBinding
    private var statusJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar)
        super.onCreate(savedInstanceState)
        OverlayService.migrateRoi(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.start.setOnClickListener { begin() }
        binding.stop.setOnClickListener { end() }
        binding.autoclickSettings.setOnClickListener { DiscardClickService.openSettings(this) }
    }

    override fun onResume() {
        super.onResume()
        statusJob = CoroutineScope(Dispatchers.Main.immediate).launch {
            DiscardClickService.status.collect {
                binding.autoclickStatus.text = if (DiscardClickService.isConnected) {
                    "Служба подключена. Автоклик включается в настройках виджета."
                } else {
                    "Для автоклика включите службу «Jackaroo — автоклик» в настройках Android. Затем включите автоклик в меню ⚙ виджета."
                }
            }
        }
    }

    override fun onPause() {
        statusJob?.cancel()
        statusJob = null
        super.onPause()
    }

    private fun begin() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return
        @Suppress("DEPRECATION")
        startActivityForResult(manager.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE || resultCode != RESULT_OK || data == null) return
        val service = Intent(this, OverlayService::class.java)
            .putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(OverlayService.EXTRA_DATA, data)
        startForegroundService(service)
    }

    private fun end() {
        try {
            AppGraph.analyzer.stop()
        } finally {
            stopService(Intent(this, OverlayService::class.java))
        }
    }

    private companion object {
        const val REQ_CAPTURE = 1
    }
}
