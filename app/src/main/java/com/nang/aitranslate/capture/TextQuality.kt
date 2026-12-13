package com.nang.aitranslate.capture

/**
 * Writing-system aware text validation.
 *
 * Two separate problems are solved here, and both of them used to surface to the user
 * as "the translation is wrong / shows unreadable characters":
 *
 *  1. **OCR mojibake.** ML Kit ships one recogniser per script. When the Latin model is
 *     pointed at Chinese glyphs it does not return nothing — it returns Latin-1 garbage
 *     such as `æ–‡å—`, because every UTF-8 byte becomes one Latin character. That text
 *     looks like valid Latin to a naive check, gets translated, and produces nonsense.
 *     [looksLikeMojibake] catches the character classes that only ever appear in that
 *     kind of mis-decoding.
 *
 *  2. **Hallucinated translations.** A 270M-parameter model asked to translate will
 *     sometimes emit a repetition loop, echo the prompt, answer in the wrong language
 *     or drift into another script. [isPlausibleTranslation] rejects those outputs so
 *     the caller can fall back to the deterministic NMT engine instead of showing
 *     gibberish on screen.
 */
object TextQuality {

    /** Coarse writing-system families. Enough to validate output, no more. */
    enum class Script { LATIN, HAN, KANA, HANGUL, CYRILLIC, ARABIC, DEVANAGARI, THAI, HEBREW, GREEK, OTHER }

    fun scriptOf(ch: Char): Script = when (ch.code) {
        in 0x0041..0x005A, in 0x0061..0x007A,
        in 0x00C0..0x024F, in 0x1E00..0x1EFF -> Script.LATIN
        in 0x4E00..0x9FFF, in 0x3400..0x4DBF, in 0xF900..0xFAFF -> Script.HAN
        in 0x3040..0x30FF, in 0x31F0..0x31FF -> Script.KANA
        in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> Script.HANGUL
        in 0x0400..0x04FF -> Script.CYRILLIC
        in 0x0600..0x06FF, in 0x0750..0x077F, in 0xFB50..0xFDFF -> Script.ARABIC
        in 0x0900..0x097F -> Script.DEVANAGARI
        in 0x0E00..0x0E7F -> Script.THAI
        in 0x0590..0x05FF -> Script.HEBREW
        in 0x0370..0x03FF -> Script.GREEK
        else -> Script.OTHER
    }

    /** The script a translation into [lang] is expected to be written in. */
    fun expectedScript(lang: String): Script? = when (lang.substringBefore('-')) {
        "zh" -> Script.HAN
        "ja" -> Script.HAN            // Japanese mixes kanji and kana; either is fine
        "ko" -> Script.HANGUL
        "hi", "mr", "ne" -> Script.DEVANAGARI
        "ru", "uk", "bg", "sr", "mk", "be", "kk", "mn" -> Script.CYRILLIC
        "ar", "fa", "ur", "ps", "sd", "ug" -> Script.ARABIC
        "th" -> Script.THAI
        "he", "iw" -> Script.HEBREW
        "el" -> Script.GREEK
        "en", "vi", "fr", "de", "es", "pt", "it", "nl", "id", "ms", "fil", "tl",
        "tr", "pl", "cs", "sk", "sv", "da", "no", "nb", "fi", "hu", "ro", "hr",
        "sl", "lt", "lv", "et", "sq", "ca", "eu", "gl", "af", "sw", "ha", "yo",
        "ig", "zu", "xh", "st", "so", "mt", "cy", "ga", "gd", "lb", "is", "fo",
        "la", "eo", "az", "uz", "kk-Latn" -> Script.LATIN
        else -> null
    }

    // ------------------------------------------------------------------ mojibake

    /**
     * Characters that essentially never appear in real UI copy but are extremely common
     * when UTF-8 bytes are decoded as Latin-1 (the exact failure mode of pointing the
     * Latin OCR model at CJK glyphs).
     */
    private val MOJIBAKE_MARKS = "°±²³µ¶·¸¹º»¼½¾¿×÷¤¦§¨©ª«¬®¯´".toSet()

    /** Classic UTF-8-as-Latin-1 byte pairs. */
    private val MOJIBAKE_PAIRS = arrayOf(
        "â€", "Ã©", "Ã¨", "Ã¢", "Ã ", "Ã¤", "Ã¶", "Ã¼", "ÃŸ",
        "å¤", "å°", "æ–", "æˆ", "çš", "è¿", "ä¸", "ã€", "ã‚",
    )

    fun looksLikeMojibake(s: String): Boolean {
        if (s.isEmpty()) return false
        var marks = 0
        for (ch in s) if (ch in MOJIBAKE_MARKS) marks++
        if (marks >= 2) return true
        if (marks > 0 && marks.toFloat() / s.length > 0.04f) return true
        for (p in MOJIBAKE_PAIRS) if (s.contains(p)) return true
        // C1 control block and the Unicode replacement character are never legitimate.
        for (ch in s) if (ch.code in 0x0080..0x009F || ch.code == 0xFFFD) return true
        return false
    }

    // --------------------------------------------------------------- real content

    private val WORD = Regex("[\\p{L}]{2,}")

    /**
     * True when [s] carries something worth translating: at least one run of two or
     * more letters. Pure numbers, timestamps, bullet glyphs, icon labels and single
     * stray characters are filtered out — translating them individually is what made
     * the overlay look like noise and produced meaningless "translations" of `12:30`.
     */
    fun hasRealWords(s: String): Boolean {
        if (s.length < 2) return false
        if (WORD.containsMatchIn(s)) return true
        // CJK has no spaces, so two-letter runs do not exist there; count glyphs instead.
        var glyphs = 0
        for (ch in s) {
            val sc = scriptOf(ch)
            if (sc == Script.HAN || sc == Script.KANA || sc == Script.HANGUL) glyphs++
        }
        return glyphs >= 2
    }

    /** Fraction of letters in [s] that belong to [script]. */
    fun scriptPurity(s: String, script: Script): Float {
        var letters = 0
        var match = 0
        for (ch in s) {
            if (!ch.isLetter()) continue
            letters++
            val sc = scriptOf(ch)
            if (sc == script || (script == Script.HAN && sc == Script.KANA)) match++
        }
        return if (letters == 0) 0f else match.toFloat() / letters
    }

    /** Dominant writing system of [s], ignoring digits and punctuation. */
    fun dominantScript(s: String): Script {
        val counts = HashMap<Script, Int>()
        for (ch in s) {
            if (!ch.isLetter()) continue
            val sc = scriptOf(ch)
            counts[sc] = (counts[sc] ?: 0) + 1
        }
        if (counts.isEmpty()) return Script.OTHER
        // Kana and Han are the same writing system for our purposes.
        val han = (counts[Script.HAN] ?: 0) + (counts[Script.KANA] ?: 0)
        if (han > 0) counts[Script.HAN] = han
        return counts.maxByOrNull { it.value }?.key ?: Script.OTHER
    }

    // ------------------------------------------------------- translation validity

    private val ALLOWED_PUNCT = ".,;:!?'\"()[]{}<>-–—/\\@#\$%&*+=_|~^`…•·«»“”‘’\"".toSet()

    /** Share of characters that are neither letters, digits, whitespace nor punctuation. */
    fun junkRatio(s: String): Float {
        var total = 0
        var junk = 0
        for (ch in s) {
            if (ch.isWhitespace()) continue
            total++
            if (!ch.isLetterOrDigit() && ch !in ALLOWED_PUNCT) junk++
        }
        return if (total == 0) 1f else junk.toFloat() / total
    }

    /** Detects `abcabcabc` style degeneration, the classic small-model failure. */
    fun hasRepetitionLoop(s: String): Boolean {
        val n = s.length
        if (n < 24) return false
        for (len in 6..24) {
            if (n < len * 3) continue
            val tail = s.substring(n - len * 3)
            val unit = tail.substring(0, len)
            if (unit.isBlank()) continue
            if (tail == unit.repeat(3)) return true
        }
        // A single character repeated more than 8 times in a row is also degenerate.
        var run = 1
        for (i in 1 until n) {
            run = if (s[i] == s[i - 1]) run + 1 else 1
            if (run >= 9 && !s[i].isWhitespace()) return true
        }
        return false
    }

    /**
     * Decides whether [out] is a believable translation of [src] into [tgt].
     *
     * Deliberately conservative: a false negative only costs a fallback to the NMT
     * engine, while a false positive puts unreadable text on the user's screen.
     */
    fun isPlausibleTranslation(src: String, tgt: String, out: String): Boolean {
        val o = out.trim()
        if (o.isEmpty()) return false
        if (o.length > 4000) return false
        if (looksLikeMojibake(o)) return false
        if (hasRepetitionLoop(o)) return false
        if (o.equals(src.trim(), ignoreCase = true)) return false
        if (junkRatio(o) > 0.22f) return false

        val srcLen = src.trim().length.coerceAtLeast(1)
        val ratio = o.length.toFloat() / srcLen
        // CJK <-> Latin legitimately changes length by 2-3x; beyond 8x is nonsense.
        // The floor used to be 0.12, which rejected genuinely terse answers: "Turn on the
        // setting now" -> "Bật" is 0.13, and "Enable dark mode" -> "Được" is 0.16, both
        // perfectly correct. 0.08 still catches a one-word reply to a whole paragraph.
        if (ratio < 0.08f || ratio > 8f) return false

        val expected = expectedScript(tgt) ?: return true
        val letters = o.count { it.isLetter() }
        if (letters < 2) return false
        if (scriptPurity(o, expected) < 0.55f) return false
        return true
    }

    /**
     * Rejects OCR output that cannot belong to the model that produced it. Used to throw
     * away the cross-script garbage that a mismatched recogniser emits.
     */
    fun isPlausibleOcr(text: String, script: com.nang.aitranslate.translate.OcrScript): Boolean {
        if (!hasRealWords(text)) return false
        if (looksLikeMojibake(text)) return false
        val family = when (script) {
            com.nang.aitranslate.translate.OcrScript.LATIN -> Script.LATIN
            com.nang.aitranslate.translate.OcrScript.CHINESE -> Script.HAN
            com.nang.aitranslate.translate.OcrScript.JAPANESE -> Script.HAN
            com.nang.aitranslate.translate.OcrScript.KOREAN -> Script.HANGUL
            com.nang.aitranslate.translate.OcrScript.DEVANAGARI -> Script.DEVANAGARI
        }
        // The Latin model may legitimately return a few accented letters, but if the
        // text is mostly CJK it was reading glyphs it does not understand.
        if (script == com.nang.aitranslate.translate.OcrScript.LATIN) {
            return scriptPurity(text, Script.LATIN) >= 0.75f
        }
        return scriptPurity(text, family) >= 0.6f
    }
}
