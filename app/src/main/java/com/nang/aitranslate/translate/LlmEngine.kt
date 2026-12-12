package com.nang.aitranslate.translate

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.nang.aitranslate.capture.TextQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Context-aware translation using an open-weights LLM running entirely on the phone.
 *
 * Runtime: MediaPipe LLM Inference (Apache-2.0). Model: Gemma 3 270M IT, int8,
 * ~270 MB, downloaded once from the user's own action and then used offline forever.
 *
 * Why a 270M model and not something bigger: it has to fit in ~350 MB of RAM, start in
 * well under two seconds on a 4 GB phone and still leave the device responsive. Bigger
 * models translate marginally better but make the "no lag, no heat" requirement
 * impossible on the devices this app targets.
 *
 * The engine is loaded lazily and released after [IDLE_RELEASE_MS] of inactivity so it
 * never holds RAM while the user is not translating.
 */
class LlmEngine(private val context: Context) : TranslationEngine {

    override val id: String = "llm"

    private val lock = Mutex()
    private var llm: LlmInference? = null
    @Volatile private var lastUsed = 0L
    @Volatile private var loading = false

    fun isModelPresent(): Boolean = ModelDownloader.isModelPresent(context)

    fun modelSizeBytes(): Long = ModelDownloader.modelSizeBytes(context)

    override fun isReady(src: String, tgt: String): Boolean = isModelPresent()

    override suspend fun prepare(src: String, tgt: String, onProgress: (Int) -> Unit): Boolean {
        if (!isModelPresent()) {
            onProgress(0)
            return false
        }
        return withContext(Dispatchers.Default) { ensureLoaded() != null }
    }

    private fun ensureLoaded(): LlmInference? {
        llm?.let { lastUsed = System.currentTimeMillis(); return it }
        if (loading) return null
        val file: File = ModelDownloader.modelFile(context)
        if (!file.exists() || file.length() < 50L * 1024 * 1024) return null
        loading = true
        return try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file.absolutePath)
                .setMaxTokens(768)
                .setMaxTopK(1) // greedy: deterministic, fastest, best for translation
                .build()
            val instance = LlmInference.createFromOptions(context, options)
            llm = instance
            lastUsed = System.currentTimeMillis()
            instance
        } catch (t: Throwable) {
            Log.w(TAG, "Không nạp được mô hình LLM", t)
            null
        } finally {
            loading = false
        }
    }

    override suspend fun translate(text: String, src: String, tgt: String): String {
        if (src == tgt) return text
        if (text.isBlank()) return text
        val prompt = buildPrompt(text, src, tgt)
        return withContext(Dispatchers.Default) {
            lock.withLock {
                val engine = ensureLoaded() ?: throw TranslationException("Mô hình AI ngoại tuyến chưa được cài")
                val raw = withTimeoutOrNull(TIMEOUT_MS) {
                    runCatching { engine.generateResponse(prompt) }.getOrElse {
                        throw TranslationException("AI ngoại tuyến gặp lỗi", it)
                    }
                } ?: throw TranslationException("AI ngoại tuyến phản hồi quá chậm")
                lastUsed = System.currentTimeMillis()
                postProcess(raw, text, tgt)
            }
        }
    }

    /**
     * A tight, instruction-only prompt. Gemma 3 chat turns are applied by the bundled
     * prompt template, so we deliberately do not add <start_of_turn> tokens here.
     */
    private fun buildPrompt(text: String, src: String, tgt: String): String {
        val srcName = Languages.get(src)?.en ?: "the source language"
        val tgtName = Languages.get(tgt)?.en ?: "English"
        return buildString {
            append("You are a professional translator. Translate the text from ")
            append(srcName).append(" to ").append(tgtName).append(".\n")
            append("Rules:\n")
            append("- Translate meaning and intent, not words. Idioms, slang, humour and technical terms must sound natural in ")
            append(tgtName).append(".\n")
            append("- Keep names, numbers, URLs, e-mails and emoji unchanged.\n")
            append("- Preserve line breaks.\n")
            append("- Output ONLY the translation. No notes, no quotes, no explanations.\n\n")
            append("TEXT:\n")
            append(text)
            append("\n\nTRANSLATION:")
        }
    }

    private fun postProcess(raw: String, src: String, tgt: String): String {
        var s = raw.trim()
        // Strip a leading label if the model echoed one.
        s = s.removePrefix("TRANSLATION:").removePrefix("Translation:").trim()
        // Cut anything after a second "TEXT:" echo.
        val cut = s.indexOf("\nTEXT:")
        if (cut > 0) s = s.substring(0, cut).trim()
        s = s.removeSurrounding("\"")

        // A 270M model occasionally degenerates into a repetition loop, answers in the
        // wrong language or drifts into another alphabet. Throwing here lets the caller
        // fall back to the deterministic NMT engine instead of painting garbage.
        if (!TextQuality.isPlausibleTranslation(src, tgt, s)) {
            throw TranslationException("AI trả về kết quả không hợp lệ, đã chuyển sang bộ dịch chuẩn")
        }
        return s.trim()
    }

    /** Frees the ~350 MB of RAM the model occupies. Called when the overlay is hidden. */
    fun releaseIfIdle(force: Boolean = false) {
        val e = llm ?: return
        val idle = System.currentTimeMillis() - lastUsed
        if (force || idle > IDLE_RELEASE_MS) {
            runCatching { e.close() }
            llm = null
        }
    }

    override fun close() {
        runCatching { llm?.close() }
        llm = null
    }

    companion object {
        private const val TAG = "NangLlm"
        private const val IDLE_RELEASE_MS = 90_000L
        private const val TIMEOUT_MS = 25_000L
    }
}
