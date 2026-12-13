package com.nang.aitranslate.capture

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The two colours the overlay actually needs: the colour of the page behind the text and
 * the colour of the text itself.
 *
 * This is what turns the overlay from "dark boxes pasted on top of a web page" into
 * "the page, but in Vietnamese". A panel painted with [bg] is invisible against the page,
 * and text painted with [fg] keeps the contrast the original had, so nothing has to be
 * guessed from a fixed dark theme that only ever looked right on dark apps.
 */
data class Palette(
    /** Opaque page background colour, sampled from the screenshot. */
    val bg: Int,
    /** Text colour, sampled from the glyphs inside the captured blocks. */
    val fg: Int,
) {
    /** True when the page is light, so the overlay can pick sensible fallbacks. */
    val isLight: Boolean get() = luminance(bg) > 140f

    /** A slightly darker/lighter version of [bg], for borders and dividers. */
    fun shade(amount: Float): Int {
        val d = if (isLight) -amount else amount
        return Color.rgb(
            (Color.red(bg) + d * 255).toInt().coerceIn(0, 255),
            (Color.green(bg) + d * 255).toInt().coerceIn(0, 255),
            (Color.blue(bg) + d * 255).toInt().coerceIn(0, 255),
        )
    }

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
 * Reads the real colours of the screen out of a captured frame.
 *
 * Both colours are found by histogram rather than by averaging, because an average of
 * black glyphs on a white page is a muddy grey that matches neither. The background is
 * the single most common colour in the frame (a page is mostly background), and the text
 * colour is the most common colour *inside the text blocks* that is far enough from the
 * background to be a glyph.
 *
 * Sampling runs on a downscaled copy so it costs a few milliseconds even on a 1440p
 * frame, and every failure path falls back to [Palette.DEFAULT] instead of throwing —
 * a wrong palette is a cosmetic problem, a crash in the overlay service is not.
 */
object PaletteSampler {

    /** Width of the working copy. 160 px is plenty to find two dominant colours. */
    private const val THUMB_W = 160

    /** A colour must differ from the background by this much to count as text. */
    private const val TEXT_DISTANCE = 48f

    fun sample(frame: Bitmap, blocks: List<TextBlock>): Palette {
        val thumb = runCatching {
            val w = min(frame.width, THUMB_W)
            val h = max(1, (frame.height.toFloat() * w / frame.width).toInt())
            Bitmap.createScaledBitmap(frame, w, h, true)
        }.getOrNull() ?: return Palette.DEFAULT

        return try {
            sampleThumb(thumb, blocks, frame.width.toFloat() / thumb.width)
        } catch (t: Throwable) {
            Palette.DEFAULT
        } finally {
            if (thumb !== frame) runCatching { thumb.recycle() }
        }
    }

    private fun sampleThumb(thumb: Bitmap, blocks: List<TextBlock>, invScale: Float): Palette {
        val w = thumb.width
        val h = thumb.height
        if (w < 4 || h < 4) return Palette.DEFAULT

        val px = IntArray(w * h)
        thumb.getPixels(px, 0, w, 0, 0, w, h)

        // ---- 1. background: the most common quantised colour in the whole frame.
        val bgHist = HashMap<Int, Int>(512)
        for (c in px) {
            val q = quantise(c)
            bgHist[q] = (bgHist[q] ?: 0) + 1
        }
        val bg = bgHist.maxByOrNull { it.value }?.key ?: return Palette.DEFAULT
        val bgLum = Palette.luminance(bg)

        // ---- 2. text: the most common colour inside the blocks that is far from the bg.
        val textHist = HashMap<Int, Int>(256)
        for (b in blocks) {
            if (b.text.isBlank()) continue
            val l = (b.rect.left / invScale).toInt().coerceIn(0, w - 1)
            val r = (b.rect.right / invScale).toInt().coerceIn(0, w)
            val t = (b.rect.top / invScale).toInt().coerceIn(0, h - 1)
            val bo = (b.rect.bottom / invScale).toInt().coerceIn(0, h)
            if (r <= l || bo <= t) continue
            var y = t
            while (y < bo) {
                val row = y * w
                var x = l
                while (x < r) {
                    val c = px[row + x]
                    if (abs(Palette.luminance(c) - bgLum) > TEXT_DISTANCE) {
                        val q = quantise(c)
                        textHist[q] = (textHist[q] ?: 0) + 1
                    }
                    x++
                }
                y++
            }
        }

        val fg = textHist.maxByOrNull { it.value }?.key
            ?: if (bgLum > 140f) Color.rgb(24, 24, 26) else Color.rgb(238, 238, 240)

        // Guard against a degenerate result where "text" and "background" ended up the
        // same colour, which would draw invisible text.
        if (abs(Palette.luminance(fg) - bgLum) < 60f) {
            return if (bgLum > 140f) Palette(bg, Color.rgb(20, 20, 22))
            else Palette(bg, Color.rgb(240, 240, 242))
        }
        return Palette(bg, fg)
    }

    /** Collapses the low 3 bits of every channel: JPEG/AA noise must not split a colour. */
    private fun quantise(c: Int): Int =
        Color.rgb(Color.red(c) and 0xF8, Color.green(c) and 0xF8, Color.blue(c) and 0xF8)
}
