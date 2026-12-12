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

    /**
     * Height of ONE line of the original text, in pixels.
     *
     * OCR blocks know their line count exactly. Accessibility nodes do not, so a tall
     * node is assumed to be multi-line (a typical line is ~19dp). Without this a
     * three-line paragraph would be treated as one giant line and its translation would
     * be drawn at heading size.
     */
    private fun sourceLineHeight(b: TranslatedBlock): Float {
        val r = b.source.rect
        val declared = b.source.lines.coerceAtLeast(1)
        val lines = if (declared > 1) declared else maxOf(1, Math.round(r.height() / dp(19f)))
        return r.height().toFloat() / lines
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
        // Layout philosophy (v1.3.0) - the two things the previous version got wrong:
        //
        //  1. POSITION. Every panel is anchored at the exact rectangle of the text it
        //     translates. v1.2.0 pushed panels down in a global "reading order" flow,
        //     which made them drift away from their original line until you could no
        //     longer tell which translation belonged to which sentence.
        //  2. SIZE. The font size is derived from the ORIGINAL line height, so small
        //     text on screen gets a small translation and large text a large one. The
        //     visual hierarchy of the screen is preserved instead of being flattened
        //     into one uniform size.
        //
        // Panels only move when they would genuinely overlap, and then by the smallest
        // possible amount; a hairline is drawn back to the original line so the pairing
        // stays obvious even after a nudge.
        val padH = dp(6f)
        val padV = dp(3.5f)
        val screenW = width.toFloat()
        val screenH = height.toFloat()
        val minW = dp(64f)
        val floor = dp(9f)
        val ceiling = dp(30f)
        val placed = ArrayList<RectF>(blocks.size)

        val ordered = blocks.sortedWith(compareBy({ it.source.rect.top }, { it.source.rect.left }))

        for (b in ordered) {
            val r = b.source.rect
            val text = b.translated
            if (text.isBlank()) continue
            if (r.width() < 3 || r.height() < 3) continue
            if (r.bottom < 0 || r.top > height) continue

            // --- size: proportional to the original line height -----------------
            val srcLineH = sourceLineHeight(b)
            var size = (srcLineH * 0.86f).coerceIn(floor, ceiling) * textScale

            // --- horizontal extent: keep the original left edge -----------------
            var left = r.left.toFloat().coerceAtLeast(dp(2f))
            var right = r.right.toFloat().coerceAtMost(screenW - dp(2f))
            if (right - left < minW) {
                right = (left + minW).coerceAtMost(screenW - dp(2f))
                if (right - left < minW) left = (right - minW).coerceAtLeast(dp(2f))
            }
            // A translation is usually longer than its source, so the panel may grow to
            // the right before the font is allowed to shrink. Growing sideways keeps
            // the size faithful to the original; shrinking keeps it readable.
            val baseW = right - left
            val growLimit = minOf(screenW - dp(2f), left + baseW * 1.7f).coerceAtLeast(right)
            var boxW = baseW

            // Height the panel may take before the font is stepped down.
            val maxH = maxOf(r.height() * 1.8f, dp(28f))

            fun layoutFor(w: Float, sz: Float) =
                buildLayout(text, (w - padH * 2).toInt().coerceAtLeast(24), sz, 40)

            var layout = layoutFor(boxW, size)
            // 1) widen first (cheap, keeps the font size faithful to the original)
            var guardW = 0
            while (layout.height + padV * 2 > maxH && boxW < growLimit && guardW++ < 8) {
                boxW = minOf(boxW + dp(22f), growLimit)
                layout = layoutFor(boxW, size)
            }
            // 2) then shrink, never below the readability floor
            var guardS = 0
            while (layout.height + padV * 2 > maxH && size > floor && guardS++ < 80) {
                size = (size - dp(0.5f)).coerceAtLeast(floor)
                layout = layoutFor(boxW, size)
            }

            val boxH = layout.height + padV * 2
            var boxLeft = left
            var boxRight = left + boxW
            if (boxRight > screenW - dp(2f)) {
                boxRight = screenW - dp(2f)
                boxLeft = (boxRight - boxW).coerceAtLeast(dp(2f))
            }

            // --- vertical: anchored at the original top, nudged only on collision
            var top = r.top.toFloat().coerceAtLeast(dp(2f))
            var guard = 0
            while (guard++ < 32) {
                tmpRect.set(boxLeft, top, boxRight, top + boxH)
                val hit = placed.firstOrNull { RectF.intersects(it, tmpRect) } ?: break
                top = hit.bottom + dp(2f)
            }
            if (top + boxH > screenH - dp(2f)) continue   // no room: skip, do not draw off-screen

            tmpRect.set(boxLeft, top, boxRight, top + boxH)
            placed.add(RectF(tmpRect))

            // Opaque panel so the original text underneath is fully hidden.
            val a = (opacity.coerceIn(0.86f, 1f) * 255).toInt()
            boxPaint.color = Color.argb(a, 30, 13, 24)
            canvas.drawRoundRect(tmpRect, dp(6f), dp(6f), boxPaint)
            borderPaint.alpha = 60
            canvas.drawRoundRect(tmpRect, dp(6f), dp(6f), borderPaint)
            borderPaint.alpha = 255

            // Pink accent bar on the left edge: identifies a translated panel at a glance.
            accentPaint.color = Color.argb(a, 255, 111, 174)
            canvas.drawRoundRect(
                tmpRect.left, tmpRect.top + dp(2.5f),
                tmpRect.left + dp(2.2f), tmpRect.bottom - dp(2.5f),
                dp(1.2f), dp(1.2f), accentPaint
            )

            // If the panel had to be nudged down, a hairline links it back to the
            // original line so the correspondence is never lost.
            val shift = top - r.top
            if (shift > dp(5f)) {
                dividerPaint.color = Color.argb(110, 255, 111, 174)
                val cx = tmpRect.left + dp(1.1f)
                canvas.drawRect(cx - dp(0.5f), r.top.toFloat(), cx + dp(0.5f), top, dividerPaint)
            }

            canvas.save()
            canvas.translate(tmpRect.left + padH, tmpRect.top + padV)
            layout.draw(canvas)
            canvas.restore()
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
        // Same rule as INLINE mode: the font size follows the size of the original line,
        // so a heading stays a heading and body copy stays body copy in the card too.
        val gap = dp(13f)
        val layouts = ArrayList<Pair<TranslatedBlock, StaticLayout>>(blocks.size)
        var contentH = 0f
        for (b in blocks) {
            val size = (sourceLineHeight(b) * 0.86f).coerceIn(dp(11.5f), dp(20f)) * textScale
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
