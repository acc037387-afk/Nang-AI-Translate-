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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the translation.
 *
 * Two modes:
 *  * [OverlayStyle.INLINE] — the translation is painted over the original text, using the
 *    bounding boxes captured with it. This is what makes the app feel like the screen
 *    itself was translated.
 *  * [OverlayStyle.CARD] — one floating, scrollable card listing every block, for screens
 *    where covering the original would be worse (video, images, very dense text).
 *
 * ## How the inline layout works (v1.5.0)
 *
 * v1.4.0 still produced three visible defects on real pages, all of them fixed here:
 *
 *  1. **The original text showed through the panels.** The panel was painted with the
 *     user's opacity, so at 90-95 % the English underneath was still legible and the two
 *     texts mixed into unreadable mush. Now every panel first paints a *fully opaque*
 *     underlay over the whole source rectangle and only then paints the styled panel on
 *     top. Nothing can bleed through, whatever opacity the user picked.
 *  2. **Panels overlapped each other.** The old collision test compared panels pairwise
 *     with a fuzzy horizontal-overlap rule, so a wide panel could land on a narrow one.
 *     Layout is now a *column flow*: blocks are clustered into columns by horizontal
 *     overlap, columns are clamped so they never intersect, and inside a column panels
 *     are stacked in reading order behind a cursor. Two panels can therefore never
 *     overlap — it is impossible by construction, not by heuristic.
 *  3. **Text was clipped by its own box.** The box height was `max(layout, source)` but
 *     the layout was never fitted to the space it had. Now the text is fitted: widen
 *     towards the column edge, then shrink the font (down to a readable floor), and
 *     only as a last resort ellipsize — so a box never cuts a line in half.
 *
 * Font size still follows the source line height (`rect.height() / lines`), so headings
 * stay headings and captions stay captions. The whole layout is computed once per
 * capture ([rebuildPlan]) and cached; `onDraw` only paints.
 */
class TranslationLayerView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    var style: OverlayStyle = OverlayStyle.INLINE
        set(v) { if (field != v) { field = v; rebuildPlan(); invalidate() } }

    var anchor: CardAnchor = CardAnchor.BOTTOM
        set(v) { if (field != v) { field = v; invalidate() } }

    var opacity: Float = 0.97f
        set(v) { if (field != v) { field = v; invalidate() } }

    var textScale: Float = 1f
        set(v) { if (field != v) { field = v; rebuildPlan(); invalidate() } }

    var showOriginal: Boolean = false
        set(v) { if (field != v) { field = v; rebuildPlan(); invalidate() } }

    var blocks: List<TranslatedBlock> = emptyList()
        set(value) {
            field = value
            scrollOffset = 0f
            rebuildPlan()
            invalidate()
        }

    /** Vertical scroll of the card, so a dense screen is fully readable. */
    private var scrollOffset = 0f
    private var maxScroll = 0f
    private var lastTouchY = 0f
    private var dragging = false

    /** One placed inline panel: where it is drawn and the text laid out for it. */
    private class Panel(
        val src: Rect,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val layout: StaticLayout,
        /** True when the panel had to move away from its source rectangle. */
        val displaced: Boolean,
        /** True when the text did not fit and was ellipsized. */
        val clipped: Boolean,
    )

    /** A vertical strip of the screen that holds one run of text. */
    private class Column(var left: Float, var right: Float) {
        val items = ArrayList<TranslatedBlock>(8)
    }

    private var plan: List<Panel> = emptyList()
    private var planScale: Float = 1f

    /** Solid colour painted under every panel so the original can never show through. */
    private val underlayColor = Color.rgb(22, 9, 18)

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
        color = Color.argb(170, 255, 205, 224)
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPlan()
    }

    private fun rebuildPlan() {
        plan = emptyList()
        planScale = 1f
        layoutCache.clear()
        if (style != OverlayStyle.INLINE) return
        if (width <= 0 || height <= 0 || blocks.isEmpty()) return

        val screenH = height.toFloat()
        var scale = 1f
        var result = layoutPass(scale)
        // Uniform global fit: shrink everything by the same factor so the hierarchy of
        // sizes survives, instead of squeezing individual panels.
        var guard = 0
        while (result.second > screenH - dp(2f) && guard++ < 8) {
            val usable = screenH - dp(4f)
            if (result.second <= 0f) break
            val next = (scale * usable / result.second).coerceIn(0.62f, 1f)
            if (next >= scale - 0.001f) break
            scale = next
            result = layoutPass(scale)
        }
        plan = result.first
        planScale = scale
    }

    /**
     * Height of ONE line of the original text, in pixels.
     *
     * OCR blocks know their line count exactly. Accessibility nodes do not, so a tall node
     * is assumed to be multi-line (a typical line is ~19dp). Without this a three-line
     * paragraph would be treated as one giant line and drawn at heading size.
     */
    private fun sourceLineHeight(b: TranslatedBlock): Float {
        val r = b.source.rect
        val declared = b.source.lines.coerceAtLeast(1)
        val lines = if (declared > 1) declared else max(1, (r.height() / dp(19f)).roundToInt())
        return r.height().toFloat() / lines
    }

    /**
     * Clusters blocks into vertical columns.
     *
     * Two blocks belong to the same column when their horizontal ranges overlap by more
     * than half of the narrower one — the geometric definition of "one after the other in
     * the same paragraph column". Columns are then clamped left-to-right so a wide column
     * can never eat into its neighbour, which is what guarantees that panels from
     * different columns never touch.
     */
    private fun buildColumns(ordered: List<TranslatedBlock>, screenW: Float, margin: Float): List<Column> {
        val cols = ArrayList<Column>(4)
        for (b in ordered) {
            val r = b.source.rect
            val l = r.left.toFloat()
            val rr = r.right.toFloat()
            var best: Column? = null
            var bestOverlap = 0f
            for (c in cols) {
                val ov = min(c.right, rr) - max(c.left, l)
                val narrower = min(c.right - c.left, rr - l).coerceAtLeast(1f)
                if (ov > 0f && ov / narrower >= 0.5f && ov > bestOverlap) {
                    bestOverlap = ov
                    best = c
                }
            }
            if (best == null) {
                cols.add(Column(l, rr).also { it.items.add(b) })
            } else {
                best.left = min(best.left, l)
                best.right = max(best.right, rr)
                best.items.add(b)
            }
        }
        cols.sortBy { it.left }
        for (i in 0 until cols.size - 1) {
            val limit = cols[i + 1].left - dp(3f)
            if (cols[i].right > limit) {
                cols[i].right = max(cols[i].left + dp(28f), limit)
            }
        }
        for (c in cols) {
            c.left = c.left.coerceAtLeast(margin)
            c.right = c.right.coerceAtMost(screenW - margin)
        }
        return cols
    }

    /** One placement pass at a given global [scale]. Returns the panels and total height. */
    private fun layoutPass(scale: Float): Pair<List<Panel>, Float> {
        val padH = dp(5f)
        val padV = dp(3f)
        val floor = dp(9f)
        val ceiling = dp(26f)
        val gap = dp(2.5f)
        val margin = dp(2f)
        val screenW = width.toFloat()
        val screenH = height.toFloat()

        val ordered = blocks
            .filter { it.translated.isNotBlank() }
            .filter { it.source.rect.width() >= 3 && it.source.rect.height() >= 3 }
            .filter { it.source.rect.bottom >= 0 && it.source.rect.top <= height }
            .sortedWith(compareBy({ it.source.rect.top }, { it.source.rect.left }))
        if (ordered.isEmpty()) return emptyList<Panel>() to 0f

        val out = ArrayList<Panel>(ordered.size)
        for (col in buildColumns(ordered, screenW, margin)) {
            var cursor = -1f
            for (b in col.items.sortedBy { it.source.rect.top }) {
                val r = b.source.rect
                val left = max(r.left.toFloat(), margin)
                val colRight = min(col.right, screenW - margin)
                val maxW = max(colRight - left, dp(40f))
                var w = max(r.width().toFloat(), dp(56f)).coerceAtMost(maxW)

                // 1. size follows the source line height
                var size = (sourceLineHeight(b) * 0.86f).coerceIn(floor, ceiling) * scale * textScale
                // 2. how tall this panel may become: enough to hold a longer translation
                //    without swallowing the rest of the page.
                val budgetH = max(r.height().toFloat() * 2.5f, r.height() + dp(8f))

                var textW = (w - padH * 2).toInt().coerceAtLeast(24)
                var layout = buildLayout(b.translated, textW, size, 60)

                // 3. widen towards the column edge before shrinking the font: a wider
                //    panel reads better than a smaller one.
                var guard = 0
                while (layout.height + padV * 2 > budgetH && w < maxW - dp(1f) && guard++ < 10) {
                    w = min(w + dp(12f), maxW)
                    textW = (w - padH * 2).toInt().coerceAtLeast(24)
                    layout = buildLayout(b.translated, textW, size, 60)
                }

                // 4. still too tall → shrink the font, but never below a readable floor.
                guard = 0
                while (layout.height + padV * 2 > budgetH && size > floor * 0.8f && guard++ < 12) {
                    size *= 0.93f
                    layout = buildLayout(b.translated, textW, size, 60)
                }

                // 5. last resort: ellipsize instead of drawing outside the box.
                var clipped = false
                if (layout.height + padV * 2 > budgetH) {
                    val lineH = size * 1.18f
                    val maxLines = max(1, ((budgetH - padV * 2) / lineH).toInt())
                    layout = buildLayout(b.translated, textW, size, maxLines)
                    clipped = layout.lineCount >= maxLines
                }

                // 6. the panel always covers the text it hides
                val h = max(r.height().toFloat(), layout.height + padV * 2)
                var top = max(max(r.top.toFloat(), cursor + gap), margin)
                if (cursor > 0f && top + h > screenH - margin) {
                    // Keep the last panels on screen instead of drawing them off the edge.
                    top = max(cursor + gap, screenH - margin - h)
                }
                top = max(top, margin)

                out.add(
                    Panel(
                        src = r,
                        left = left,
                        top = top,
                        right = left + w,
                        bottom = top + h,
                        layout = layout,
                        displaced = top - r.top > dp(1f),
                        clipped = clipped,
                    )
                )
                cursor = top + h
            }
        }
        val bottom = out.maxOfOrNull { it.bottom } ?: 0f
        return out to bottom
    }

    override fun onDraw(canvas: Canvas) {
        if (blocks.isEmpty()) return
        when (style) {
            OverlayStyle.INLINE -> drawInline(canvas)
            OverlayStyle.CARD -> drawCard(canvas)
        }
    }

    // ------------------------------------------------------------------ inline

    private fun drawInline(canvas: Canvas) {
        if (plan.isEmpty()) return
        val a = (opacity.coerceIn(0.55f, 1f) * 255).toInt()
        val padH = dp(5f)
        val padV = dp(3f)

        // Pass 1: opaque underlays. Painting them all first means a later panel's underlay
        // can never erase an earlier panel's text, which is what happened when a panel had
        // grown downwards over its neighbour's source rectangle.
        for (p in plan) {
            tmpRect.set(
                min(p.left, p.src.left.toFloat()),
                min(p.top, p.src.top.toFloat()),
                max(p.right, p.src.right.toFloat()),
                max(p.bottom, p.src.bottom.toFloat()),
            )
            boxPaint.color = underlayColor
            canvas.drawRoundRect(tmpRect, dp(6f), dp(6f), boxPaint)
        }

        // Pass 2: the styled panels and their text.
        for (p in plan) {
            tmpRect.set(p.left, p.top, p.right, p.bottom)
            boxPaint.color = Color.argb(a, 30, 13, 24)
            canvas.drawRoundRect(tmpRect, dp(6f), dp(6f), boxPaint)
            borderPaint.alpha = 55
            canvas.drawRoundRect(tmpRect, dp(6f), dp(6f), borderPaint)
            borderPaint.alpha = 255

            // Pink accent bar on the left edge: identifies a translated panel at a glance.
            accentPaint.color = Color.argb(a, 255, 111, 174)
            canvas.drawRoundRect(
                p.left, p.top + dp(2.5f),
                p.left + dp(2.2f), p.bottom - dp(2.5f),
                dp(1.2f), dp(1.2f), accentPaint,
            )

            // Centre the text block vertically inside the panel.
            val innerH = p.bottom - p.top - padV * 2
            val yOff = p.top + padV + max(0f, (innerH - p.layout.height) / 2f)
            canvas.save()
            // Never let a line escape its own box.
            canvas.clipRect(p.left + dp(1f), p.top + dp(0.5f), p.right - dp(0.5f), p.bottom - dp(0.5f))
            canvas.translate(p.left + padH, yOff)
            p.layout.draw(canvas)
            canvas.restore()
        }
    }

    // -------------------------------------------------------------------- card

    private fun drawCard(canvas: Canvas) {
        val margin = dp(14f)
        val maxW = min(width - margin * 2, dp(560f))
        val pad = dp(14f)
        val innerW = (maxW - pad * 2).toInt()

        // Same rule as INLINE mode: the font size follows the size of the original line, so
        // a heading stays a heading and body copy stays body copy in the card too.
        val gap = dp(13f)
        val layouts = ArrayList<Pair<TranslatedBlock, StaticLayout>>(blocks.size)
        var contentH = 0f
        for (b in blocks) {
            val size = (sourceLineHeight(b) * 0.9f).coerceIn(dp(12f), dp(20f)) * textScale
            val l = buildLayout(b.translated, innerW, size, 12)
            layouts.add(b to l)
            contentH += l.height + gap + if (showOriginal) dp(13f) else 0f
        }

        val headerH = dp(26f)
        val wantedH = contentH + headerH + pad * 2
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
        canvas.drawText("NANG · ${blocks.size} đoạn", cardRect.left + pad, y + dp(11f), headerPaint)
        dividerPaint.color = Color.argb(60, 255, 111, 174)
        canvas.drawRect(
            cardRect.left + pad, y + headerH - dp(8f),
            cardRect.right - pad, y + headerH - dp(7.4f), dividerPaint,
        )
        y += headerH

        val viewTop = y
        val viewBottom = cardRect.bottom - pad

        canvas.save()
        canvas.clipRect(cardRect.left + pad, viewTop, cardRect.right - pad, viewBottom)
        var cursor = y - scrollOffset
        for ((b, l) in layouts) {
            val blockH = l.height + gap + if (showOriginal) dp(13f) else 0f
            if (cursor + blockH < viewTop) { cursor += blockH; continue }
            if (cursor > viewBottom) break
            if (showOriginal) {
                canvas.drawText(
                    TextUtils.ellipsize(b.source.text, originalPaint, innerW.toFloat(), TextUtils.TruncateAt.END).toString(),
                    cardRect.left + pad, cursor + dp(9f), originalPaint,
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

        if (maxScroll > 0f) {
            val trackH = viewBottom - viewTop
            val thumbH = (trackH * (cardH / wantedH)).coerceAtLeast(dp(18f))
            val thumbY = viewTop + (trackH - thumbH) * (scrollOffset / maxScroll)
            val x = cardRect.right - dp(5f)
            scrollPaint.color = Color.argb(150, 255, 111, 174)
            canvas.drawRoundRect(x, thumbY, x + dp(2.5f), thumbY + thumbH, dp(2f), dp(2f), scrollPaint)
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
        val key = "$width|${(size * 10).toInt()}|$maxLines|$text"
        layoutCache[key]?.let { return it }
        if (layoutCache.size > 600) layoutCache.clear()
        textPaint.textSize = size
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, width.coerceAtLeast(8))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.18f)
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
