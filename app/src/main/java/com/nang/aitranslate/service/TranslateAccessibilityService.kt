package com.nang.aitranslate.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.nang.aitranslate.NangApp
import com.nang.aitranslate.capture.AccessibilityTextSource
import com.nang.aitranslate.capture.TextBlock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * The zero-cost text source.
 *
 * Being an AccessibilityService gives us two things at once:
 *  1. the ability to read the text of whatever app is in the foreground, with exact
 *     bounding boxes, without taking a screenshot (no OCR, no lag, no permission
 *     prompt on every session);
 *  2. a reliable signal that the screen content changed, which powers auto-translate.
 *
 * We never read passwords, never read outside the visible window, and nothing leaves
 * the process.
 */
class TranslateAccessibilityService : AccessibilityService() {

    private lateinit var source: AccessibilityTextSource

    override fun onServiceConnected() {
        super.onServiceConnected()
        source = AccessibilityTextSource(this)
        instance = this
        _connected.tryEmit(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val pkg = e.packageName?.toString() ?: return
                if (pkg.startsWith("com.nang.aitranslate")) return
                _screenChanged.tryEmit(pkg)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        _connected.tryEmit(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        _connected.tryEmit(false)
        super.onDestroy()
    }

    /** Snapshot of every visible text line on screen, in screen coordinates. */
    fun captureScreen(): List<TextBlock> {
        val profile = NangApp.instance.governor.profile.value
        return runCatching { source.capture(profile) }.getOrDefault(emptyList())
    }

    companion object {
        @Volatile
        var instance: TranslateAccessibilityService? = null
            private set

        private val _screenChanged = MutableSharedFlow<String>(extraBufferCapacity = 8)
        val screenChanged: SharedFlow<String> = _screenChanged.asSharedFlow()

        private val _connected = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
        val connected: SharedFlow<Boolean> = _connected.asSharedFlow()

        fun isConnected(): Boolean = instance != null

        /** True when the user has enabled the service in system settings. */
        fun isEnabledInSettings(ctx: Context): Boolean {
            val expected = ComponentName(ctx, TranslateAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any {
                ComponentName.unflattenFromString(it) == expected
            }
        }
    }
}
