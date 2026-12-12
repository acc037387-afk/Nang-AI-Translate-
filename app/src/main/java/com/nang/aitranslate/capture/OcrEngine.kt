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
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Bridge a Play-services style [Task] into a coroutine. */
suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { if (cont.isActive) cont.resume(it) }
    addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
    addOnCanceledListener { if (cont.isActive) cont.cancel() }
}

/**
 * On-device OCR built on ML Kit's *bundled* models.
 *
 * "Bundled" matters: the models live inside the APK, so recognition works on a phone
 * with no Google Play Services, no internet and no first-run download — which is a
 * hard requirement here (many low-end / imported phones have no GMS).
 */
class OcrEngine(private val context: Context) {

    private val clients = ConcurrentHashMap<OcrScript, TextRecognizer>()

    private fun clientFor(script: OcrScript): TextRecognizer = clients.getOrPut(script) {
        when (script) {
            OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            // Devanagari is not bundled; the Chinese model also reads Latin digits well,
            // but for Indic scripts the Latin model gives the best generic coverage.
            OcrScript.DEVANAGARI -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
    }

    /**
     * Recognise [bitmap] using [script]. If the primary model finds nothing and
     * [allowFallback] is set, a second pass with the Latin model is attempted so that
     * mixed screens (e.g. Chinese UI with English product names) still work.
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

    private suspend fun runPass(bitmap: Bitmap, script: OcrScript, maxBlocks: Int): List<TextBlock> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val result = runCatching { clientFor(script).process(image).awaitTask() }.getOrNull() ?: return emptyList()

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
        for (c in clients.values) { try { c.close() } catch (_: Throwable) { } }
        clients.clear()
    }
}
