package com.nang.aitranslate.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nang.aitranslate.NangApp
import com.nang.aitranslate.capture.ScreenCaptureService
import com.nang.aitranslate.overlay.OverlayService
import com.nang.aitranslate.service.TranslateAccessibilityService

class MainActivity : ComponentActivity() {

    private lateinit var projectionLauncher: ActivityResultLauncher<Intent>
    private lateinit var notificationLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as NangApp

        projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                runCatching {
                    ContextCompat.startForegroundService(
                        this,
                        ScreenCaptureService.startIntent(this, result.resultCode, data)
                    )
                }
            }
        }
        notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            NangTheme {
                val settings by app.prefs.state.collectAsStateWithLifecycle()
                HomeScreen(
                    settings = settings,
                    onUpdate = { block -> app.prefs.update(block) },
                    onRequestProjection = { requestProjection() },
                    onOpenAccessibility = { openAccessibility() },
                    onOpenOverlayPermission = { openOverlayPermission() },
                    onToggleBubble = { enable -> toggleBubble(enable) },
                    onStopCapture = { ScreenCaptureService.stop(this) },
                )
            }
        }
    }

    private fun requestProjection() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        runCatching { projectionLauncher.launch(mpm.createScreenCaptureIntent()) }
    }

    private fun openAccessibility() {
        val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(i) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun openOverlayPermission() {
        val i = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(i) }
    }

    private fun toggleBubble(enable: Boolean) {
        val app = application as NangApp
        if (enable) {
            if (!Settings.canDrawOverlays(this)) {
                openOverlayPermission()
                return
            }
            app.prefs.update { it.copy(bubbleEnabled = true) }
            OverlayService.start(this)
        } else {
            app.prefs.update { it.copy(bubbleEnabled = false) }
            OverlayService.stop(this)
        }
    }

    override fun onResume() {
        super.onResume()
        (application as NangApp).prefs.reload()
    }
}
