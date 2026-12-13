package com.nang.aitranslate.translate

import com.nang.aitranslate.capture.TextQuality
import com.nang.aitranslate.capture.TextUtils

/**
 * Everything that happens to text *around* the translator.
 *
 * The on-device NMT model is small and sentence-oriented. Feeding it a 400-character
 * paragraph that was glued together out of OCR lines produces exactly the two defects
 * users reported: half of the paragraph stays in English, and the Vietnamese that does
 * come out has broken spacing and punctuation. This object fixes the input, drives the
 * translation one sentence at a time, notices when a sentence came back untranslated and
 * retries it, and finally tidies the output.
 */
object TextPolish {

    // ------------------------------------------------------------------ input

    /**
     * Prepares an OCR paragraph for the translator.
     *
     * Line breaks are removed on purpose: the NMT model treats a newline as a sentence
     * boundary, so a paragraph that wrapped over five lines used to be translated as five
     * disconnected fragments.
     */
    fun cleanSource(s: String): String {
        var t = s.replace('\n', ' ').replace('\r', ' ')
        t = TextUtils.repairOcr(t)
        t = t.replace(Regex("\\s{2,}"), " ").trim()
        // A trailing colon or bullet from the layout carries no meaning for the model and
        // is a well-known cause of "the sentence came back unchanged".
        t = t.trimEnd(':', '：', '-', '–', '—', '|')
        return t.trim()
    }

    /**
     * Splits [text] into sentences, keeping the terminator with its sentence.
     *
     * Deliberately simple: abbreviation handling is not worth the risk of merging two
     * real sentences, and a wrong split only costs a slightly less fluent join.
     */
    fun splitSentences(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<String>(4)
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            sb.append(ch)
            // A semicolon is *not* a sentence boundary. Splitting there cut clauses in
            // half and the model then translated two fragments with no shared context,
            // which is one of the ways a sentence came back half-translated.
            val end = ch == '.' || ch == '!' || ch == '?' ||
                ch == '。' || ch == '！' || ch == '？'
            if (end) {
                // Absorb trailing quotes/brackets, then break if the next char starts a
                // new sentence (space + capital, or CJK).
                var j = i + 1
                while (j < text.length && text[j] in "\"')]}»”’") { sb.append(text[j]); j++ }
                val next = text.getOrNull(j)
                val boundary = next == null || next == ' ' || next == '\n' ||
                    TextUtils.isCjk(next)
                if (boundary) {
                    out.add(sb.toString().trim())
                    sb.setLength(0)
                }
                i = j
                continue
            }
            i++
        }
        if (sb.isNotBlank()) out.add(sb.toString().trim())
        // A "sentence" of two characters is a fragment; glue it to its neighbour.
        val merged = ArrayList<String>(out.size)
        for (s in out) {
            if (s.length <= 2 && merged.isNotEmpty()) {
                merged[merged.size - 1] = merged.last() + " " + s
            } else {
                merged.add(s)
            }
        }
        return merged.filter { it.isNotBlank() }
    }

    /**
     * Alternative spellings of [s] to try when the first attempt came back untranslated.
     *
     * These are the specific shapes the NMT model refuses to translate: a bare heading,
     * a label ending in a colon, a line that starts with a bullet, an ALL-CAPS label.
     */
    fun retryVariants(s: String): List<String> {
        val out = ArrayList<String>(4)
        val noColon = s.trimEnd(':', '：').trim()
        if (noColon != s && noColon.isNotBlank()) out.add("$noColon.")
        val noBullet = s.replace(Regex("^[\\u2022\\u25CF\\u25AA\\u25A0\\u00B7\\-\\u2013\\u2014\\s]+"), "").trim()
        if (noBullet != s && noBullet.isNotBlank()) out.add(noBullet)
        if (s.any { it.isUpperCase() }) {
            val lower = s.lowercase().replaceFirstChar { it.uppercase() }
            if (lower != s) out.add(lower)
        }
        if (!s.trimEnd().endsWith(".")) out.add(s.trimEnd() + ".")
        return out.distinct().filter { it.isNotBlank() && it != s }
    }

    // -------------------------------------------------------------- detection

    private val WORD = Regex("[\\p{L}\\p{N}']{2,}")

    private fun words(s: String): List<String> =
        WORD.findAll(s.lowercase()).map { it.value }.toList()

    /**
     * True when [out] is basically [src] with nothing translated.
     *
     * Two signals: the output is identical to the input, or most of the input's words
     * survive verbatim in the output. The second catches the common partial case where
     * the model translated the tail of the sentence and left the head alone.
     */
    fun looksUntranslated(src: String, tgt: String, out: String): Boolean {
        val s = src.trim()
        val o = out.trim()
        if (o.isEmpty()) return true
        if (o.equals(s, ignoreCase = true)) return true

        val expected = TextQuality.expectedScript(tgt)
        val outScript = TextQuality.dominantScript(o)
        // Target written in another script: any Latin output is untranslated.
        if (expected != null && expected != TextQuality.Script.LATIN) {
            if (outScript == TextQuality.Script.LATIN) return true
        }
        if (expected == TextQuality.Script.LATIN) {
            val srcScript = TextQuality.dominantScript(s)
            if (srcScript != TextQuality.Script.LATIN) return false
            val sw = words(s)
            if (sw.size < 2) return false
            val ow = words(o).toHashSet()
            val shared = sw.count { it in ow && it.length >= 4 }
            return shared.toFloat() / sw.size >= 0.7f
        }
        return false
    }

    // ----------------------------------------------------------------- output

    /**
     * Tidies a finished translation.
     *
     * Only typography is touched — never the wording. This is what removes the "lỗi chữ"
     * look: a space before a comma, a missing space after one, a sentence that starts with
     * a lower-case letter, doubled punctuation, the source text echoed twice.
     */
    fun polish(out: String, tgt: String): String {
        var s = out.trim()
        if (s.isEmpty()) return s

        // The model sometimes echoes its own answer.
        s = dedupeEcho(s)

        s = s.replace('\u00A0', ' ')
        s = s.replace(Regex("\\s+([,.;:!?%…)\\]}»”’])"), "$1")
        s = s.replace(Regex("([({\\[«“‘])\\s+"), "$1")
        s = s.replace(Regex("([,;:])(?=[^\\s\\d])"), "$1 ")
        s = s.replace(Regex("[ \\t]{2,}"), " ")
        s = s.replace(Regex("([!?])\\1{2,}"), "$1")
        s = s.replace(Regex("\\.{4,}"), "…")
        s = s.replace(Regex("\\s+\\n"), "\n")
        s = s.trim()

        // Capitalise the first letter of the string and of every sentence.
        s = capitaliseSentences(s)

        // Vietnamese typography: no space inside a word, correct question/exclamation
        // spacing, and the low line that OCR likes to leave behind.
        if (tgt.startsWith("vi")) {
            s = s.replace(Regex("\\s+([,.!?;:])"), "$1")
            s = s.replace(Regex("(?<=\\p{L})\\s{2,}(?=\\p{L})"), " ")
            // Vocabulary the model gets consistently wrong ("máy tính" for "devices",
            // "sửa chữa" for "tuning", "nốt cổ chai" for "bottleneck").
            s = Terminology.fixVietnamese(s)
        }
        return s.trim()
    }

    /** `Xin chào. Xin chào.` → `Xin chào.` when the whole string is a doubled echo. */
    private fun dedupeEcho(s: String): String {
        val t = s.trim()
        if (t.length < 12) return t
        val half = t.length / 2
        for (cut in intArrayOf(half, (t.length + 1) / 2)) {
            if (cut <= 0 || cut >= t.length) continue
            val a = t.substring(0, cut).trim()
            val b = t.substring(cut).trim()
            if (a.length >= 6 && a.equals(b, ignoreCase = true)) return a
        }
        return t
    }

    private fun capitaliseSentences(s: String): String {
        val sb = StringBuilder(s.length)
        var startOfSentence = true
        for (ch in s) {
            if (startOfSentence && ch.isLetter()) {
                sb.append(ch.uppercaseChar())
                startOfSentence = false
                continue
            }
            sb.append(ch)
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n' || ch == '。' || ch == '！' || ch == '？') {
                startOfSentence = true
            } else if (!ch.isWhitespace() && ch != '"' && ch != '\'' && ch != '(') {
                // Keep the flag until a letter actually appears.
            }
        }
        return sb.toString()
    }

    /**
     * Heuristic quality score, higher is better. Used to choose between two candidate
     * translations of the same source instead of always trusting the last one.
     */
    fun score(src: String, tgt: String, out: String): Float {
        if (out.isBlank()) return -100f
        var score = 0f
        if (TextQuality.isPlausibleTranslation(src, tgt, out)) score += 40f
        if (!looksUntranslated(src, tgt, out)) score += 30f
        if (TextQuality.junkRatio(out) < 0.05f) score += 10f
        if (!TextQuality.hasRepetitionLoop(out)) score += 10f
        val ratio = out.length.toFloat() / src.length.coerceAtLeast(1)
        // Latin→Latin translations land around 0.9-1.6x; reward that band.
        if (ratio in 0.7f..2.2f) score += 10f
        val expected = TextQuality.expectedScript(tgt)
        if (expected != null) score += 10f * TextQuality.scriptPurity(out, expected)
        return score
    }

    /** Joins two translated fragments without creating a space before punctuation. */
    fun joinTranslated(a: String, b: String): String {
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val last = a.last()
        val first = b.first()
        val glue = TextUtils.isCjk(last) || TextUtils.isCjk(first) ||
            first in ",.;:!?%)]}»”’"
        return if (glue) a + b else "$a $b"
    }
}
