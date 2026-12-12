package com.nang.aitranslate.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nang.aitranslate.translate.OcrScript
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Bridge a Play-services style [Task] into a coroutine. */
suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { if (cont.isActive) cont.resume(it) }
    addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}

/**
 * OCR built on the **bundled** ML Kit text-recognition models.
 *
 * The models ship inside the APK (`assets/mlkit-google-ocr-models`), so recognition
 * works with no Google Play Services, no internet and no first-run download — which is
 * a hard requirement here (many low-end / imported phones have no GMS).
 *
 * ## Why this class runs several models
 *
 * ML Kit ships one recogniser per script family (Latin, Chinese, Japanese, Korean).
 * A single recogniser only reads its own script: the Latin model returns *nothing*
 * for a Chinese screen. Since the default source language is "auto", using only the
 * Latin model made every CJK screen look empty — the app reported "no text found".
 *
 * [recognizeAuto] therefore runs the models in parallel and merges their output,
 * de-duplicating overlapping boxes. That is what makes auto-detect actually work.
 */
class OcrEngine(private val context: Context) {

    private val clients = ConcurrentHashMap<OcrScript, TextRecognizer>()

    private fun clientFor(script: OcrScript): TextRecognizer = clients.getOrPut(script) {
        when (script) {
            OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            // Devanagari has no bundled model; the Latin model gives the best generic
            // coverage for digits and Latin fragments on Indic screens.
            OcrScript.DEVANAGARI -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
    }

    /**
     * Recognise [bitmap] using one specific [script]. If the primary model finds
     * nothing and [allowFallback] is set, a second pass with the Latin model is
     * attempted so that mixed screens still work.
     */
    suspend fun recognize(
        bitmap: Bitmap,
        script: OcrScript,
        allowFallback: Boolean = true,
        maxBlocks: Int = 40,
    ): List<TextBlock> {
        val primary = runPass(bitmap, script, maxBlocks)
        if (primary.isNotEmpty() || !allowFallback || script == OcrScript.LATIN) return primary
        return runPass(bitmap, OcrScript.LATIN, maxBlocks)
    }

    /**
     * Recognise [bitmap] without knowing the script.
     *
     * Runs every bundled model in parallel and merges the results. [preferred] is tried
     * first and, if it already produced a convincing result, the remaining models are
     * skipped — that keeps repeated auto-translate passes cheap once the script of the
     * current screen is known.
     */
    suspend fun recognizeAuto(
        bitmap: Bitmap,
        maxBlocks: Int = 40,
        preferred: OcrScript? = null,
    ): List<TextBlock> {
        val order = ArrayList<OcrScript>(4)
        if (preferred != null && preferred != OcrScript.DEVANAGARI) order.add(preferred)
        for (s in listOf(OcrScript.LATIN, OcrScript.CHINESE, OcrScript.JAPANESE, OcrScript.KOREAN)) {
            if (s !in order) order.add(s)
        }

        // Fast path: a known script that yields a solid result is enough.
        if (preferred != null) {
            val first = runPass(bitmap, preferred, maxBlocks)
            if (first.size >= 3 && first.sumOf { it.text.length } >= 12) return first
        }

        val results = coroutineScope {
            order.map { script -> async { runPass(bitmap, script, maxBlocks) } }.awaitAll()
        }
        return merge(results, maxBlocks)
    }

    /**
     * Merges per-model results into one clean list.
     *
     * Boxes that describe the same piece of text are dropped: a candidate is rejected
     * when it overlaps an already accepted box by more than half of the smaller area.
     * Candidates are considered by *text density* (characters per pixel²) descending,
     * which reliably prefers the tight, correct box over the loose whole-screen box
     * that a mismatched model tends to produce.
     */
    private fun merge(results: List<List<TextBlock>>, maxBlocks: Int): List<TextBlock> {
        val all = ArrayList<TextBlock>(results.sumOf { it.size })
        for (list in results) all.addAll(list)
        if (all.isEmpty()) return emptyList()

        val scored = all
            .filter { it.text.isNotBlank() }
            .map { b ->
                val area = (b.rect.width().coerceAtLeast(1).toLong() *
                    b.rect.height().coerceAtLeast(1).toLong()).toDouble()
                b to (b.text.length / area)
            }
            .sortedByDescending { it.second }

        val accepted = ArrayList<TextBlock>(minOf(scored.size, maxBlocks))
        for ((candidate, _) in scored) {
            if (accepted.size >= maxBlocks) break
            var duplicate = false
            for (a in accepted) {
                if (overlapRatio(a.rect, candidate.rect) > 0.55f) { duplicate = true; break }
            }
            if (!duplicate) accepted.add(candidate)
        }
        return accepted.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
    }

    private fun overlapRatio(a: Rect, b: Rect): Float {
        val l = maxOf(a.left, b.left)
        val t = maxOf(a.top, b.top)
        val r = minOf(a.right, b.right)
        val bo = minOf(a.bottom, b.bottom)
        if (r <= l || bo <= t) return 0f
        val inter = (r - l).toLong() * (bo - t).toLong()
        val areaA = a.width().coerceAtLeast(1).toLong() * a.height().coerceAtLeast(1).toLong()
        val areaB = b.width().coerceAtLeast(1).toLong() * b.height().coerceAtLeast(1).toLong()
        val smaller = minOf(areaA, areaB).coerceAtLeast(1)
        return inter.toFloat() / smaller
    }

    private suspend fun runPass(bitmap: Bitmap, script: OcrScript, maxBlocks: Int): List<TextBlock> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val result = try {
            clientFor(script).process(image).awaitTask()
        } catch (t: Throwable) {
            return emptyList()
        }

        val out = ArrayList<TextBlock>()
        for (block in result.textBlocks) {
            // Prefer line granularity: it maps to visual lines and keeps rectangles tight.
            val lines = block.lines
            if (lines.isEmpty()) {
                val box = block.boundingBox ?: continue
                val t = TextUtils.clean(block.text)
                if (TextUtils.hasContent(t)) {
                    out.add(TextBlock(t, Rect(box), 1f, TextBlock.Source.OCR))
                }
            } else {
                for (line in lines) {
                    val box = line.boundingBox ?: continue
                    val t = TextUtils.clean(line.text)
                    if (!TextUtils.hasContent(t)) continue
                    if (box.width() < 4 || box.height() < 4) continue
                    out.add(TextBlock(t, Rect(box), 1f, TextBlock.Source.OCR))
                }
            }
            if (out.size >= maxBlocks) break
        }
        return out
    }

    fun close() {
        for (c in clients.values) {
            try { c.close() } catch (_: Throwable) { }
        }
        clients.clear()
    }
}
