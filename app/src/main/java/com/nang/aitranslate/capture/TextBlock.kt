package com.nang.aitranslate.capture

import com.nang.aitranslate.translate.OcrScript

import android.graphics.Rect

/**
 * One unit of on-screen text together with the exact screen rectangle it occupies.
 * The rectangle is what allows the overlay to paint the translation *in place*.
 */
data class TextBlock(
    val text: String,
    val rect: Rect,
    val confidence: Float = 1f,
    val source: Source = Source.ACCESSIBILITY,
    /**
     * How many visual lines of the original screen this block covers.
     *
     * Used by the overlay to recover the *original* line height
     * (`rect.height() / lines`) so the translation can be drawn at a size that matches
     * the text it replaces instead of one flat size for the whole screen.
     */
    val lines: Int = 1,
) {
    enum class Source { ACCESSIBILITY, OCR, MANUAL }

    val area: Int get() = rect.width() * rect.height()

    fun shifted(dx: Int, dy: Int) = copy(rect = Rect(rect.left + dx, rect.top + dy, rect.right + dx, rect.bottom + dy))
}

/** A translated block, ready for rendering. */
data class TranslatedBlock(
    val source: TextBlock,
    val translated: String,
    val refined: Boolean = false,
)

object TextUtils {

    private val CJK = Regex("[\\u3040-\\u30ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uac00-\\ud7af]")
    private val LETTER = Regex("[\\p{L}\\p{N}]")

    fun isCjk(ch: Char): Boolean =
        ch.code in 0x3040..0x30FF || ch.code in 0x3400..0x4DBF ||
            ch.code in 0x4E00..0x9FFF || ch.code in 0xAC00..0xD7AF

    fun hasContent(s: String): Boolean = LETTER.containsMatchIn(s)

    fun isMostlyCjk(s: String): Boolean {
        val letters = s.count { !it.isWhitespace() }
        if (letters == 0) return false
        return CJK.findAll(s).count().toFloat() / letters > 0.4f
    }

    /** Join two fragments with the typographically correct separator. */
    fun join(a: String, b: String): String {
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val la = a.last()
        val fb = b.first()
        // A line that ends in a hyphen was almost certainly hyphenated by the layout, not
        // by the writer ("trans-" / "lation"). Glue the halves back into one word, which
        // is also what stops the engine from translating two meaningless fragments.
        if (la == '-' && b.firstOrNull()?.isLowerCase() == true) {
            return a.dropLast(1) + b
        }
        val noSpace = isCjk(la) || isCjk(fb) || la == '-' || fb == '-' || fb in ",.;:!?%)]}"
        return if (noSpace) a + b else "$a $b"
    }

    /**
     * Repairs the small, mechanical damage OCR does to a line of text.
     *
     * None of these rules change the meaning; they only remove the noise that made the
     * translator produce broken output (a space before every comma, quotes dropped into
     * the middle of a word, a `|` used for `l`, doubled spaces).
     */
    fun repairOcr(s: String): String {
        var t = s.replace('\u00A0', ' ').replace("\u200B", "")
        // Smart quotes that OCR sometimes drops into the middle of a word.
        t = t.replace(Regex("(?<=\\p{L})[\u2018\u2019\u02BC](?=\\p{L})"), "'")
        t = t.replace(Regex("\\s+([,.;:!?%)\\]}])"), "$1")
        t = t.replace(Regex("([(\\[{])\\s+"), "$1")
        t = t.replace(Regex("[ \\t]{2,}"), " ")
        // A lone vertical bar between letters is a mis-read lower-case l.
        t = t.replace(Regex("(?<=\\p{Ll})\\|(?=\\p{Ll})"), "l")
        // Stray leading bullet glyphs / box drawing characters carry no meaning.
        t = t.replace(Regex("^[\\u2022\\u25CF\\u25AA\\u25A0\\u00B7\\-\\u2013\\u2014\\s]+"), "")
        return t.trim()
    }

    /** Rough script guess from raw text — used to pick the right OCR model. */
    fun guessScript(text: String): OcrScript {
        var hangul = 0; var kana = 0; var han = 0; var deva = 0; var latin = 0
        for (ch in text) {
            when {
                ch.code in 0xAC00..0xD7AF -> hangul++
                ch.code in 0x3040..0x30FF -> kana++
                ch.code in 0x4E00..0x9FFF -> han++
                ch.code in 0x0900..0x097F -> deva++
                ch.isLetter() -> latin++
            }
        }
        return when {
            hangul > 0 && hangul >= han -> OcrScript.KOREAN
            kana > 0 -> OcrScript.JAPANESE
            han > 0 -> OcrScript.CHINESE
            deva > 0 -> OcrScript.DEVANAGARI
            else -> OcrScript.LATIN
        }
    }

    /** Normalises whitespace without destroying meaningful line structure. */
    fun clean(s: String): String = s.replace('\u00A0', ' ')
        .replace(Regex("[ \\t]{2,}"), " ")
        .trim()
}
