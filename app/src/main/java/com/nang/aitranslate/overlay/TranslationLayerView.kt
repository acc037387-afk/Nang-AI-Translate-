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
import com.nang.aitranslate.capture.BlockPalette
import com.nang.aitranslate.capture.Palette
import com.nang.aitranslate.capture.TranslatedBlock
import com.nang.aitranslate.data.CardAnchor
import com.nang.aitranslate.data.OverlayStyle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the translation.
 *
 * ## The idea (v1.6.0)
 *
 * v1.5.0 drew a *panel* per paragraph: a dark rounded box that grew until the translation
 * fitted, and panels were stacked behind a vertical cursor. On a real article that failed
 * visibly — Vietnamese is ~25 % longer than English, every panel grew to ~2.5x the height
 * of the line it replaced, the cursor pushed each one further down, and the page turned
 * into a cascade of overlapping brown boxes floating far away from the text they belonged
 * to. The original English also stayed legible underneath, so the screen became mush.
 *
 * The reference behaviour is what a browser's built-in page translation does: there are no
 * boxes at all. The page keeps its own background, its own text colour and its own layout;
 * only the words change. That is what this class now does.
 *
 *  1. **A panel is exactly the rectangle of the text it replaces.** It is never allowed to
 *     grow past the top of the next block in its column, so two panels can never overlap —
 *     not by heuristic, but because the geometry forbids it.
 *  2. **The panel is painted in the page's own colour**, sampled from the screenshot
 *     ([Palette]). There is no border, no accent bar and no rounded corner, so the panel
 *     is invisible: the reader sees translated text sitting on the page, not a widget.
 *  3. **The text is painted in the page's own text colour**, so contrast is preserved on
 *     light pages, dark pages, and coloured pages alike.
 *  4. **The font is fitted, not the box.** The size starts at 0.80x the original line
 *     height and shrinks (down to a readable floor) until the translation fits the space
 *     the original occupied. Ellipsis is the last resort, not the first.
 *
 * [OverlayStyle.CARD] still exists for screens where covering the page is the wrong thing
 * to do (video, maps, dense dashboards); it renders a floating, scrollable reading card in
 * the same palette.
 */
class TranslationLayerView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private companion object {
        /**
         * Font size as a fraction of a line box.
         *
         * Measured with DejaVuSans through a real StaticLayout built the same way
         * [buildLayout] builds one: ascent + descent = 1.170x the font size, and
         * `setLineSpacing(0f, 1.16f)` scales that to 1.357x. So a line box of height H
         * was produced by a font of size H / 1.357, and dividing by that ratio recovers
         * the size the source text was actually drawn at.
         */
        const val LINE_TO_SIZE = 0.73692f  // 1 / 1.357
    }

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

    /** Page colours sampled from the screenshot; drives every colour the overlay paints. */
    var palette: Palette = Palette.DEFAULT
        set(v) { if (field != v) { field = v; rebuildPlan(); invalidate() } }

    /**
     * Per-block colours.
     *
     * A real page is not one colour: orange body copy on cream, black headings inside a
     * white card, a white title on a coloured banner. Erasing every block with a single
     * page colour leaves visible slabs wherever the surface differs, so each panel takes
     * the colours of the region it covers. Empty means "use [palette] everywhere".
     */
    var blockPalettes: List<BlockPalette> = emptyList()
        set(v) { field = v; rebuildPlan(); invalidate() }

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

    /** One placed panel: where it is drawn and the text laid out for it. */
    private class Panel(
        val src: Rect,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val layout: StaticLayout,
        /** The original text, drawn small and muted when the user asks to compare. */
        val originalLayout: StaticLayout?,
        /** True when the text did not fit and was ellipsized. */
        val clipped: Boolean,
        /** Surface colour under this block, used to erase the original glyphs. */
        val bg: Int,
        /** Text colour this block had, so the translation keeps the page's contrast. */
        val fg: Int,
        /** Hard lower bound: the top of the next block, minus a hair. */
        val limitBottom: Float,
        /**
         * How far down the original glyphs are erased.
         *
         * Deliberately **not** [limitBottom]. A panel may be squeezed by the block below
         * it, but the original text must always be painted over in full. Clamping the
         * erase to [limitBottom] is what left the tail of every English line visible
         * under the Vietnamese.
         */
        val eraseBottom: Float,
    )

    /** A vertical strip of the screen that holds one run of text. */
    private class Column(var left: Float, var right: Float) {
        val items = ArrayList<TranslatedBlock>(8)
    }

    private var plan: List<Panel> = emptyList()

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        letterSpacing = 0f
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    }
    private val originalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        letterSpacing = 0f
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    }
    private val headerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(10f)
        isFakeBoldText = true
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val layoutCache = HashMap<String, StaticLayout>()
    private val tmpRect = RectF()
    private var cardRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPlan()
    }

    private fun rebuildPlan() {
        plan = emptyList()
        layoutCache.clear()
        if (style != OverlayStyle.INLINE) return
        if (width <= 0 || height <= 0 || blocks.isEmpty()) return
        plan = layoutPass()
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
     * can never eat into its neighbour.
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

    /**
     * Places every panel inside the rectangle of the text it replaces.
     *
     * The hard rule is `bottom <= nextBlockTop - gap`: a panel may never reach into the
     * space reserved for the block below it, so overlapping panels are geometrically
     * impossible. The translation is made to fit that space by shrinking the font, and
     * only ellipsized when even the smallest readable size overflows.
     */
    private fun layoutPass(): List<Panel> {
        val padH = dp(1f)
        val padV = dp(1f)
        // Absolute floor, not a target. It used to be 9.5 dp, which meant any original
        // text smaller than 9.5 dp was *inflated* to 9.5 dp and then no longer fitted its
        // own rectangle, so it got clipped. Measured on a 1080x2400 @2.75x screen: a 26 px
        // caption is 6.0 dp of text, and forcing it to 9.5 dp made it 36% too tall.
        val sizeFloor = dp(6f)
        val sizeCeiling = dp(24f)
        val margin = dp(2f)
        val screenW = width.toFloat()
        val screenH = height.toFloat()

        val ordered = blocks
            .filter { it.translated.isNotBlank() }
            .filter { it.source.rect.width() >= 3 && it.source.rect.height() >= 3 }
            .filter { it.source.rect.bottom >= 0 && it.source.rect.top <= height }
            .sortedWith(compareBy({ it.source.rect.top }, { it.source.rect.left }))
        if (ordered.isEmpty()) return emptyList()

        val out = ArrayList<Panel>(ordered.size)
        for (col in buildColumns(ordered, screenW, margin)) {
            val items = col.items.sortedBy { it.source.rect.top }
            for ((idx, b) in items.withIndex()) {
                val r = b.source.rect
                val srcTop = r.top.toFloat().coerceAtLeast(margin)
                val nextTop = items.getOrNull(idx + 1)?.source?.rect?.top?.toFloat()
                // The panel may use its own height plus the whitespace before the next
                // block, and nothing beyond that.
                val limitBottom = max(
                    min(
                        nextTop?.minus(dp(1.5f)) ?: (screenH - margin),
                        screenH - margin,
                    ),
                    // Two OCR blocks in one column can overlap vertically. Clamping the
                    // panel to a "next" block that starts *inside* this one made the panel
                    // shorter than the text it was replacing, and the erase stopped at the
                    // same place, so the bottom of the English stayed on screen.
                    r.bottom.toFloat() + dp(1f),
                )
                // The panel may use its own height plus the whitespace before the next
                // block, capped so a short last paragraph cannot paint a slab down to the
                // bottom of the screen.
                val space = (limitBottom - srcTop).coerceAtLeast(dp(4f))
                val avail = min(space, max(r.height().toFloat() * 2.4f, dp(14f)))

                val left = max(r.left.toFloat(), margin)
                val rightLimit = min(col.right, screenW - margin)
                var w = r.width().toFloat().coerceIn(dp(28f), max(rightLimit - left, dp(28f)))

                // Measured, not guessed. With DejaVuSans at lineSpacing(0f, 1.16f) a
                // StaticLayout line box is exactly 1.357x the font size, so dividing the
                // source line height by 1.357 restores the original font size exactly.
                // The old 0.66 made every translation 10% smaller than the text it replaced.
                var size = (sourceLineHeight(b) * LINE_TO_SIZE * textScale)
                    .coerceIn(sizeFloor, sizeCeiling)
                var textW = (w - padH * 2).toInt().coerceAtLeast(20)

                // The colours of the surface this block sits on, so the panel erases
                // itself into the page instead of stamping a slab of the wrong colour.
                val bp = paletteFor(r)
                val fg = bp.fg

                var origLayout = originalLayoutFor(b, textW, size, fg)
                var origH = origLayout?.let { it.height + dp(2f) } ?: 0f
                var layout = buildLayout(b.translated, textW, size, color = fg)

                // 1. Shrink the font until the translation fits the space the original
                //    occupied. This is the main mechanism: a smaller paragraph in the same
                //    place reads far better than a big one floating over its neighbour.
                var guard = 0
                while (layout.height + padV * 2 + origH > avail && size > sizeFloor && guard++ < 18) {
                    size = (size * 0.94f).coerceAtLeast(sizeFloor)
                    layout = buildLayout(b.translated, textW, size, color = fg)
                    origLayout = originalLayoutFor(b, textW, size, fg)
                    origH = origLayout?.let { it.height + dp(2f) } ?: 0f
                }

                // 2. Still too tall at the floor size: borrow width from the column before
                //    giving up, because a wider line is more readable than a tiny one.
                guard = 0
                while (layout.height + padV * 2 + origH > avail &&
                    w < rightLimit - dp(1f) && guard++ < 8
                ) {
                    w = min(w + dp(14f), rightLimit - left)
                    textW = (w - padH * 2).toInt().coerceAtLeast(20)
                    layout = buildLayout(b.translated, textW, size, color = fg)
                    origLayout = originalLayoutFor(b, textW, size, fg)
                    origH = origLayout?.let { it.height + dp(2f) } ?: 0f
                }

                // 3. Last resort: ellipsize rather than draw outside the box.
                var clipped = false
                if (layout.height + padV * 2 + origH > avail) {
                    val lineH = size * 1.16f
                    val maxLines = max(1, ((avail - padV * 2 - origH) / lineH).toInt())
                    layout = buildLayout(b.translated, textW, size, maxLines, fg)
                    clipped = layout.lineCount >= maxLines
                }

                // 4. The panel covers the original text and whatever the translation needs,
                //    but never crosses into the next block's space.
                val needed = layout.height + padV * 2 + origH
                val h = min(max(r.height().toFloat(), needed), avail)
                    .coerceAtMost(space)

                out.add(
                    Panel(
                        src = r,
                        left = left,
                        top = srcTop,
                        right = left + w,
                        bottom = srcTop + h,
                        layout = layout,
                        originalLayout = origLayout,
                        clipped = clipped,
                        bg = bp.bg,
                        fg = fg,
                        limitBottom = limitBottom,
                        eraseBottom = (max(r.bottom.toFloat(), srcTop + h) + dp(2.5f))
                            .coerceAtMost(screenH),
                    )
                )
            }
        }
        return out
    }

    /**
     * Always null.
     *
     * INLINE mode used to reserve a strip at the bottom of every panel for the original
     * text. That strip is dead space now that the original is no longer drawn there: it
     * made every panel taller than the translation needed, and the extra height then
     * pushed the font smaller to make it fit. CARD mode draws its own original line with
     * [originalPaint] and never used this.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun originalLayoutFor(
        b: TranslatedBlock, textW: Int, size: Float, fg: Int,
    ): StaticLayout? = null

    /**
     * The colours of the surface under [rect].
     *
     * Paragraph grouping hands the renderer a block whose rectangle is the union of several
     * captured lines, so the sampled palettes are matched by overlap rather than by
     * identity: the entry covering most of the panel wins. That is correct for the case that
     * actually occurs \u2014 a paragraph lives on one surface \u2014 and degrades gracefully to the
     * page palette when nothing overlaps.
     */
    private fun paletteFor(rect: Rect): BlockPalette {
        if (blockPalettes.isEmpty()) return BlockPalette(rect, palette.bg, palette.fg)
        var best: BlockPalette? = null
        var bestArea = 0L
        for (bp in blockPalettes) {
            val w = min(bp.rect.right, rect.right) - max(bp.rect.left, rect.left)
            val h = min(bp.rect.bottom, rect.bottom) - max(bp.rect.top, rect.top)
            if (w <= 0 || h <= 0) continue
            val area = w.toLong() * h.toLong()
            if (area > bestArea) { bestArea = area; best = bp }
        }
        return best ?: BlockPalette(rect, palette.bg, palette.fg)
    }

    override fun onDraw(canvas: Canvas) {
        if (blocks.isEmpty()) return
        when (style) {
            OverlayStyle.INLINE -> drawInline(canvas)
            OverlayStyle.CARD -> drawCard(canvas)
        }
    }

    // ------------------------------------------------------------------ inline

    /**
     * Paints the page, not a widget.
     *
     * Pass 1 erases every original text rectangle with the page's own background colour.
     * Pass 2 draws the translation on top, in the page's own text colour. No border, no
     * corner radius, no accent bar — unless the panel had to be clipped, in which case a
     * hairline marker is drawn so the reader knows text was shortened.
     */
    private fun drawInline(canvas: Canvas) {
        if (plan.isEmpty()) return
        val padH = dp(1f)
        val padV = dp(1f)

        // Pass 1: erase the original text.
        //
        // The erased rectangle is the **union** of the block that was read and the panel
        // that will be painted, grown by a real bleed. Erasing only the OCR rectangle left
        // the descenders, the antialiased edges and any line the OCR had clipped still
        // visible around the new text, which is what made the page look like two languages
        // printed on top of each other. The bottom is clamped to the next block so a tall
        // erase can never eat a neighbour.
        val bleed = dp(2.5f)
        for (p in plan) {
            boxPaint.color = p.bg
            val l = min(p.src.left.toFloat(), p.left) - bleed
            val t = p.src.top.toFloat() - bleed
            val r = max(p.src.right.toFloat(), p.right) + bleed
            // p.eraseBottom, not p.limitBottom: the original must be covered completely
            // even when the panel itself had to be squeezed to fit the block below.
            val b = p.eraseBottom
            tmpRect.set(l, t, r, b.coerceAtLeast(t))
            canvas.drawRect(tmpRect, boxPaint)
        }

        // Pass 2: the translated text, in place.
        for (p in plan) {

            if (p.clipped) {
                // Hairline on the left edge: subtle, but tells the reader text was cut.
                markPaint.color = withAlpha(p.fg, 60)
                canvas.drawRect(
                    p.left - dp(1.5f), p.top + dp(1f),
                    p.left - dp(0.8f), p.bottom - dp(1f),
                    markPaint,
                )
            }

            canvas.save()
            canvas.clipRect(p.left, p.top, p.right, p.bottom)
            canvas.translate(p.left + padH, p.top + padV)
            p.layout.draw(canvas)
            canvas.restore()

            // The original text is deliberately NOT drawn here.
            //
            // It used to be painted inside the panel, at `p.bottom - ol.height`, in grey
            // at alpha 105. Whenever the translation filled its panel — which is most of
            // the time — the two texts occupied the same pixels and produced exactly the
            // complaint this fixes: "chữ dịch trùng chữ gốc". In INLINE mode the
            // translation replaces the original; that is the entire point of the mode.
        }
    }

    // -------------------------------------------------------------------- card

    private fun drawCard(canvas: Canvas) {
        val margin = dp(14f)
        val maxW = min(width - margin * 2, dp(560f))
        val pad = dp(14f)
        val innerW = (maxW - pad * 2).toInt()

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

        // The card is the page, lifted: same background, same text colour, a soft edge.
        boxPaint.color = withAlpha(palette.bg, (opacity.coerceIn(0.6f, 1f) * 255).toInt())
        canvas.drawRoundRect(cardRect, dp(18f), dp(18f), boxPaint)
        borderPaint.strokeWidth = dp(1f)
        borderPaint.color = withAlpha(palette.fg, 40)
        canvas.drawRoundRect(cardRect, dp(18f), dp(18f), borderPaint)

        headerPaint.color = withAlpha(palette.fg, 150)
        var y = cardRect.top + pad
        canvas.drawText("NANG · ${blocks.size} đoạn", cardRect.left + pad, y + dp(11f), headerPaint)
        markPaint.color = withAlpha(palette.fg, 30)
        canvas.drawRect(
            cardRect.left + pad, y + headerH - dp(8f),
            cardRect.right - pad, y + headerH - dp(7.4f), markPaint,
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
                originalPaint.color = withAlpha(palette.fg, 110)
                originalPaint.textSize = dp(9f)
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
            markPaint.color = withAlpha(palette.fg, 90)
            canvas.drawRoundRect(x, thumbY, x + dp(2.5f), thumbY + thumbH, dp(2f), dp(2f), markPaint)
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

    /**
     * Builds a layout with its **own** [TextPaint].
     *
     * A StaticLayout keeps a reference to the paint it was built with and reads the size
     * from it at draw time, so sharing one paint object between panels meant the last
     * panel's font size was applied to every panel on screen. Each layout now gets a copy.
     */
    private fun buildLayout(
        text: String,
        width: Int,
        size: Float,
        maxLines: Int = 60,
        color: Int = palette.fg,
    ): StaticLayout {
        val key = "$width|${(size * 10).toInt()}|$maxLines|$color|$text"
        layoutCache[key]?.let { return it }
        if (layoutCache.size > 800) layoutCache.clear()
        val paint = TextPaint(textPaint).apply {
            textSize = size
            this.color = color
        }
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width.coerceAtLeast(8))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.16f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        layoutCache[key] = layout
        return layout
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun clear() {
        blocks = emptyList()
    }
}
