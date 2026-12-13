package com.nang.aitranslate.translate

/**
 * Decides whether a captured block is already in the language we are translating *into*.
 *
 * This exists because of a failure that looks like a translation bug but is not one: the
 * overlay is a normal window, so a screen capture contains it. On the second pass the app
 * read back its own Vietnamese, translated that, and drew the result on top of the first
 * pass — producing stacked, half-erased, unreadable text and nonsense words like
 * "Cpulpu" and "PRUNEL-LEE" that are OCR of two languages overlapping.
 *
 * Hiding the overlay during capture is the real fix. This is the second line of defence:
 * even if a frame arrives late and still shows our own text, nothing that is already in
 * the target language is ever handed to the translator, so the loop cannot start.
 */
object LangGuard {

    /**
     * Letters that only Vietnamese uses (or uses with a tone mark).
     *
     * Latin-with-diacritics is shared with French, Portuguese and Polish, but this exact
     * set — ă â đ ê ô ơ ư plus the six tone marks on the plain vowels — is Vietnamese in
     * practice, and a single one of them is already strong evidence.
     */
    private const val VI_MARKS = "ăâđêôơưĂÂĐÊÔƠƯáàảãạắằẳẵặấầẩẫậéèẻẽẹếềểễệíìỉĩịóòỏõọốồổỗộớờởỡợúùủũụứừửữựýỳỷỹỵ"

    /** A block needs at least this many marked letters before it is called Vietnamese. */
    private const val MIN_MARKS = 2

    /** ...and this share of its letters, so a stray accent in English is not enough. */
    private const val MIN_RATIO = 0.04f

    fun looksVietnamese(text: String): Boolean {
        var marks = 0
        var letters = 0
        for (ch in text) {
            if (!ch.isLetter()) continue
            letters++
            if (VI_MARKS.indexOf(ch) >= 0) marks++
        }
        if (letters < 4) return false
        return marks >= MIN_MARKS && marks.toFloat() / letters >= MIN_RATIO
    }

    /**
     * True when [text] should not be sent to the translator at all.
     *
     * Only applied when the target is Vietnamese: translating Vietnamese into Vietnamese
     * can only ever make it worse, and it is exactly what the capture loop used to do.
     */
    fun alreadyTarget(text: String, targetLang: String): Boolean {
        if (targetLang != "vi") return false
        val t = text.trim()
        if (t.isEmpty()) return true
        return looksVietnamese(t)
    }

    /**
     * True when a block carries no meaning worth translating: pure digits, punctuation,
     * a single symbol, or a lone icon label. Sending these to the engine costs time and
     * occasionally returns a hallucinated word that then gets painted over real content.
     */
    fun isNoise(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        var letters = 0
        for (ch in t) if (ch.isLetter()) letters++
        if (letters == 0) return true
        if (letters == 1 && t.length <= 2) return true
        // "•", "|", "»", "1.", "..." and friends.
        if (letters < 2 && t.length <= 4) return true
        return false
    }

    /**
     * True when a translated string is almost certainly garbage.
     *
     * Used as a last check before painting: if the engine returns something that is mostly
     * symbols, or a token with no vowels at all, the original is kept rather than replacing
     * readable text with noise.
     */
    fun looksGarbled(translated: String, targetLang: String = "vi"): Boolean {
        val t = translated.trim()
        if (t.isEmpty()) return true
        var letters = 0
        var symbols = 0
        for (ch in t) {
            if (ch.isLetter()) letters++ else if (!ch.isWhitespace() && !ch.isDigit()) symbols++
        }
        if (letters == 0) return true
        if (symbols > letters) return true
        // A long run of letters with no vowel is not a word in any Latin-script language.
        //
        // Six is the right ceiling for Vietnamese, where no native word has more than
        // three consonants in a row ("ngh", "tr", "ng"). It is *not* right for English or
        // German: "catchphrases" has a six-consonant run and "Angstschweiß" has eight, so
        // applying the Vietnamese limit everywhere rejected perfectly good translations
        // and left the original English on screen. Outside Vietnamese the bar is raised
        // to nine, which only genuine noise like "cpulpu" or "PRUNELLEE" fails.
        val limit = if (targetLang.startsWith("vi")) 6 else 9
        var run = 0
        for (ch in t.lowercase()) {
            if (ch in 'a'..'z') {
                run++
                if (ch in "aeiouy") run = 0
                if (run >= limit) return true
            } else {
                run = 0
            }
        }
        return false
    }
}
