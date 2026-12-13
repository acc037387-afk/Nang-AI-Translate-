package com.nang.aitranslate.capture

import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Turns a flat list of visual lines into logical paragraphs.
 *
 * This is the single most important step for output quality, and it fixes three user
 * complaints at once:
 *
 *  * **"The translation is wrong."** Translating each visual line in isolation destroys
 *    the sentence. A line like *"and then press"* followed by *"Continue"* becomes two
 *    unrelated fragments, and word order in the target language is lost. Grouping
 *    restores the sentence before it is handed to the engine.
 *  * **"The translation is cut in half."** A sentence that wraps over two lines used to be
 *    split when the two lines were captured as separate blocks, so half of it stayed in
 *    English. Grouping keeps it whole.
 *  * **"The text is cluttered and hard to read."** Forty separate one-line boxes with
 *    borders is visual noise. Four paragraph blocks are readable.
 *
 * Grouping is deliberately geometric rather than semantic: it only needs to be right
 * about "these lines are one thought", and proximity + column alignment gets that right
 * for essentially every app layout (lists, articles, chat bubbles, settings screens).
 */
object ParagraphGrouper {

    /** A paragraph may never grow past this, otherwise one article eats the screen. */
    private const val MAX_PARAGRAPH_CHARS = 700

    /** Hard cap so a pathological tree cannot produce a giant single block. */
    private const val MAX_LINES_PER_PARAGRAPH = 16

    /** Two lines with very different heights are a heading and its body, not one sentence. */
    private const val MAX_HEIGHT_RATIO = 0.45f

    /**
     * @param blocks visual lines, any order
     * @param density screen density, used to scale the gap tolerances
     */
    fun group(blocks: List<TextBlock>, density: Float = 2.75f): List<TextBlock> {
        if (blocks.isEmpty()) return blocks
        val deduped = dedupe(blocks)
        if (deduped.size <= 1) return deduped

        val sorted = deduped.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
        val used = BooleanArray(sorted.size)
        val out = ArrayList<TextBlock>(sorted.size)

        for (i in sorted.indices) {
            if (used[i]) continue
            used[i] = true

            val seed = sorted[i]
            val members = ArrayList<TextBlock>(4)
            members.add(seed)
            var rect = Rect(seed.rect)
            var text = seed.text
            var script = TextQuality.dominantScript(seed.text)

            // Keep absorbing the next line while it still looks like a continuation.
            var guard = 0
            while (guard++ < MAX_LINES_PER_PARAGRAPH) {
                val nextIdx = findContinuation(sorted, used, rect, text, script, density) ?: break
                used[nextIdx] = true
                val next = sorted[nextIdx]
                members.add(next)
                rect = union(rect, next.rect)
                text = TextUtils.join(text, next.text)
                if (text.length > MAX_PARAGRAPH_CHARS) break
                script = TextQuality.dominantScript(text)
            }

            out.add(
                TextBlock(
                    text = text,
                    rect = rect,
                    confidence = seed.confidence,
                    source = seed.source,
                    lines = members.size,
                )
            )
        }
        return out.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
    }

    /**
     * Drops blocks that describe the same pixels twice.
     *
     * Both capture paths can report a line more than once (a container node and its text
     * child, or two OCR passes over the same region). Duplicates used to be translated
     * twice and then drawn on top of each other, which looked like a rendering bug.
     */
    private fun dedupe(blocks: List<TextBlock>): List<TextBlock> {
        val out = ArrayList<TextBlock>(blocks.size)
        for (b in blocks) {
            if (b.text.isBlank()) continue
            val dup = out.any { o ->
                val i = intersect(o.rect, b.rect)
                if (i <= 0) false else {
                    val smaller = min(o.rect.width() * o.rect.height(), b.rect.width() * b.rect.height())
                        .coerceAtLeast(1)
                    i.toFloat() / smaller > 0.65f
                }
            }
            if (!dup) out.add(b)
        }
        return out
    }

    private fun intersect(a: Rect, b: Rect): Int {
        val w = min(a.right, b.right) - max(a.left, b.left)
        val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        return if (w <= 0 || h <= 0) 0 else w * h
    }

    /**
     * Finds the best candidate that continues [current].
     *
     * A line continues the paragraph when it sits just below it, shares its column, is
     * written in the same script and is set in the same size. The gap tolerance scales
     * with the line height so both dense lists and airy article layouts behave.
     */
    private fun findContinuation(
        sorted: List<TextBlock>,
        used: BooleanArray,
        current: Rect,
        currentText: String,
        script: TextQuality.Script,
        density: Float,
    ): Int? {
        val lineH = current.height().coerceAtLeast(1)
        val maxGap = (lineH * 1.15f).coerceAtLeast(7f * density)
        val maxWidthDrift = 0.45f

        var bestIdx: Int? = null
        var bestGap = Float.MAX_VALUE

        for (i in sorted.indices) {
            if (used[i]) continue
            val cand = sorted[i]
            val r = cand.rect

            // Must be below the current paragraph, not beside it.
            val gap = (r.top - current.bottom).toFloat()
            if (gap < -lineH * 0.4f) continue      // overlapping / above
            if (gap > maxGap) continue

            // Must share the column: horizontal ranges have to overlap substantially.
            val overlapL = max(current.left, r.left)
            val overlapR = min(current.right, r.right)
            val overlap = (overlapR - overlapL).toFloat()
            if (overlap <= 0f) continue
            val narrower = min(current.width(), r.width()).coerceAtLeast(1)
            if (overlap / narrower < 1f - maxWidthDrift) continue

            // A block that is already a paragraph is left alone. ML Kit's own block
            // segmentation is a better paragraph detector than this geometric heuristic,
            // and gluing two of them together produces one enormous rectangle that the
            // overlay cannot draw legibly.
            if (cand.lines > 1) continue

            // Same writing system, otherwise this is a different element (e.g. a price
            // tag next to a Chinese description).
            val candScript = TextQuality.dominantScript(cand.text)
            if (candScript != script && candScript != TextQuality.Script.OTHER) continue

            // A heading is not the first line of the paragraph below it: different type
            // size means different element. Merging them used to produce a translation
            // that mixed the title into the body sentence.
            val hr = abs(r.height() - lineH).toFloat() / max(r.height(), lineH).coerceAtLeast(1)
            if (hr > MAX_HEIGHT_RATIO) continue

            // A line that ends a sentence is usually the end of the paragraph.
            val endsSentence = currentText.trimEnd().let {
                it.endsWith(".") || it.endsWith("!") || it.endsWith("?") ||
                    it.endsWith("。") || it.endsWith("！") || it.endsWith("？") ||
                    it.endsWith(":") || it.endsWith("：")
            }
            if (endsSentence && gap > maxGap * 0.55f) continue

            if (gap < bestGap) {
                bestGap = gap
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun union(a: Rect, b: Rect) = Rect(
        min(a.left, b.left),
        min(a.top, b.top),
        max(a.right, b.right),
        max(a.bottom, b.bottom),
    )
}
