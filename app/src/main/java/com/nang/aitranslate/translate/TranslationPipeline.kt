package com.nang.aitranslate.translate

import android.content.Context
import android.util.Log
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.nang.aitranslate.capture.TextBlock
import com.nang.aitranslate.capture.TextUtils
import com.nang.aitranslate.capture.TranslatedBlock
import com.nang.aitranslate.capture.awaitTask
import com.nang.aitranslate.core.PerfGovernor
import com.nang.aitranslate.data.EngineMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * The brain that ties capture and translation together.
 *
 * Order of operations is chosen for *perceived* latency:
 *   1. cache hit  → 0 ms
 *   2. NMT        → 40-120 ms for a whole screen
 *   3. LLM refine → 0.8-3 s, only in HYBRID/SMART, and it updates the overlay in place
 *
 * So the user sees a usable translation almost immediately and it silently improves.
 */
class TranslationPipeline(
    private val context: Context,
    private val governor: PerfGovernor,
    val nmt: NmtEngine,
    val llm: LlmEngine,
) {

    private val cache = TranslationCache(context)
    private val langId by lazy { LanguageIdentification.getClient() }

    /** Detects the dominant language of [text], mapped to an ML Kit translate code. */
    suspend fun detectLanguage(text: String): String? = withContext(Dispatchers.Default) {
        if (text.isBlank()) return@withContext null
        val sample = text.take(400)
        runCatching {
            val code = langId.identifyLanguage(sample).awaitTask()
            if (code == "und") null else normalise(code)
        }.getOrNull()
    }

    private fun normalise(code: String): String = when {
        code.startsWith("zh") -> "zh"
        code.startsWith("pt") -> "pt"
        code.startsWith("ms") -> "ms"
        code.startsWith("tl") || code.startsWith("fil") -> "fil"
        code.startsWith("iw") -> "he"
        code.startsWith("in") -> "id"
        else -> code.substringBefore('-')
    }

    /**
     * Translate a batch of screen blocks.
     *
     * @param onUpdate invoked as results become available (possibly several times).
     */
    suspend fun translateBlocks(
        blocks: List<TextBlock>,
        sourceLang: String,
        targetLang: String,
        mode: EngineMode,
        onUpdate: (List<TranslatedBlock>) -> Unit,
    ): List<TranslatedBlock> {
        if (blocks.isEmpty()) return emptyList()
        val profile = governor.profile.value

        // ---- budget the work so a dense screen cannot melt a low-end phone ----
        val budgeted = ArrayList<TextBlock>(blocks.size)
        var chars = 0
        for (b in blocks) {
            if (budgeted.size >= profile.maxBlocks) break
            if (chars + b.text.length > profile.maxChars && budgeted.isNotEmpty()) break
            budgeted.add(b)
            chars += b.text.length
        }

        val joined = budgeted.joinToString("\n") { it.text }
        val src = if (sourceLang == "auto") {
            detectLanguage(joined) ?: "en"
        } else sourceLang
        val tgt = targetLang

        if (src == tgt) {
            val same = budgeted.map { TranslatedBlock(it, it.text) }
            onUpdate(same)
            return same
        }

        // ---- phase 1: NMT (or LLM if the user chose SMART) ----
        val useLlmFirst = mode == EngineMode.SMART && llm.isModelPresent() && profile.allowLlm
        val engine: TranslationEngine = if (useLlmFirst) llm else nmt

        val nmtReady = if (engine === nmt) {
            runCatching { nmt.prepare(src, tgt) }.getOrDefault(false)
        } else true

        if (engine === nmt && !nmtReady) {
            throw TranslationException("Không tải được gói ngôn ngữ ${Languages.get(src)?.native ?: src} → ${Languages.get(tgt)?.native ?: tgt}. Hãy kiểm tra kết nối cho lần tải đầu tiên.")
        }

        val semaphore = Semaphore(profile.maxConcurrentTranslations.coerceAtLeast(1))

        val phase1: List<TranslatedBlock> = coroutineScope {
            budgeted.mapIndexed { index, block ->
                async(Dispatchers.Default) {
                    semaphore.withPermit {
                        val cached = cache.get(block.text, src, tgt)
                        if (cached != null) return@withPermit TranslatedBlock(block, cached)
                        val out = runCatching { engine.translate(block.text, src, tgt) }
                            .getOrElse { e ->
                                Log.w(TAG, "translate failed #$index", e)
                                if (engine === llm) {
                                    // graceful degradation: fall back to NMT
                                    runCatching { nmt.prepare(src, tgt); nmt.translate(block.text, src, tgt) }
                                        .getOrDefault(block.text)
                                } else block.text
                            }
                        if (out.isNotBlank() && out != block.text) cache.put(block.text, src, tgt, out)
                        TranslatedBlock(block, out)
                    }
                }
            }.awaitAll()
        }

        onUpdate(phase1)

        // ---- phase 2: optional LLM refinement for the blocks that actually need context ----
        if (mode == EngineMode.HYBRID && profile.allowLlm && llm.isModelPresent()) {
            val candidates = phase1.withIndex()
                .filter { (_, tb) -> tb.source.text.length >= REFINE_MIN_CHARS }
                .sortedByDescending { (_, tb) -> tb.source.text.length }
                .take(REFINE_MAX_BLOCKS)

            if (candidates.isNotEmpty()) {
                var current = phase1
                for ((idx, tb) in candidates) {
                    val refined = runCatching {
                        llm.prepare(src, tgt)
                        llm.translate(tb.source.text, src, tgt)
                    }.getOrNull()
                    if (refined.isNullOrBlank() || refined == tb.translated) continue
                    current = current.toMutableList().also {
                        it[idx] = TranslatedBlock(tb.source, refined, refined = true)
                    }
                    cache.put(tb.source.text, src, tgt, refined)
                    onUpdate(current)
                }
            }
        }

        return phase1
    }

    /** Single-string translation for the manual input box and quick actions. */
    suspend fun translateText(
        text: String,
        sourceLang: String,
        targetLang: String,
        mode: EngineMode,
    ): String {
        if (text.isBlank()) return ""
        val src = if (sourceLang == "auto") detectLanguage(text) ?: "en" else sourceLang
        if (src == targetLang) return text
        cache.get(text, src, targetLang)?.let { return it }

        if (mode == EngineMode.SMART && llm.isModelPresent()) {
            val out = runCatching { llm.translate(text, src, targetLang) }.getOrNull()
            if (!out.isNullOrBlank()) {
                cache.put(text, src, targetLang, out)
                return out
            }
        }
        nmt.prepare(src, targetLang)
        val out = nmt.translate(text, src, targetLang)
        cache.put(text, src, targetLang, out)
        return out
    }

    suspend fun clearCache() = cache.clear()

    fun releaseLlm(force: Boolean = false) = llm.releaseIfIdle(force)

    companion object {
        private const val TAG = "NangPipeline"
        private const val REFINE_MIN_CHARS = 24
        private const val REFINE_MAX_BLOCKS = 4
    }
}
