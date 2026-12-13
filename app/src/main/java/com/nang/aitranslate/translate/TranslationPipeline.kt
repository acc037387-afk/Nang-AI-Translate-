package com.nang.aitranslate.translate

import android.content.Context
import android.util.Log
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.nang.aitranslate.capture.ParagraphGrouper
import com.nang.aitranslate.capture.TextBlock
import com.nang.aitranslate.capture.TextQuality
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
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The brain that ties capture and translation together.
 *
 * Order of operations is chosen for *perceived* latency:
 *   1. cache hit  → 0 ms
 *   2. NMT        → 40-120 ms for a whole screen
 *   3. LLM refine → time-boxed, only in HYBRID/SMART, updates the overlay in place
 *
 * So the user sees a usable translation almost immediately and it silently improves.
 *
 * ## Failure policy
 *
 * A translation that silently returns the source text is worse than an error: the user
 * sees "nothing happened" and cannot tell whether the app is broken. Every failure is
 * therefore counted, and when *nothing* could be translated a [TranslationException]
 * with an actionable message is raised so the bubble can flash and explain itself.
 */
class TranslationPipeline(
    private val context: Context,
    private val governor: PerfGovernor,
    val nmt: NmtEngine,
    val llm: LlmEngine,
) {

    private val cache = TranslationCache(context)
    private val langId by lazy { LanguageIdentification.getClient() }

    /**
     * Detects the dominant language of [text], mapped to an ML Kit translate code.
     *
     * The whole screen is far too long and too mixed for a reliable single guess, so a
     * handful of representative samples are classified and the most confident answer
     * wins. When the classifier is unsure, the script of the text is used instead —
     * that alone resolves the common "Chinese screen detected as English" failure.
     */
    suspend fun detectLanguage(text: String): String? = withContext(Dispatchers.Default) {
        if (text.isBlank()) return@withContext null
        val samples = buildSamples(text)

        var best: String? = null
        var bestScore = 0f
        for (sample in samples) {
            val guess = runCatching {
                langId.identifyPossibleLanguages(sample).awaitTask()
            }.getOrNull()
            if (!guess.isNullOrEmpty()) {
                val top = guess.first()
                if (top.languageTag != "und" && top.confidence > bestScore) {
                    bestScore = top.confidence
                    best = normalise(top.languageTag)
                }
            } else {
                val single = runCatching { langId.identifyLanguage(sample).awaitTask() }.getOrNull()
                if (single != null && single != "und" && best == null) best = normalise(single)
            }
        }
        if (best != null && bestScore >= 0.35f) return@withContext best

        // Fall back to the writing system, which is far more reliable than a low-confidence guess.
        val script = TextUtils.guessScript(text)
        val byScript = when (script) {
            OcrScript.CHINESE -> "zh"
            OcrScript.JAPANESE -> "ja"
            OcrScript.KOREAN -> "ko"
            OcrScript.DEVANAGARI -> "hi"
            OcrScript.LATIN -> null
        }
        byScript ?: best
    }

    /** Up to three samples, each short enough for the language-ID model to be accurate. */
    private fun buildSamples(text: String): List<String> {
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        if (cleaned.length <= 180) return listOf(cleaned)
        val out = ArrayList<String>(3)
        out.add(cleaned.take(180))
        val mid = (cleaned.length / 2 - 90).coerceAtLeast(0)
        out.add(cleaned.substring(mid, (mid + 180).coerceAtMost(cleaned.length)))
        out.add(cleaned.takeLast(180))
        return out
    }

    private fun normalise(code: String): String = when {
        code.startsWith("zh") -> "zh"
        code.startsWith("pt") -> "pt"
        code.startsWith("ms") -> "ms"
        code.startsWith("tl") || code.startsWith("fil") -> "fil"
        code.startsWith("iw") -> "he"
        code.startsWith("in") -> "id"
        code.startsWith("no") || code.startsWith("nb") -> "no"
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
        allowLlm: Boolean = false,
        onUpdate: (List<TranslatedBlock>) -> Unit,
    ): List<TranslatedBlock> {
        if (blocks.isEmpty()) return emptyList()
        val profile = governor.profile.value

        // ---- group visual lines into paragraphs ----
        // Translating line by line is what produced both "wrong translation" (fragments
        // lose their sentence) and "cluttered overlay" (dozens of tiny boxes). Grouping
        // first fixes both: the engine sees whole thoughts and the overlay draws few,
        // wide, readable blocks.
        val density = context.resources.displayMetrics.density
        val paragraphs = ParagraphGrouper.group(blocks, density)

        // ---- budget the work so a dense screen cannot melt a low-end phone ----
        // Blocks are taken in reading order but the character budget is generous: a
        // screen full of text must still be fully translated, only the *rate* is capped.
        val budgeted = ArrayList<TextBlock>(paragraphs.size)
        var chars = 0
        var skipped = 0
        for (b in paragraphs) {
            if (budgeted.size >= profile.maxBlocks) break
            if (chars + b.text.length > profile.maxChars) {
                // Do **not** stop here. Stopping meant one long paragraph near the top of
                // the page silently cut off every block below it, so the bottom half of the
                // screen stayed in the source language — which reads exactly like "the
                // translation is broken". Skipping just the oversized block keeps the rest
                // of the screen translated.
                skipped++
                if (skipped > MAX_SKIPPED_BLOCKS) break
                continue
            }
            budgeted.add(b)
            chars += b.text.length
        }
        if (budgeted.isEmpty()) return emptyList()

        val joined = budgeted.joinToString("\n") { it.text }
        var src = if (sourceLang == "auto") (detectLanguage(joined) ?: "en") else sourceLang
        val tgt = targetLang

        // A wrong auto-detection that equals the target language would make the app look
        // broken (it would "translate" to itself). Trust the writing system instead.
        if (sourceLang == "auto" && src == tgt) {
            val script = TextUtils.guessScript(joined)
            val scriptLang = when (script) {
                OcrScript.CHINESE -> "zh"
                OcrScript.JAPANESE -> "ja"
                OcrScript.KOREAN -> "ko"
                OcrScript.DEVANAGARI -> "hi"
                OcrScript.LATIN -> if (tgt == "en") "vi" else "en"
            }
            if (scriptLang != tgt) src = scriptLang
        }

        if (src == tgt) {
            // Genuinely the same language: showing the original is correct, not a bug.
            val same = budgeted.map { TranslatedBlock(it, it.text) }
            onUpdate(same)
            return same
        }

        // ---- phase 1: NMT (or LLM if the user explicitly opted in) ----
        // The LLM is a 270M model. It is genuinely useful for idioms, but it is also
        // capable of emitting garbage, so it is never used unless the user turned it on
        // AND every one of its answers passes validation below.
        val llmUsable = allowLlm && profile.allowLlm && llm.isModelPresent()
        val useLlmFirst = mode == EngineMode.SMART && llmUsable
        val engine: TranslationEngine = if (useLlmFirst) llm else nmt

        if (engine === nmt) {
            val ready = runCatching { nmt.prepare(src, tgt) }.getOrDefault(false)
            if (!ready) {
                val srcName = Languages.get(src)?.native ?: src
                val tgtName = Languages.get(tgt)?.native ?: tgt
                val supported = Languages.get(src) != null && Languages.get(tgt) != null
                throw TranslationException(
                    if (!supported) {
                        "Cặp ngôn ngữ $srcName → $tgtName chưa được hỗ trợ ngoại tuyến. Hãy chọn ngôn ngữ khác trong mục Ngôn ngữ."
                    } else {
                        "Chưa tải được gói dịch $srcName → $tgtName. Cần internet một lần duy nhất để tải (~30 MB), sau đó dùng hoàn toàn ngoại tuyến."
                    }
                )
            }
        }

        val semaphore = Semaphore(profile.maxConcurrentTranslations.coerceAtLeast(1))
        var failures = 0
        var lastError: String? = null

        val phase1: List<TranslatedBlock> = coroutineScope {
            budgeted.mapIndexed { index, block ->
                async(Dispatchers.Default) {
                    semaphore.withPermit {
                        // OCR noise (double spaces, a space before every comma, a trailing
                        // colon) is removed *before* the engine sees it — it is a direct
                        // cause of "half the sentence stayed in English".
                        val srcText = TextPolish.cleanSource(block.text)
                        val cached = cache.get(srcText, src, tgt)
                        if (cached != null) return@withPermit TranslatedBlock(block, cached)

                        val out = try {
                            translateSmart(engine, srcText, src, tgt)
                        } catch (t: Throwable) {
                            Log.w(TAG, "translate failed #$index", t)
                            lastError = t.message
                            null
                        }

                        // An LLM answer is only accepted if it is actually a plausible
                        // translation in the target script. Without this the 270M model
                        // occasionally put repetition loops or the wrong alphabet on
                        // screen, which is exactly the "unreadable characters" report.
                        var accepted = out
                        if (accepted != null && engine === llm &&
                            !TextQuality.isPlausibleTranslation(block.text, tgt, accepted)
                        ) {
                            Log.w(TAG, "rejected implausible LLM output #$index")
                            accepted = null
                        }

                        if (accepted.isNullOrBlank() && engine === llm) {
                            // graceful degradation: fall back to NMT
                            accepted = runCatching {
                                nmt.prepare(src, tgt)
                                translateSmart(nmt, srcText, src, tgt)
                            }.getOrNull()
                        }

                        // Last gate before painting: a result that is mostly symbols, or
                        // contains a vowel-less run, is noise rather than a translation.
                        // The threshold depends on the target language — see LangGuard.
                        if (accepted != null && LangGuard.looksGarbled(accepted, tgt)) {
                            Log.w(TAG, "rejected garbled output #$index: $accepted")
                            accepted = null
                        }

                        // Nothing usable yet. Before falling back to the original text,
                        // try once more with the punctuation and casing stripped: those are
                        // the specific shapes the NMT model refuses to translate, and
                        // showing the untranslated original is what looked like "English
                        // bleeding through the overlay".
                        if (accepted.isNullOrBlank()) {
                            accepted = lastChance(srcText, src, tgt)
                        }

                        if (accepted.isNullOrBlank()) {
                            failures++
                            TranslatedBlock(block, block.text)
                        } else {
                            if (accepted != block.text) cache.put(srcText, src, tgt, accepted)
                            TranslatedBlock(block, accepted)
                        }
                    }
                }
            }.awaitAll()
        }

        // Nothing translated at all → tell the user instead of showing the original text.
        if (failures == budgeted.size) {
            throw TranslationException(
                lastError ?: "Không dịch được nội dung này. Hãy thử chọn đúng ngôn ngữ nguồn thay vì \"Tự động\"."
            )
        }

        onUpdate(phase1)

        // ---- phase 2: optional LLM refinement, strictly time-boxed ----
        // On a dense screen the LLM could otherwise run for a minute and freeze the
        // overlay; a hard wall-clock budget keeps the app responsive.
        if (mode == EngineMode.HYBRID && llmUsable) {
            val candidates = phase1.withIndex()
                .filter { (_, tb) -> tb.source.text.length >= REFINE_MIN_CHARS }
                .sortedByDescending { (_, tb) -> tb.source.text.length }
                .take(REFINE_MAX_BLOCKS)

            if (candidates.isNotEmpty()) {
                withTimeoutOrNull(REFINE_BUDGET_MS) {
                    var current = phase1
                    for ((idx, tb) in candidates) {
                        val refined = runCatching {
                            llm.prepare(src, tgt)
                            llm.translate(tb.source.text, src, tgt)
                        }.getOrNull()
                        if (refined.isNullOrBlank() || refined == tb.translated) continue
                        // Never let a refinement make the output worse than the NMT pass.
                        if (!TextQuality.isPlausibleTranslation(tb.source.text, tgt, refined)) {
                            Log.w(TAG, "rejected implausible refinement #$idx")
                            continue
                        }
                        current = current.toMutableList().also {
                            it[idx] = TranslatedBlock(tb.source, refined, refined = true)
                        }
                        cache.put(tb.source.text, src, tgt, refined)
                        onUpdate(current)
                    }
                }
            }
        }

        return phase1
    }

    /**
     * One last attempt at a block the engine refused to translate.
     *
     * The NMT model is reliably defeated by three shapes: a label ending in a colon, an
     * ALL-CAPS heading, and a string with no sentence-ending punctuation. Stripping all
     * three and asking again recovers a large share of the blocks that previously fell
     * back to showing the original text on screen.
     */
    private suspend fun lastChance(text: String, src: String, tgt: String): String? {
        val simple = text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        if (simple.isBlank() || simple == text) return null
        val out = runCatching {
            nmt.prepare(src, tgt)
            nmt.translate(simple, src, tgt)
        }.getOrNull()
        if (out.isNullOrBlank()) return null
        if (LangGuard.looksGarbled(out, tgt)) return null
        if (TextPolish.looksUntranslated(simple, tgt, out)) return null
        return TextPolish.polish(out, tgt)
    }

    // ---------------------------------------------------------------- quality

    /**
     * Translates one paragraph the way the engine actually wants to be used: one
     * sentence at a time.
     *
     * The NMT model is sentence-oriented. Handing it a 400-character paragraph that was
     * glued together from OCR lines is what produced the two visible defects — a sentence
     * that came back half in English, and Vietnamese with broken spacing. Sentence-level
     * calls fix both, and each sentence is checked afterwards: if it came back
     * untranslated it is retried in the shapes the model refuses to translate (a label
     * ending in a colon, an ALL-CAPS heading, a bullet).
     */
    private suspend fun translateSmart(
        engine: TranslationEngine,
        text: String,
        src: String,
        tgt: String,
    ): String {
        val cleaned = TextPolish.cleanSource(text)
        if (cleaned.isBlank()) return text

        val sentences = TextPolish.splitSentences(cleaned)
        if (sentences.size <= 1) {
            return TextPolish.polish(translateOne(engine, cleaned, src, tgt), tgt)
                .let { Terminology.repairBrands(cleaned, it) }
        }

        val sb = StringBuilder(cleaned.length + 32)
        for (s in sentences) {
            val out = translateOne(engine, s, src, tgt)
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(out)
        }
        val sentenceWise = Terminology.repairBrands(
            cleaned,
            TextPolish.polish(sb.toString(), tgt),
        )

        // Sentence-level calls lose cross-sentence context. If the result still looks
        // untranslated, try the paragraph as a whole and keep whichever scores better.
        if (TextPolish.looksUntranslated(cleaned, tgt, sentenceWise)) {
            val whole = runCatching { engine.translate(cleaned, src, tgt) }.getOrNull()
            if (!whole.isNullOrBlank()) {
                val polished = Terminology.repairBrands(cleaned, TextPolish.polish(whole, tgt))
                if (TextPolish.score(cleaned, tgt, polished) >
                    TextPolish.score(cleaned, tgt, sentenceWise)
                ) {
                    return polished
                }
            }
        }
        return sentenceWise
    }

    /** One sentence, with cache, validation and retry in alternative shapes. */
    private suspend fun translateOne(
        engine: TranslationEngine,
        sentence: String,
        src: String,
        tgt: String,
    ): String {
        val key = sentence.trim()
        if (key.isBlank()) return sentence
        cache.get(key, src, tgt)?.let { return it }

        var best = runCatching { engine.translate(key, src, tgt) }.getOrNull()
        if (best.isNullOrBlank() || TextPolish.looksUntranslated(key, tgt, best)) {
            var bestScore = best?.let { TextPolish.score(key, tgt, it) } ?: -100f
            for (variant in TextPolish.retryVariants(key)) {
                val alt = runCatching { engine.translate(variant, src, tgt) }.getOrNull() ?: continue
                if (TextPolish.looksUntranslated(variant, tgt, alt)) continue
                val sc = TextPolish.score(variant, tgt, alt)
                if (sc > bestScore) {
                    bestScore = sc
                    best = alt
                }
                if (bestScore >= 90f) break
            }
        }

        val out = best?.takeIf { it.isNotBlank() } ?: sentence
        if (out != sentence) cache.put(key, src, tgt, out)
        return out
    }

    /** Single-string translation for the manual input box and quick actions. */
    suspend fun translateText(
        text: String,
        sourceLang: String,
        targetLang: String,
        mode: EngineMode,
        allowLlm: Boolean = false,
    ): String {
        if (text.isBlank()) return ""
        val cleaned = TextPolish.cleanSource(text)
        val src = if (sourceLang == "auto") detectLanguage(cleaned) ?: "en" else sourceLang
        if (src == targetLang) return text
        cache.get(cleaned, src, targetLang)?.let { return it }

        if (mode != EngineMode.FAST && allowLlm && llm.isModelPresent()) {
            val out = runCatching { llm.translate(cleaned, src, targetLang) }.getOrNull()
            if (!out.isNullOrBlank() &&
                TextQuality.isPlausibleTranslation(cleaned, targetLang, out)
            ) {
                val polished = TextPolish.polish(out, targetLang)
                cache.put(cleaned, src, targetLang, polished)
                return polished
            }
        }
        if (!nmt.prepare(src, targetLang)) {
            throw TranslationException(
                "Chưa tải được gói dịch ${Languages.get(src)?.native ?: src} → " +
                    "${Languages.get(targetLang)?.native ?: targetLang}. Cần internet một lần để tải."
            )
        }
        val out = translateSmart(nmt, cleaned, src, targetLang)
        cache.put(cleaned, src, targetLang, out)
        return out
    }

    suspend fun clearCache() = cache.clear()

    fun releaseLlm(force: Boolean = false) = llm.releaseIfIdle(force)

    companion object {
        private const val TAG = "NangPipeline"
        private const val REFINE_MIN_CHARS = 24

        /** How many oversized blocks may be skipped before the budget gives up entirely. */
        private const val MAX_SKIPPED_BLOCKS = 12
        private const val REFINE_MAX_BLOCKS = 3
        private const val REFINE_BUDGET_MS = 4_000L
    }
}
