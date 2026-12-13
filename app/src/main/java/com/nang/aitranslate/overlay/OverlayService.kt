package com.nang.aitranslate.overlay

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.nang.aitranslate.NangApp
import com.nang.aitranslate.R
import com.nang.aitranslate.capture.FrameDiffer
import com.nang.aitranslate.capture.BlockPalette
import com.nang.aitranslate.capture.Palette
import com.nang.aitranslate.capture.PaletteSampler
import com.nang.aitranslate.capture.ScreenCaptureService
import com.nang.aitranslate.capture.TextBlock
import com.nang.aitranslate.capture.TextUtils
import com.nang.aitranslate.capture.TranslatedBlock
import com.nang.aitranslate.core.Notifications
import com.nang.aitranslate.data.CardAnchor
import com.nang.aitranslate.data.EngineMode
import com.nang.aitranslate.data.OverlayStyle
import com.nang.aitranslate.service.TranslateAccessibilityService
import com.nang.aitranslate.translate.LangGuard
import com.nang.aitranslate.translate.Languages
import com.nang.aitranslate.translate.OcrScript
import com.nang.aitranslate.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hosts the floating bubble and the translation layer, and owns the whole
 * capture → translate → render pipeline at runtime.
 */
class OverlayService : Service() {

    companion object {
        @Volatile
        var running: Boolean = false
            private set

        private val _status = MutableStateFlow<String?>(null)
        val status: StateFlow<String?> = _status.asStateFlow()

        private val _lastLatency = MutableStateFlow(0L)
        val lastLatency: StateFlow<Long> = _lastLatency.asStateFlow()

        fun start(ctx: Context) {
            val i = Intent(ctx, OverlayService::class.java)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, OverlayService::class.java)) }
        }

        /** Used by the quick-settings tile and the home screen button. */
        fun triggerTranslate(ctx: Context) {
            if (!running) start(ctx)
            val i = Intent(ctx, OverlayService::class.java).setAction(ACTION_TRANSLATE)
            runCatching { ctx.startService(i) }
        }

        const val ACTION_TRANSLATE = "com.nang.aitranslate.TRANSLATE"
        const val ACTION_CLEAR = "com.nang.aitranslate.CLEAR"

        /** Hard ceiling for one translation pass so the bubble never spins forever. */
        private const val TRANSLATE_TIMEOUT_MS = 20_000L

        /** How long to wait for a fresh frame once the overlay has been hidden. */
        private const val FRAME_TIMEOUT_MS = 700L

    /** Line height, in OCR-input pixels, below which ML Kit starts mis-reading glyphs. */
    private const val MIN_OCR_LINE_PX = 17f

    /** Hard ceiling on how far a screenshot may be enlarged before recognition. */
    private const val MAX_OCR_UPSCALE = 2f
    }

    private lateinit var wm: WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app by lazy { NangApp.instance }

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var layer: TranslationLayerView? = null
    private var layerParams: WindowManager.LayoutParams? = null
    private var menu: View? = null
    private var menuParams: WindowManager.LayoutParams? = null

    private var job: Job? = null
    private var autoJob: Job? = null
    private val differ = FrameDiffer()

    /** Script of the last successful OCR pass — avoids re-trying all models every time. */
    @Volatile
    private var lastScript: OcrScript? = null

    /** Page colours from the most recent frame, reused when a fresh grab is not possible. */
    private var lastPalette: Palette = Palette.DEFAULT

    /** Per-block colours from the last capture, so a static screen keeps its real colours. */
    private var lastBlockPalettes: List<BlockPalette> = emptyList()

    /**
     * Median height, in **original screen pixels**, of a visual line in the last OCR pass.
     *
     * ML Kit needs roughly 16 px of glyph height to separate characters reliably; below
     * that it starts confusing `rn`/`m`, `l`/`I`, `0`/`O` and simply dropping accents,
     * which is what produced the unreadable strings the user reported. Knowing the height
     * lets the next pass render the screenshot *larger* instead of handing the recogniser
     * the same unreadable input again.
     */
    @Volatile
    private var lastLineHeightPx: Float = 0f

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * density).roundToInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(Notifications.ID_BUBBLE, Notifications.bubble(this))
        if (!running) {
            running = true
            if (Settings.canDrawOverlays(this)) addBubble()
            observeSettings()
            startAutoLoop()
        }
        when (intent?.action) {
            ACTION_TRANSLATE -> translateNow()
            ACTION_CLEAR -> clearOverlay()
        }
        return START_STICKY
    }

    // ------------------------------------------------------------------ bubble

    private fun bubbleWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    @SuppressLint("ClickableViewAccessibility")
    private fun addBubble() {
        if (bubble != null) return
        val s = app.prefs.current
        val size = dp(s.bubbleSizeDp.toFloat())
        val view = BubbleView(this)
        val lp = WindowManager.LayoutParams(
            size, size,
            bubbleWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (s.bubbleX < 0) resources.displayMetrics.widthPixels - size - dp(6f) else s.bubbleX
            y = s.bubbleY
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f
        var startX = 0; var startY = 0
        var dragging = false
        var downAt = 0L

        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = lp.x; startY = lp.y
                    dragging = false
                    downAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        snapToEdge(lp, size)
                        runCatching { wm.updateViewLayout(view, lp) }
                        app.prefs.saveBubblePosition(lp.x, lp.y)
                    } else if (System.currentTimeMillis() - downAt > 450) {
                        if (app.prefs.current.hapticFeedback) {
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        toggleMenu()
                    } else {
                        if (app.prefs.current.hapticFeedback) {
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        }
                        translateNow()
                    }
                    true
                }
                else -> false
            }
        }

        bubble = view
        bubbleParams = lp
        runCatching { wm.addView(view, lp) }
    }

    private fun snapToEdge(lp: WindowManager.LayoutParams, size: Int) {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val margin = dp(6f)
        lp.x = if (lp.x + size / 2 < screenW / 2) margin else screenW - size - margin
        lp.y = lp.y.coerceIn(dp(24f), max(dp(24f), screenH - size - dp(48f)))
    }

    private fun removeBubble() {
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        bubbleParams = null
    }

    // ------------------------------------------------------------------- layer

    private fun ensureLayer(): TranslationLayerView {
        layer?.let { return it }
        val v = TranslationLayerView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            bubbleWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        applyLayerSettings(v)
        runCatching { wm.addView(v, lp) }
        layer = v
        layerParams = lp
        return v
    }

    private fun applyLayerSettings(v: TranslationLayerView) {
        val s = app.prefs.current
        v.style = s.overlayStyle
        v.anchor = s.cardAnchor
        v.opacity = s.overlayOpacity / 100f
        v.textScale = s.textScale / 100f
        v.showOriginal = s.showOriginal
        applyLayerWindow(v, s.overlayStyle, s.cardAnchor)
    }

    /**
     * The translation layer is a full-screen, non-touchable pass-through window in
     * INLINE mode. In CARD mode it must accept touches (the card scrolls) so it is
     * shrunk to a comfortable slice of the screen and anchored where the user asked —
     * that way the rest of the screen stays usable.
     */
    private fun applyLayerWindow(v: TranslationLayerView, style: OverlayStyle, anchor: CardAnchor) {
        val lp = layerParams ?: return
        val screenH = resources.displayMetrics.heightPixels
        val screenW = resources.displayMetrics.widthPixels
        val cardH = (screenH * 0.62f).roundToInt()

        val newW: Int
        val newH: Int
        val newGravity: Int
        val newFlags: Int

        if (style == OverlayStyle.CARD) {
            newW = screenW
            newH = cardH
            newGravity = when (anchor) {
                CardAnchor.TOP -> Gravity.TOP or Gravity.START
                CardAnchor.CENTER -> Gravity.CENTER_VERTICAL or Gravity.START
                CardAnchor.BOTTOM -> Gravity.BOTTOM or Gravity.START
            }
            newFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        } else {
            newW = WindowManager.LayoutParams.MATCH_PARENT
            newH = WindowManager.LayoutParams.MATCH_PARENT
            newGravity = Gravity.TOP or Gravity.START
            newFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        }

        if (lp.width == newW && lp.height == newH && lp.gravity == newGravity && lp.flags == newFlags) return
        lp.width = newW
        lp.height = newH
        lp.gravity = newGravity
        lp.flags = newFlags
        runCatching { wm.updateViewLayout(v, lp) }
        v.requestLayout()
    }

    private fun clearOverlay() {
        layer?.blocks = emptyList()
        layer?.let { runCatching { wm.removeView(it) } }
        layer = null
        layerParams = null
        app.pipeline.releaseLlm(force = false)
    }

    // ------------------------------------------------------------------ engine

    private fun translateNow() {
        // A second tap must always do something: cancel the in-flight pass and start
        // over instead of silently ignoring the user (the old behaviour made the bubble
        // feel dead on dense screens where a pass could take several seconds).
        job?.cancel()
        job = scope.launch {
            val bubbleView = bubble ?: return@launch
            bubbleView.state = BubbleView.State.BUSY
            _status.value = "Đang đọc màn hình…"
            val started = System.currentTimeMillis()
            try {
                val view = ensureLayer()
                applyLayerSettings(view)

                // Capture with the overlay hidden. The overlay is an ordinary window, so a
                // screen capture contains it; reading it back and translating it is what
                // produced stacked text and words like "Cpulpu".
                var sampled = PaletteSampler.Result(Palette.DEFAULT, emptyList())
                val capture = withOverlayHidden { mark ->
                    val c = withContext(Dispatchers.Default) { gatherBlocks(mark) }
                    if (c.blocks.isNotEmpty()) {
                        sampled = withContext(Dispatchers.Default) { samplePalette(c.blocks, mark) }
                    }
                    c
                }
                if (capture.blocks.isEmpty()) {
                    bubbleView.flashError()
                    val msg = capture.reason ?: "Không tìm thấy chữ trên màn hình"
                    _status.value = msg
                    toast(if (capture.hint != null) "$msg\n${capture.hint}" else msg)
                    return@launch
                }
                val blocks = capture.blocks
                _status.value = "Đang dịch ${blocks.size} dòng…"
                val s = app.prefs.current
                // Read the page's real colours so the overlay can paint itself invisible
                // instead of stamping dark boxes onto a light article.
                view.palette = sampled.page
                view.blockPalettes = sampled.blocks
                val result = withTimeoutOrNull(TRANSLATE_TIMEOUT_MS) {
                    app.pipeline.translateBlocks(
                        blocks = blocks,
                        sourceLang = s.sourceLang,
                        targetLang = s.targetLang,
                        mode = s.engineMode,
                        allowLlm = s.llmEnabled,
                    ) { partial ->
                        scope.launch {
                            view.blocks = partial
                            _lastLatency.value = System.currentTimeMillis() - started
                        }
                    }
                }
                if (result == null) {
                    _status.value = "Hết thời gian chờ — thử lại hoặc chọn ít chữ hơn"
                } else {
                    _status.value = null
                }
                _lastLatency.value = System.currentTimeMillis() - started
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                bubbleView.flashError()
                _status.value = t.message ?: "Lỗi dịch"
                toast(t.message ?: "Lỗi dịch")
            } finally {
                bubbleView.state = BubbleView.State.IDLE
            }
        }
    }

    /** Result of a capture attempt, including *why* it failed when it did. */
    private data class CaptureResult(
        val blocks: List<TextBlock>,
        val reason: String? = null,
        val hint: String? = null,
    )

    /**
     * Samples the page's background and text colour from a fresh frame.
     *
     * Works for both capture paths: even when the text came from the accessibility tree,
     * a frame is grabbed purely to learn the colours. Any failure returns the light-page
     * default, which is the common case on the web.
     */
    private fun samplePalette(blocks: List<TextBlock>, sinceNanos: Long): PaletteSampler.Result {
        val cached = PaletteSampler.Result(lastPalette, lastBlockPalettes)
        if (!ScreenCaptureService.isRunning()) return cached
        val frame = runCatching { ScreenCaptureService.acquireFrameAfter(sinceNanos, 400) }
            .getOrNull() ?: return cached
        return try {
            PaletteSampler.analyse(frame, blocks)
        } finally {
            runCatching { frame.recycle() }
        }
    }

    /**
     * Runs [block] with the translation layer invisible to the compositor.
     *
     * The overlay is a `TYPE_APPLICATION_OVERLAY` window, so MediaProjection captures it
     * along with the page. Every capture therefore used to read back the app's own
     * Vietnamese output, translate that, and draw a second layer on top of the first:
     * half-erased English, doubled Vietnamese, and OCR noise such as "PRUNEL-LEE" where
     * two languages overlapped. Hiding the layer for the duration of the capture is the
     * only correct fix, because it removes the feedback loop at its source.
     *
     * The timestamp [mark] is taken *before* hiding, so the caller can insist on a frame
     * composited after the overlay was gone instead of accepting a stale one.
     */
    private suspend fun <T> withOverlayHidden(block: suspend (Long) -> T): T {
        val v = layer
        if (v == null || v.blocks.isEmpty()) return block(0L)
        val mark = ScreenCaptureService.mark()
        v.visibility = View.INVISIBLE
        try {
            // Give the compositor time to publish at least one frame without us.
            delay(90)
            return block(mark)
        } finally {
            v.visibility = View.VISIBLE
            v.invalidate()
        }
    }

    /**
     * Fastest available source first: accessibility tree → screen capture + OCR.
     *
     * A tree walk that returns only junk (numbers, single characters, icon labels) is
     * treated as a miss and handed over to OCR, because canvas-rendered apps expose
     * exactly that kind of noise instead of real sentences.
     */
    private suspend fun gatherBlocks(sinceNanos: Long = 0L): CaptureResult {
        val s = app.prefs.current
        if (TranslateAccessibilityService.isConnected()) {
            val blocks = TranslateAccessibilityService.instance?.captureScreen().orEmpty()
                .filter { keep(it, s.targetLang) }
            if (isUsable(blocks)) return CaptureResult(blocks)
        }
        if (!s.ocrFallback) {
            return CaptureResult(
                emptyList(),
                reason = "Không đọc được chữ",
                hint = "Bật \"Chụp màn hình\" trong mục Nguồn đọc màn hình để đọc các app vẽ bằng canvas.",
            )
        }
        if (!ScreenCaptureService.isRunning()) {
            return CaptureResult(
                emptyList(),
                reason = "Chưa bật quyền chụp màn hình",
                hint = "Mở app → mục \"Nguồn đọc màn hình\" → cấp quyền Chụp màn hình, rồi thử lại.",
            )
        }
        val ocr = ocrBlocks(sinceNanos).filter { keep(it, s.targetLang) }
        if (ocr.isEmpty()) {
            return CaptureResult(
                emptyList(),
                reason = "Không tìm thấy chữ trên màn hình",
                hint = "Thử cuộn tới chỗ có chữ, hoặc chọn đúng ngôn ngữ nguồn thay vì \"Tự động\".",
            )
        }
        return CaptureResult(ocr)
    }

    /**
     * Drops blocks that must never be translated.
     *
     * Two kinds: text that is already in the target language (which is what the app's own
     * overlay reads as, and what used to be fed back into the engine) and blocks that carry
     * no words at all.
     */
    private fun keep(b: TextBlock, targetLang: String): Boolean {
        if (LangGuard.isNoise(b.text)) return false
        if (LangGuard.alreadyTarget(b.text, targetLang)) return false
        return true
    }

    /**
     * True when the accessibility result actually looks like readable text rather than
     * the handful of stray labels a canvas app leaks.
     */
    private fun isUsable(blocks: List<TextBlock>): Boolean {
        if (blocks.isEmpty()) return false
        var letters = 0
        var words = 0
        for (b in blocks) {
            for (ch in b.text) if (ch.isLetter()) letters++
            if (b.text.count { it == ' ' } > 0 || b.text.length >= 4) words++
        }
        return letters >= 6 && words >= 1
    }

    /**
     * Chooses the scale factor for the bitmap handed to OCR.
     *
     * Two rules, in order:
     *
     *  1. **Never down-scale more than the pixel budget forces.** The old code capped the
     *     *longest edge* at 960/1280/1600 px, which on a 1080x2400 phone means a 0.53x
     *     reduction: 12 px captions arrived at the recogniser 6 px tall and came back as
     *     noise. Budgeting total pixels lets a normal phone screen through untouched.
     *  2. **Up-scale when the last pass found only small text.** The target is 17 px of
     *     line height, which is where ML Kit's Latin model stops confusing glyphs. The
     *     factor is capped at 2x and the result still has to fit the pixel budget.
     */
    private fun ocrScale(frame: Bitmap, profile: com.nang.aitranslate.core.DeviceProfile): Float {
        val px = frame.width.toLong() * frame.height.toLong()
        var scale = if (px > profile.maxOcrPixels) {
            sqrt(profile.maxOcrPixels.toDouble() / px.toDouble()).toFloat()
        } else 1f

        val lineH = lastLineHeightPx
        if (lineH > 0f) {
            val rendered = lineH * scale
            if (rendered < MIN_OCR_LINE_PX) {
                // Clamp the boost to what the pixel budget can afford instead of refusing
                // it outright: a partial boost still lifts small text above the threshold,
                // and on a low-tier phone the budget is the only thing that ever said no.
                val byBudget = sqrt((profile.maxOcrPixels * 2.0) / px.toDouble()).toFloat()
                val boost = (MIN_OCR_LINE_PX / rendered)
                    .coerceAtMost(MAX_OCR_UPSCALE)
                    .coerceAtMost(byBudget.coerceAtLeast(1f))
                scale *= boost
            }
        }
        return scale.coerceIn(0.45f, MAX_OCR_UPSCALE)
    }

    private suspend fun ocrBlocks(sinceNanos: Long = 0L): List<TextBlock> =
        withContext(Dispatchers.Default) {
        val frame: Bitmap = ScreenCaptureService.acquireFrameAfter(sinceNanos, FRAME_TIMEOUT_MS)
            ?: return@withContext emptyList()
        val profile = app.governor.profile.value
        val scale = ocrScale(frame, profile)
        val scaled = if (scale < 0.999f || scale > 1.001f) {
            Bitmap.createScaledBitmap(
                frame,
                (frame.width * scale).roundToInt().coerceAtLeast(1),
                (frame.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else frame

        val sourceLang = app.prefs.current.sourceLang
        val raw = if (sourceLang == "auto") {
            // The screen script is unknown: let the engine try every bundled model.
            app.ocr.recognizeAuto(scaled, maxBlocks = profile.maxBlocks, preferred = lastScript)
        } else {
            val script = Languages.scriptFor(sourceLang)
            app.ocr.recognize(scaled, script, allowFallback = true, maxBlocks = profile.maxBlocks)
        }
        if (raw.isNotEmpty()) {
            lastScript = TextUtils.guessScript(raw.joinToString(" ") { it.text })
            // Remember how tall a line of this screen actually is, in original pixels, so
            // the next pass can render it big enough for the recogniser to read.
            val heights = raw.map { it.rect.height().toFloat() / it.lines.coerceAtLeast(1) }
                .filter { it > 0f }
                .sorted()
            if (heights.isNotEmpty()) lastLineHeightPx = heights[heights.size / 2] / scale
        }

        val out = if (scale < 0.999f) {
            val inv = 1f / scale
            raw.map {
                it.copy(
                    rect = Rect(
                        (it.rect.left * inv).roundToInt(),
                        (it.rect.top * inv).roundToInt(),
                        (it.rect.right * inv).roundToInt(),
                        (it.rect.bottom * inv).roundToInt()
                    )
                )
            }
        } else raw

        // Learn the page colours while the frame is still alive: on a static screen the
        // screen-capture pipeline produces no new frames, so grabbing one later would
        // simply time out.
        runCatching { PaletteSampler.analyse(frame, out) }.getOrNull()?.let { r ->
            lastPalette = r.page
            lastBlockPalettes = r.blocks
        }

        if (scaled !== frame) runCatching { scaled.recycle() }
        runCatching { frame.recycle() }
        out
    }

    // -------------------------------------------------------------- auto mode

    private fun startAutoLoop() {
        autoJob?.cancel()
        autoJob = scope.launch {
            var lastText = ""
            TranslateAccessibilityService.screenChanged.collect {
                val s = app.prefs.current
                if (!s.autoTranslate) return@collect
                delay(app.governor.profile.value.autoDebounceMs)
                if (job?.isActive == true) return@collect
                val blocks = withContext(Dispatchers.Default) { gatherBlocks() }.blocks
                val signature = blocks.joinToString("|") { it.text }
                if (signature.isBlank() || signature == lastText) return@collect
                lastText = signature
                translateNow()
            }
        }

        // Fallback polling when there is no accessibility service but screen capture is on.
        scope.launch {
            while (isActive) {
                delay(900)
                val s = app.prefs.current
                if (!s.autoTranslate || TranslateAccessibilityService.isConnected()) continue
                if (!ScreenCaptureService.isRunning() || job?.isActive == true) continue
                // Compare the *page*, not the page plus our own overlay, otherwise the
                // overlay's own pixels count as a change and the loop never settles.
                val frame = withOverlayHidden { mark ->
                    withContext(Dispatchers.Default) { ScreenCaptureService.acquireFrameAfter(mark, 300) }
                } ?: continue
                if (differ.changed(frame, 700)) translateNow()
            }
        }
    }

    private fun observeSettings() {
        scope.launch {
            app.prefs.state.collect { s ->
                if (s.bubbleEnabled && bubble == null && Settings.canDrawOverlays(this@OverlayService)) addBubble()
                if (!s.bubbleEnabled && bubble != null) removeBubble()
                bubble?.let { b ->
                    bubbleParams?.let { lp ->
                        val size = dp(s.bubbleSizeDp.toFloat())
                        if (lp.width != size) {
                            lp.width = size; lp.height = size
                            runCatching { wm.updateViewLayout(b, lp) }
                        }
                    }
                }
                layer?.let { applyLayerSettings(it) }
            }
        }
    }

    // -------------------------------------------------------------------- menu

    private fun toggleMenu() {
        if (menu != null) { hideMenu(); return }
        val s = app.prefs.current
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(Color.parseColor("#F02A1724"))
                setStroke(dp(1f), Color.parseColor("#66FF6FAE"))
            }
        }

        fun item(label: String, onClick: () -> Unit) {
            val tv = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 14f
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                isClickable = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(12f).toFloat()
                    setColor(Color.TRANSPARENT)
                }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
            container.addView(tv)
        }

        val target = Languages.get(s.targetLang)
        item("${target?.flag ?: "🌐"}  Dịch sang: ${target?.native ?: s.targetLang}") {
            val idx = Languages.priority.indexOf(s.targetLang)
            val next = Languages.priority[(idx + 1).mod(Languages.priority.size)]
            app.prefs.update { it.copy(targetLang = next) }
            hideMenu(); toggleMenu()
        }
        item(
            when (s.engineMode) {
                EngineMode.FAST -> "⚡ Chế độ: Nhanh (NMT)"
                EngineMode.HYBRID -> "✨ Chế độ: Kết hợp (NMT + AI)"
                EngineMode.SMART -> "🧠 Chế độ: AI thông minh"
            }
        ) {
            val next = when (s.engineMode) {
                EngineMode.FAST -> EngineMode.HYBRID
                EngineMode.HYBRID -> EngineMode.SMART
                EngineMode.SMART -> EngineMode.FAST
            }
            app.prefs.update { it.copy(engineMode = next) }
            hideMenu(); toggleMenu()
        }
        item(if (s.overlayStyle == OverlayStyle.INLINE) "🖼 Kiểu: Đè lên chữ gốc" else "🃏 Kiểu: Thẻ nổi") {
            app.prefs.update {
                it.copy(overlayStyle = if (s.overlayStyle == OverlayStyle.INLINE) OverlayStyle.CARD else OverlayStyle.INLINE)
            }
            hideMenu()
        }
        item(if (s.autoTranslate) "🔁 Tự động dịch: BẬT" else "🔁 Tự động dịch: TẮT") {
            app.prefs.update { it.copy(autoTranslate = !s.autoTranslate) }
            hideMenu()
        }
        item("🧹 Xoá bản dịch") { hideMenu(); clearOverlay() }
        item("⚙️ Cài đặt") {
            hideMenu()
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        }
        item("⏹ Tắt nút nổi") {
            hideMenu()
            app.prefs.update { it.copy(bubbleEnabled = false) }
            stopSelf()
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            bubbleWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val b = bubbleParams
            val screenW = resources.displayMetrics.widthPixels
            val screenH = resources.displayMetrics.heightPixels
            x = ((b?.x ?: 0) + (b?.width ?: 0) / 2 - dp(110f)).coerceIn(dp(8f), max(dp(8f), screenW - dp(232f)))
            y = ((b?.y ?: 0) + (b?.height ?: 0) + dp(8f)).coerceIn(dp(8f), max(dp(8f), screenH - dp(360f)))
        }
        menu = container
        menuParams = lp
        runCatching { wm.addView(container, lp) }
    }

    private fun hideMenu() {
        menu?.let { runCatching { wm.removeView(it) } }
        menu = null
        menuParams = null
    }

    private fun toast(msg: String) {
        runCatching { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroy() {
        running = false
        _status.value = null
        job?.cancel()
        autoJob?.cancel()
        hideMenu()
        clearOverlay()
        removeBubble()
        scope.cancel()
        super.onDestroy()
    }
}
