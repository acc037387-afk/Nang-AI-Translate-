package com.nang.aitranslate.translate

import android.content.Context
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.nang.aitranslate.capture.awaitTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * On-device neural machine translation.
 *
 * Models are ~30 MB per language and are downloaded once, then the engine works
 * completely offline. No API key, no account, no server, no quota.
 *
 * Design notes:
 *  * One [Translator] per language pair is cached and reused — creating a translator
 *    per call is the #1 reason such apps feel slow.
 *  * Long text is split on sentence boundaries before translation so the NMT model
 *    never truncates.
 *  * Everything runs on [Dispatchers.Default]; the UI thread never blocks.
 */
class NmtEngine(private val context: Context) : TranslationEngine {

    override val id: String = "nmt"

    private val translators = ConcurrentHashMap<String, Translator>()
    private val prepareLocks = ConcurrentHashMap<String, Mutex>()

    private fun key(src: String, tgt: String) = "$src>$tgt"

    private fun supported(code: String): Boolean =
        runCatching { TranslateLanguage.fromLanguageTag(code) != null }.getOrDefault(false)

    private fun translator(src: String, tgt: String): Translator {
        require(supported(src)) { "unsupported source: $src" }
        require(supported(tgt)) { "unsupported target: $tgt" }
        return translators.getOrPut(key(src, tgt)) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.fromLanguageTag(src)!!)
                .setTargetLanguage(TranslateLanguage.fromLanguageTag(tgt)!!)
                .build()
            Translation.getClient(options)
        }
    }

    override fun isReady(src: String, tgt: String): Boolean = modelsReady.getOrDefault(key(src, tgt), false)

    private val modelsReady = ConcurrentHashMap<String, Boolean>()

    override suspend fun prepare(src: String, tgt: String, onProgress: (Int) -> Unit): Boolean {
        if (src == tgt) return true
        if (!supported(src) || !supported(tgt)) return false
        if (modelsReady[key(src, tgt)] == true) return true

        val lock = prepareLocks.getOrPut(key(src, tgt)) { Mutex() }
        return lock.withLock {
            if (modelsReady[key(src, tgt)] == true) return@withLock true
            withContext(Dispatchers.IO) {
                onProgress(0)
                val t = runCatching { translator(src, tgt) }.getOrNull() ?: return@withContext false
                val ok = runCatching {
                    t.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
                    true
                }.getOrDefault(false)
                if (ok) {
                    modelsReady[key(src, tgt)] = true
                    onProgress(100)
                }
                ok
            }
        }
    }

    override suspend fun translate(text: String, src: String, tgt: String): String {
        if (src == tgt) return text
        if (text.isBlank()) return text
        if (!supported(src) || !supported(tgt)) {
            throw TranslationException("Ngôn ngữ chưa được hỗ trợ ngoại tuyến: $src → $tgt")
        }
        val t = translator(src, tgt)
        return withContext(Dispatchers.Default) {
            val chunks = chunk(text)
            val sb = StringBuilder(text.length + 32)
            for ((i, chunk) in chunks.withIndex()) {
                val out = t.translate(chunk).awaitTask()
                if (i > 0 && !TextUtilsNeedsSpace(chunks[i - 1], out)) sb.append(' ')
                sb.append(out)
            }
            sb.toString()
        }
    }

    private fun TextUtilsNeedsSpace(prev: String, next: String): Boolean {
        if (prev.isEmpty() || next.isEmpty()) return false
        val a = prev.last(); val b = next.first()
        val cjkA = com.nang.aitranslate.capture.TextUtils.isCjk(a)
        val cjkB = com.nang.aitranslate.capture.TextUtils.isCjk(b)
        return !(cjkA || cjkB)
    }

    /** Split on sentence boundaries, keeping chunks under ~900 characters. */
    private fun chunk(text: String, limit: Int = 900): List<String> {
        if (text.length <= limit) return listOf(text)
        val out = ArrayList<String>(text.length / limit + 2)
        val sentences = text.split(Regex("(?<=[.!?。！？；;\\n])\\s*"))
        val sb = StringBuilder()
        for (s in sentences) {
            if (s.isEmpty()) continue
            if (sb.isNotEmpty() && sb.length + s.length > limit) {
                out.add(sb.toString()); sb.setLength(0)
            }
            if (s.length > limit) {
                // hard split an over-long sentence
                var i = 0
                while (i < s.length) {
                    val end = minOf(i + limit, s.length)
                    out.add(s.substring(i, end))
                    i = end
                }
            } else {
                sb.append(s)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out.ifEmpty { listOf(text) }
    }

    override fun close() {
        translators.values.forEach { runCatching { it.close() } }
        translators.clear()
        modelsReady.clear()
    }
}
