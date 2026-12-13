package com.nang.aitranslate.capture

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The two colours the overlay needs for one region: the colour behind the text and the
 * colour of the text itself.
 *
 * A panel painted with [bg] is invisible against the page, and text painted with [fg]
 * keeps the contrast the original had — so nothing has to be guessed from a fixed dark
 * theme that only ever looked right on dark apps.
 */
data class Palette(
    /** Opaque page background colour, sampled from the screenshot. */
    val bg: Int,
    /** Text colour, sampled from the glyphs inside the captured blocks. */
    val fg: Int,
) {
    /** True when the page is light, so the overlay can pick sensible fallbacks. */
    val isLight: Boolean get() = luminance(bg) > 140f

    companion object {
        /** Light page, dark text — the most common case (articles, docs, web). */
        val PAPER = Palette(Color.rgb(255, 255, 255), Color.rgb(24, 24, 26))

        /** Dark page, light text. */
        val NIGHT = Palette(Color.rgb(18, 18, 20), Color.rgb(238, 238, 240))

        val DEFAULT = PAPER

        fun luminance(c: Int): Float =
            0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)
    }
}

/**
 * Colours for ONE text block.
 *
 * A page is not one colour. A real article page can have orange body copy on a cream
 * background, a black heading inside a white feature card, and a white title on a coloured
 * banner — all on the same screen. Painting every panel with a single page-wide colour
 * makes the headings on the card disappear (black text on black) or turns body copy into
 * a wall of the wrong colour. Sampling per block is what makes the overlay actually
 * invisible instead of merely "close".
 */
data class BlockPalette(
    /** The screen rectangle this palette was sampled from. */
    val rect: android.graphics.Rect,
    val bg: Int,
    val fg: Int,
) {
    fun area(): Int = rect.width().coerceAtLeast(0) * rect.height().coerceAtLeast(0)
}

/**
 * Reads the real colours of the screen out of a captured frame.
 *
 * Colours are found by histogram rather than by averaging, because an average of black
 * glyphs on a white page is a muddy grey that matches neither. For each block the
 * background is the most common colour in a thin ring just *outside* the block (that is
 * the surface the text sits on), and the text colour is the most common colour *inside*
 * the block that is far enough from that background to be a glyph.
 *
 * Sampling runs on a downscaled copy so it costs a few milliseconds even on a 1440p frame,
 * and every failure path falls back to sane defaults instead of throwing — a wrong palette
 * is a cosmetic problem, a crash in the overlay service is not.
 */
object PaletteSampler {

    /** Width of the working copy. 160 px is plenty to find dominant colours. */
    private const val THUMB_W = 160

    /** A colour must differ from the background by this much to count as text. */
    private const val TEXT_DISTANCE = 48f

    /** Below this many ring pixels the local estimate is not trusted. */
    private const val MIN_RING_SAMPLES = 40

    /** How far outside a block the background ring reaches, in thumbnail pixels. */
    private const val RING = 4

    /** Everything the overlay needs to know about the colours on screen. */
    class Result(
        /** Page-wide colours, used for the reading card and as a fallback. */
        val page: Palette,
        /**
         * Colours for each captured block, each tagged with the rectangle it came from.
         *
         * A list of rectangles rather than a map keyed by [TextBlock] because the pipeline
         * merges visual lines into paragraphs: the block that reaches the renderer is a new
         * object with a union rectangle, so identity lookup would always miss. Matching by
         * rectangle overlap survives that merge.
         */
        val blocks: List<BlockPalette>,
    )

    /** Convenience wrapper when only the page-wide colours are needed. */
    fun sample(frame: Bitmap, blocks: List<TextBlock>): Palette = analyse(frame, blocks).page

    fun analyse(frame: Bitmap, blocks: List<TextBlock>): Result {
        val thumb = runCatching {
            val w = min(frame.width, THUMB_W)
            val h = max(1, (frame.height.toFloat() * w / frame.width).toInt())
            Bitmap.createScaledBitmap(frame, w, h, true)
        }.getOrNull() ?: return Result(Palette.DEFAULT, emptyList())

        return try {
            analyseThumb(thumb, blocks, frame.width.toFloat() / thumb.width)
        } catch (t: Throwable) {
            Result(Palette.DEFAULT, emptyList())
        } finally {
            if (thumb !== frame) runCatching { thumb.recycle() }
        }
    }

    private fun analyseThumb(thumb: Bitmap, blocks: List<TextBlock>, invScale: Float): Result {
        val w = thumb.width
        val h = thumb.height
        if (w < 4 || h < 4) return Result(Palette.DEFAULT, emptyList())

        val px = IntArray(w * h)
        thumb.getPixels(px, 0, w, 0, 0, w, h)

        // ---- 1. page background: the most common colour in the whole frame.
        val bgHist = Hist()
        for (c in px) bgHist.add(c)
        val pageBg = bgHist.best() ?: return Result(Palette.DEFAULT, emptyList())
        val pageBgLum = Palette.luminance(pageBg)

        // ---- 2. page text colour: the most common glyph colour across every block.
        val fgHist = Hist()
        for (b in blocks) {
            val r = thumbRect(b.rect, invScale, w, h) ?: continue
            collectGlyphs(px, w, r, pageBg, pageBgLum, fgHist)
        }
        val pageFg = safeFg(fgHist.best(), pageBg)
        val page = Palette(pageBg, pageFg)

        // ---- 3. per-block colours.
        val out = ArrayList<BlockPalette>(blocks.size)
        for (b in blocks) {
            val r = thumbRect(b.rect, invScale, w, h) ?: continue
            val localBg = reconcile(ringColour(px, w, h, r, pageBg), pageBg)
            val localBgLum = Palette.luminance(localBg)
            val hist = Hist()
            collectGlyphs(px, w, r, localBg, localBgLum, hist)
            val localFg = safeFg(hist.best(), localBg)
            out.add(BlockPalette(android.graphics.Rect(b.rect), localBg, localFg))
        }
        return Result(page, out)
    }

    /**
     * A histogram that returns the **mean colour of the winning bucket**, not the bucket key.
     *
     * Bucketing is what makes the count robust to JPEG noise, but returning the bucket key
     * loses the exact colour: with a `0xF8` mask pure white (255) comes back as 248, and a
     * panel painted 248 on a 254 page is a visibly grey box on a white article. Averaging
     * the real pixels inside the bucket gives 255 back.
     */
    private class Hist {
        private val counts = HashMap<Int, Int>(256)
        private val sums = HashMap<Int, LongArray>(256)

        fun add(c: Int) {
            val k = bucket(c)
            counts[k] = (counts[k] ?: 0) + 1
            val s = sums.getOrPut(k) { LongArray(3) }
            s[0] += Color.red(c).toLong()
            s[1] += Color.green(c).toLong()
            s[2] += Color.blue(c).toLong()
        }

        fun best(): Int? {
            val top = counts.maxByOrNull { it.value } ?: return null
            val s = sums[top.key] ?: return null
            val n = top.value.toLong().coerceAtLeast(1L)
            return Color.rgb(
                (s[0] / n).toInt().coerceIn(0, 255),
                (s[1] / n).toInt().coerceIn(0, 255),
                (s[2] / n).toInt().coerceIn(0, 255),
            )
        }

        private fun bucket(c: Int): Int =
            (Color.red(c) and 0xF8) shl 16 or ((Color.green(c) and 0xF8) shl 8) or (Color.blue(c) and 0xF8)
    }

    /**
     * Keeps a locally sampled surface colour honest.
     *
     * A ring around a text block sometimes lands on antialiasing, a shadow or a JPEG
     * artefact, producing a colour a few levels off the real page. Painting that back is
     * what turns an invisible panel into a faint rectangle, so anything within a hair of
     * the page colour is snapped back to it.
     */
    private fun reconcile(local: Int, page: Int): Int {
        val dl = abs(Palette.luminance(local) - Palette.luminance(page))
        val dr = abs(Color.red(local) - Color.red(page))
        val dg = abs(Color.green(local) - Color.green(page))
        val db = abs(Color.blue(local) - Color.blue(page))
        // 10 was too tight. A cream page (#FDF8F2) and pure white differ by 13 in the
        // blue channel, so this test failed and a pure-white panel was painted onto a
        // cream page — the visible slab that made it look like the original text was
        // being covered by a white box. 22 is still tight enough that a genuinely
        // different surface (a coloured card, a dark banner) is not flattened to the page.
        if (dl < 16f && dr <= 22 && dg <= 22 && db <= 22) return page
        // A near-white surface is white to the eye; do not paint a grey ghost on it.
        if (Palette.luminance(local) > 246f && Palette.luminance(page) > 246f) return page
        return local
    }

    /**
     * The surface a block sits on: the most common colour in a ring just outside it.
     *
     * Reading outside rather than inside matters — the inside of a text block is mostly
     * background too, but it is contaminated by antialiased glyph edges, while the ring is
     * clean. Falls back to the page colour when the ring is too small to trust.
     */
    private fun ringColour(px: IntArray, w: Int, h: Int, r: IntArray, fallback: Int): Int {
        val l = (r[0] - RING).coerceAtLeast(0)
        val t = (r[1] - RING).coerceAtLeast(0)
        val rr = (r[2] + RING).coerceAtMost(w)
        val bo = (r[3] + RING).coerceAtMost(h)
        val hist = Hist()
        var samples = 0
        for (y in t until bo) {
            val row = y * w
            val insideRow = y >= r[1] && y < r[3]
            for (x in l until rr) {
                if (insideRow && x >= r[0] && x < r[2]) continue
                hist.add(px[row + x])
                samples++
            }
        }
        if (samples < MIN_RING_SAMPLES) return fallback
        return hist.best() ?: fallback
    }

    /** Histograms the pixels inside [r] that are far enough from [bg] to be glyphs. */
    private fun collectGlyphs(
        px: IntArray,
        w: Int,
        r: IntArray,
        bg: Int,
        bgLum: Float,
        into: Hist,
    ) {
        for (y in r[1] until r[3]) {
            val row = y * w
            for (x in r[0] until r[2]) {
                val c = px[row + x]
                if (abs(Palette.luminance(c) - bgLum) > TEXT_DISTANCE) into.add(c)
            }
        }
    }

    /**
     * Guards against a degenerate result where "text" and "background" end up the same
     * colour, which would draw invisible text.
     */
    private fun safeFg(candidate: Int?, bg: Int): Int {
        val bgLum = Palette.luminance(bg)
        val fallback = if (bgLum > 140f) Color.rgb(24, 24, 26) else Color.rgb(238, 238, 240)
        if (candidate == null) return fallback
        if (abs(Palette.luminance(candidate) - bgLum) < 60f) return fallback
        return candidate
    }

    /** Converts a screen-space rect to a clamped thumbnail rect, or null when unusable. */
    private fun thumbRect(rect: android.graphics.Rect, invScale: Float, w: Int, h: Int): IntArray? {
        val l = (rect.left / invScale).toInt().coerceIn(0, w - 1)
        val t = (rect.top / invScale).toInt().coerceIn(0, h - 1)
        val r = (rect.right / invScale).toInt().coerceIn(0, w)
        val b = (rect.bottom / invScale).toInt().coerceIn(0, h)
        if (r <= l || b <= t) return null
        return intArrayOf(l, t, r, b)
    }
}
