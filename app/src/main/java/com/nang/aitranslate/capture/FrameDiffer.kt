package com.nang.aitranslate.capture

import android.graphics.Bitmap

/**
 * Cheap perceptual change detector.
 *
 * Before paying for OCR (~120-250 ms) we downscale the frame to 48x48 grey and compare
 * a 64-bit difference hash. Two identical screens cost ~1.5 ms, which is what makes
 * "auto translate" mode affordable on a low-end phone.
 */
class FrameDiffer {

    private var lastHash = 0L
    private var lastAt = 0L

    fun reset() {
        lastHash = 0L
        lastAt = 0L
    }

    /** @return true when the frame differs enough from the previous one. */
    fun changed(bitmap: Bitmap, minIntervalMs: Long = 0L): Boolean {
        val now = System.currentTimeMillis()
        if (minIntervalMs > 0 && now - lastAt < minIntervalMs) return false
        val h = hash(bitmap)
        lastAt = now
        if (h == lastHash) return false
        val prev = lastHash
        lastHash = h
        if (prev == 0L) return true
        // Hamming distance: ignore tiny changes (blinking cursor, clock, spinner)
        return java.lang.Long.bitCount(prev xor h) >= 3
    }

    private fun hash(src: Bitmap): Long {
        val w = 9
        val h = 8
        val small = Bitmap.createScaledBitmap(src, w, h, false)
        var bits = 0L
        var i = 0
        for (y in 0 until h) {
            for (x in 0 until w - 1) {
                val a = small.getPixel(x, y)
                val b = small.getPixel(x + 1, y)
                val la = (a shr 16 and 0xFF) * 299 + (a shr 8 and 0xFF) * 587 + (a and 0xFF) * 114
                val lb = (b shr 16 and 0xFF) * 299 + (b shr 8 and 0xFF) * 587 + (b and 0xFF) * 114
                if (la > lb) bits = bits or (1L shl i)
                i++
            }
        }
        if (small != src) small.recycle()
        return bits
    }
}
