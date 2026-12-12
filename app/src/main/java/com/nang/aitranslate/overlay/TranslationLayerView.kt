package com.nang.aitranslate.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.nang.aitranslate.capture.TranslatedBlock
import com.nang.aitranslate.data.CardAnchor
import com.nang.aitranslate.data.OverlayStyle

/**
 * Draws the translation.
 *
 * Two modes:
 *  * [OverlayStyle.INLINE] — the translated text is painted exactly on top of the
 *    original text, using the bounding boxes captured with it. This is what makes the
 *    app feel like the screen itself was translated.
 *  * [OverlayStyle.CARD] — a single floating card listing every line, for apps where
 *    overlaying the original would be unreadable (tiny fonts, images, video).
 *
 * Everything is drawn in one `onDraw`, with StaticLayouts cached per (text, width,
 * size) so re-rendering on scroll or on an LLM refinement costs almost nothing.
 */
class TranslationLayerView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    var style: OverlayStyle = OverlayStyle.INLINE
        set(v) { if (field != v) { field = v; invalidateLayouts() } }

    var anchor: CardAnchor = CardAnchor.BOTTOM
        set(v) { if (field != v) { field = v; invalidate() } }

    var opacity: Float = 0.94f
        set(v) { if (field != v) { field = v; invalidate() } }

    var textScale: Float = 1f
        set(v) { if (field != v) { field = v; invalidateLayouts() } }

    var showOriginal: Boolean = false
        set(v) { if (field != v) { field = v; invalidateLayouts() } }

    var blocks: List<TranslatedBlock> = emptyList()
        set(value) {
            field = value
            scrollOffset = 0f
            invalidateLayouts()
        }

    /** Vertical scroll of the card, so a dense screen is fully readable. */
    private var scrollOffset = 0f
    private var maxScroll = 0f
    private var lastTouchY = 0f
    private var dragging = false

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.argb(120, 255, 111, 174)
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        isSubpixelText = true
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    }
    private val originalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 255, 205, 224)
        textSize = dp(9f)
    }
    private val headerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 182, 210)
        textSize = dp(10f)
        isFakeBoldText = true
    }

    private val scrollPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val layoutCache = HashMap<String, StaticLayout>()
    private val tmpRect = RectF()
    private var cardRect = RectF()

    private fun invalidateLayouts() {
        layoutCache.clear()
        invalidate()
    }

    private fun bgColor(): Int {
        val a = (opacity.coerceIn(0.3f, 1f) * 255).toInt()
        return Color.argb(a, 38, 16, 30)
    }

    override fun onDraw(canvas: Canvas) {
        if (blocks.isEmpty()) return
        boxPaint.color = bgColor()
        when (style) {
            OverlayStyle.INLINE -> drawInline(canvas)
            OverlayStyle.CARD -> drawCard(canvas)
        }
    }

    // ------------------------------------------------------------------ inline

    private fun drawInline(canvas: Canvas) {
        for (b in blocks) {
            val r = b.source.rect
            // Expand very small boxes so the translation stays legible.
            val minH = dp(15f)
            val minW = dp(28f)
            var left = r.left.toFloat()
            var top = r.top.toFloat()
            var right = r.right.toFloat()
            var bottom = r.bottom.toFloat()
            if (bottom - top < minH) {
                val cy = (top + bottom) / 2f
                top = cy - minH / 2f; bottom = cy + minH / 2f
            }
            if (right - left < minW) {
                val cx = (left + right) / 2f
                left = cx - minW / 2f; right = cx + minW / 2f
            }
            if (left < 0f) { right -= left; left = 0f }
            if (right > width) { left -= (right - width); right = width.toFloat() }

            tmpRect.set(left - dp(2f), top - dp(1f), right + dp(2f), bottom + dp(1f))
            canvas.drawRoundRect(tmpRect, dp(3f), dp(3f), boxPaint)
            canvas.drawRoundRect(tmpRect, dp(3f), dp(3f), borderPaint)

            val padH = dp(3f)
            val availW = (tmpRect.width() - padH * 2).toInt().coerceAtLeast(8)
            val availH = tmpRect.height() - dp(2f)

            var size = (tmpRect.height() * 0.70f).coerceIn(dp(8f), dp(19f)) * textScale
            var layout = buildLayout(b.translated, availW, size)
            if (layout.height > availH && layout.height > 0) {
                val scaled = (size * (availH / layout.height.toFloat())).coerceAtLeast(dp(7f))
                if (scaled < size) {
                    size = scaled
                    layout = buildLayout(b.translated, availW, size)
                }
            }

            val ty = tmpRect.top + (tmpRect.height() - layout.height) / 2f
            canvas.save()
            canvas.translate(tmpRect.left + padH, ty)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    // -------------------------------------------------------------------- card

    private fun drawCard(canvas: Canvas) {
        val margin = dp(14f)
        val maxW = minOf(width - margin * 2, dp(560f))
        val pad = dp(12f)
        val innerW = (maxW - pad * 2).toInt()

        // Every block is laid out — nothing is silently dropped. The card scrolls when
        // the content does not fit, which is what makes dense screens usable.
        val size = dp(14f) * textScale
        val layouts = ArrayList<Pair<TranslatedBlock, StaticLayout>>(blocks.size)
        var contentH = 0f
        for (b in blocks) {
            val l = buildLayout(b.translated, innerW, size)
            layouts.add(b to l)
            contentH += l.height + dp(6f) + if (showOriginal) dp(11f) else 0f
        }

        val headerH = dp(24f)
        val wantedH = contentH + headerH + pad * 2
        // The card fills the window it was given (OverlayService sizes that window to a
        // comfortable slice of the screen in CARD mode), so the geometry never depends
        // on the content and cannot oscillate while scrolling.
        val cardH = (height - margin * 2).coerceAtLeast(dp(120f))
        maxScroll = (wantedH - cardH).coerceAtLeast(0f)
        scrollOffset = scrollOffset.coerceIn(0f, maxScroll)

        val top = margin
        val left = (width - maxW) / 2f
        cardRect.set(left, top, left + maxW, top + cardH)

        boxPaint.color = Color.argb((opacity.coerceIn(0.5f, 1f) * 255).toInt(), 40, 17, 32)
        canvas.drawRoundRect(cardRect, dp(16f), dp(16f), boxPaint)
        canvas.drawRoundRect(cardRect, dp(16f), dp(16f), borderPaint)

        var y = cardRect.top + pad
        canvas.drawText(
            "NANG · ${blocks.size} dòng",
            cardRect.left + pad, y + dp(10f), headerPaint
        )
        y += headerH

        val viewTop = y
        val viewBottom = cardRect.bottom - pad

        canvas.save()
        canvas.clipRect(cardRect.left + pad, viewTop, cardRect.right - pad, viewBottom)
        var cursor = y - scrollOffset
        for ((b, l) in layouts) {
            val lineH = l.height + dp(6f) + if (showOriginal) dp(11f) else 0f
            // Skip off-screen rows entirely: this is what keeps a 80-line card at 60 fps.
            if (cursor + lineH < viewTop) { cursor += lineH; continue }
            if (cursor > viewBottom) break
            if (showOriginal) {
                canvas.drawText(
                    TextUtils.ellipsize(b.source.text, originalPaint, innerW.toFloat(), TextUtils.TruncateAt.END).toString(),
                    cardRect.left + pad, cursor + dp(8f), originalPaint
                )
                cursor += dp(11f)
            }
            canvas.save()
            canvas.translate(cardRect.left + pad, cursor)
            l.draw(canvas)
            canvas.restore()
            cursor += l.height + dp(6f)
        }
        canvas.restore()

        // scroll indicator
        if (maxScroll > 0f) {
            val trackH = viewBottom - viewTop
            val thumbH = (trackH * (cardH / wantedH)).coerceAtLeast(dp(18f))
            val thumbY = viewTop + (trackH - thumbH) * (scrollOffset / maxScroll)
            val x = cardRect.right - dp(5f)
            scrollPaint.color = Color.argb(150, 255, 111, 174)
            canvas.drawRoundRect(
                x, thumbY, x + dp(2.5f), thumbY + thumbH,
                dp(2f), dp(2f), scrollPaint
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (style != OverlayStyle.CARD || maxScroll <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchY = event.y
                dragging = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val dy = lastTouchY - event.y
                lastTouchY = event.y
                scrollOffset = (scrollOffset + dy).coerceIn(0f, maxScroll)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------------ layout

    private fun buildLayout(text: String, width: Int, size: Float): StaticLayout {
        val key = "$width|${size.toInt()}|${if (showOriginal) 1 else 0}|$text"
        layoutCache[key]?.let { return it }
        if (layoutCache.size > 400) layoutCache.clear()
        textPaint.textSize = size
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, width.coerceAtLeast(8))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.02f)
            .setIncludePad(false)
            .setMaxLines(if (width < dp(60f)) 3 else 8)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        layoutCache[key] = layout
        return layout
    }

    fun clear() {
        blocks = emptyList()
    }
}
