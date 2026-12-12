package com.nang.aitranslate.translate

/**
 * A translation backend. Two implementations exist:
 *
 *  * [NmtEngine]  – ML Kit neural machine translation, bundled on-device models,
 *                   tens of milliseconds, ~30 MB RAM. The workhorse.
 *  * [LlmEngine]  – Gemma 3 270M running through MediaPipe's open-source LLM runtime.
 *                   Slower, but genuinely understands idioms, slang and context.
 *
 * Both are 100 % on-device, free, key-less and work with the radio turned off.
 */
interface TranslationEngine {

    val id: String

    /** True when every model needed for this pair is already on disk. */
    fun isReady(src: String, tgt: String): Boolean

    /**
     * Makes sure the models for [src] → [tgt] are available.
     * @param onProgress 0..100, or -1 when the size is unknown.
     * @return true when ready to translate.
     */
    suspend fun prepare(src: String, tgt: String, onProgress: (Int) -> Unit = {}): Boolean

    /** Translate a single chunk. Must be safe to call concurrently. */
    suspend fun translate(text: String, src: String, tgt: String): String

    fun close()
}

class TranslationException(message: String, cause: Throwable? = null) : Exception(message, cause)
