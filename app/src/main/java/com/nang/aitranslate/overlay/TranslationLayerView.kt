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
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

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
        // Blocks are laid out top-to-bottom in reading order and pushed apart when they
        // would collide. The previous version drew every block at its exact original
        // rectangle, so on a dense screen the boxes stacked on top of each other and the
        // text shrank to 7dp to fit — that is what made it unreadable.
        val gap = dp(4f)
        val padH = dp(7f)
        val padV = dp(4f)
        val screenBottom = height - dp(6f)
        var flowBottom = dp(2f)

        for (b in blocks) {
            val r = b.source.rect

            var left = r.left.toFloat().coerceAtLeast(dp(3f))
            var right = r.right.toFloat().coerceAtMost(width - dp(3f))
            // A one-word OCR box is too narrow to hold a translation; widen it so the
            // text has room to breathe instead of wrapping into a vertical sliver.
            val minW = dp(96f)
            if (right - left < minW) {
                right = (left + minW).coerceAtMost(width - dp(3f))
                if (right - left < minW) left = (right - minW).coerceAtLeast(dp(3f))
            }

            var top = r.top.toFloat().coerceAtLeast(dp(2f))
            if (top < flowBottom + gap) top = flowBottom + gap
            if (top > screenBottom - dp(20f)) break   // no room left, stop cleanly

            val availW = (right - left).toInt().coerceAtLeast(24)

            // Readable floor of 12dp. Below that the text is technically present but
            // impossible to read, which defeats the point of the overlay.
            val baseSize = (r.height() * 0.78f).coerceIn(dp(12f), dp(19f)) * textScale
            val room = (screenBottom - top).coerceAtLeast(dp(24f))

            var size = baseSize
            var layout = buildLayout(b.translated, availW, size, 6)
            // If the block is taller than the space it has, step the size down — but
            // never past the floor, and stop as soon as it fits.
            while (layout.height + padV * 2 > room && size > dp(12f)) {
                size = (size - dp(0.5f)).coerceAtLeast(dp(12f))
                layout = buildLayout(b.translated, availW, size, 6)
            }

            val boxH = layout.height + padV * 2
            tmpRect.set(left, top, right, top + boxH)

            // Opaque enough to fully hide the original text underneath; a translucent
            // panel over live text is the other half of "hard to read".
            val a = (opacity.coerceIn(0.88f, 1f) * 255).toInt()
            boxPaint.color = Color.argb(a, 30, 13, 24)
            canvas.drawRoundRect(tmpRect, dp(7f), dp(7f), boxPaint)
            borderPaint.alpha = 70
            canvas.drawRoundRect(tmpRect, dp(7f), dp(7f), borderPaint)
            borderPaint.alpha = 255

            // Pink accent bar: makes it obvious at a glance which text is translated.
            accentPaint.color = Color.argb(a, 255, 111, 174)
            canvas.drawRoundRect(
                tmpRect.left, tmpRect.top + dp(3f),
                tmpRect.left + dp(2.5f), tmpRect.bottom - dp(3f),
                dp(1.5f), dp(1.5f), accentPaint
            )

            canvas.save()
            canvas.translate(tmpRect.left + padH, tmpRect.top + padV)
            layout.draw(canvas)
            canvas.restore()

            flowBottom = tmpRect.bottom
        }
    }

    // -------------------------------------------------------------------- card

    private fun drawCard(canvas: Canvas) {
        val margin = dp(14f)
        val maxW = minOf(width - margin * 2, dp(560f))
        val pad = dp(14f)
        val innerW = (maxW - pad * 2).toInt()

        // Every block is laid out — nothing is silently dropped. The card scrolls when
        // the content does not fit, which is what makes dense screens usable.
        val size = dp(15.5f) * textScale
        val gap = dp(13f)
        val layouts = ArrayList<Pair<TranslatedBlock, StaticLayout>>(blocks.size)
        var contentH = 0f
        for (b in blocks) {
            val l = buildLayout(b.translated, innerW, size, 12)
            layouts.add(b to l)
            contentH += l.height + gap + if (showOriginal) dp(13f) else 0f
        }

        val headerH = dp(26f)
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

        boxPaint.color = Color.argb((opacity.coerceIn(0.5f, 1f) * 255).toInt(), 34, 15, 27)
        canvas.drawRoundRect(cardRect, dp(18f), dp(18f), boxPaint)
        canvas.drawRoundRect(cardRect, dp(18f), dp(18f), borderPaint)

        var y = cardRect.top + pad
        canvas.drawText(
            "NANG · ${blocks.size} đoạn",
            cardRect.left + pad, y + dp(11f), headerPaint
        )
        // Hairline under the header separates chrome from content.
        dividerPaint.color = Color.argb(60, 255, 111, 174)
        canvas.drawRect(
            cardRect.left + pad, y + headerH - dp(8f),
            cardRect.right - pad, y + headerH - dp(7.4f), dividerPaint
        )
        y += headerH

        val viewTop = y
        val viewBottom = cardRect.bottom - pad

        canvas.save()
        canvas.clipRect(cardRect.left + pad, viewTop, cardRect.right - pad, viewBottom)
        var cursor = y - scrollOffset
        for ((b, l) in layouts) {
            val blockH = l.height + gap + if (showOriginal) dp(13f) else 0f
            // Skip off-screen rows entirely: this is what keeps a 80-line card at 60 fps.
            if (cursor + blockH < viewTop) { cursor += blockH; continue }
            if (cursor > viewBottom) break
            if (showOriginal) {
                canvas.drawText(
                    TextUtils.ellipsize(b.source.text, originalPaint, innerW.toFloat(), TextUtils.TruncateAt.END).toString(),
                    cardRect.left + pad, cursor + dp(9f), originalPaint
                )
                cursor += dp(13f)
            }
            canvas.save()
            canvas.translate(cardRect.left + pad, cursor)
            l.draw(canvas)
            canvas.restore()
            cursor += l.height + gap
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

    private fun buildLayout(text: String, width: Int, size: Float, maxLines: Int = 8): StaticLayout {
        val key = "$width|${size.toInt()}|$maxLines|$text"
        layoutCache[key]?.let { return it }
        if (layoutCache.size > 400) layoutCache.clear()
        textPaint.textSize = size
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, width.coerceAtLeast(8))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            // 1.22 line spacing: the old 1.02 crammed lines together, which is a large
            // part of why the result read as a wall of text.
            .setLineSpacing(0f, 1.22f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        layoutCache[key] = layout
        return layout
    }

    fun clear() {
        blocks = emptyList()
    }
}
