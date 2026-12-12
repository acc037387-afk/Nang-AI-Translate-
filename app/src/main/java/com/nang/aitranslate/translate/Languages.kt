package com.nang.aitranslate.translate

/**
 * Script families supported by the bundled OCR models.
 * Latin covers Vietnamese, English and most European languages.
 */
enum class OcrScript { LATIN, CHINESE, JAPANESE, KOREAN, DEVANAGARI }

data class Language(
    val code: String,
    val native: String,
    val vi: String,
    val en: String,
    val script: OcrScript,
) {
    val flag: String
        get() = when (code) {
            "vi" -> "🇻🇳"; "en" -> "🇬🇧"; "zh" -> "🇨🇳"; "ja" -> "🇯🇵"; "ko" -> "🇰🇷"
            "th" -> "🇹🇭"; "id" -> "🇮🇩"; "ms" -> "🇲🇾"; "fil" -> "🇵🇭"; "fr" -> "🇫🇷"
            "de" -> "🇩🇪"; "es" -> "🇪🇸"; "it" -> "🇮🇹"; "pt" -> "🇵🇹"; "ru" -> "🇷🇺"
            "ar" -> "🇸🇦"; "hi" -> "🇮🇳"; "bn" -> "🇧🇩"; "tr" -> "🇹🇷"; "nl" -> "🇳🇱"
            "pl" -> "🇵🇱"; "uk" -> "🇺🇦"; "cs" -> "🇨🇿"; "sv" -> "🇸🇪"; "da" -> "🇩🇰"
            "fi" -> "🇫🇮"; "no" -> "🇳🇴"; "el" -> "🇬🇷"; "he" -> "🇮🇱"; "fa" -> "🇮🇷"
            "ur" -> "🇵🇰"; "ta" -> "🇱🇰"; "te" -> "🇮🇳"; "gu" -> "🇮🇳"; "mr" -> "🇮🇳"
            "kn" -> "🇮🇳"; "ml" -> "🇮🇳"; "ro" -> "🇷🇴"; "hu" -> "🇭🇺"; "sk" -> "🇸🇰"
            "bg" -> "🇧🇬"; "hr" -> "🇭🇷"; "sr" -> "🇷🇸"; "sl" -> "🇸🇮"; "lt" -> "🇱🇹"
            "lv" -> "🇱🇻"; "et" -> "🇪🇪"; "is" -> "🇮🇸"; "ga" -> "🇮🇪"; "cy" -> "🏴"
            "ca" -> "🏴"; "gl" -> "🏴"; "sq" -> "🇦🇱"; "mk" -> "🇲🇰"; "af" -> "🇿🇦"
            "sw" -> "🇰🇪"; "zu" -> "🇿🇦"; "be" -> "🇧🇾"; "ka" -> "🇬🇪"; "mt" -> "🇲🇹"
            "eo" -> "🌍"; else -> "🌐"
        }
}

object Languages {

    /** Every language ML Kit's on-device NMT can translate to/from. */
    val all: List<Language> = listOf(
        Language("vi", "Tiếng Việt", "Tiếng Việt", "Vietnamese", OcrScript.LATIN),
        Language("en", "English", "Tiếng Anh", "English", OcrScript.LATIN),
        Language("zh", "中文", "Tiếng Trung", "Chinese", OcrScript.CHINESE),
        Language("ja", "日本語", "Tiếng Nhật", "Japanese", OcrScript.JAPANESE),
        Language("ko", "한국어", "Tiếng Hàn", "Korean", OcrScript.KOREAN),
        Language("th", "ไทย", "Tiếng Thái", "Thai", OcrScript.LATIN),
        Language("id", "Bahasa Indonesia", "Tiếng Indonesia", "Indonesian", OcrScript.LATIN),
        Language("ms", "Bahasa Melayu", "Tiếng Mã Lai", "Malay", OcrScript.LATIN),
        Language("fil", "Filipino", "Tiếng Philippines", "Filipino", OcrScript.LATIN),
        Language("fr", "Français", "Tiếng Pháp", "French", OcrScript.LATIN),
        Language("de", "Deutsch", "Tiếng Đức", "German", OcrScript.LATIN),
        Language("es", "Español", "Tiếng Tây Ban Nha", "Spanish", OcrScript.LATIN),
        Language("it", "Italiano", "Tiếng Ý", "Italian", OcrScript.LATIN),
        Language("pt", "Português", "Tiếng Bồ Đào Nha", "Portuguese", OcrScript.LATIN),
        Language("ru", "Русский", "Tiếng Nga", "Russian", OcrScript.LATIN),
        Language("nl", "Nederlands", "Tiếng Hà Lan", "Dutch", OcrScript.LATIN),
        Language("pl", "Polski", "Tiếng Ba Lan", "Polish", OcrScript.LATIN),
        Language("uk", "Українська", "Tiếng Ukraina", "Ukrainian", OcrScript.LATIN),
        Language("cs", "Čeština", "Tiếng Séc", "Czech", OcrScript.LATIN),
        Language("ro", "Română", "Tiếng Romania", "Romanian", OcrScript.LATIN),
        Language("hu", "Magyar", "Tiếng Hungary", "Hungarian", OcrScript.LATIN),
        Language("sk", "Slovenčina", "Tiếng Slovak", "Slovak", OcrScript.LATIN),
        Language("bg", "Български", "Tiếng Bulgaria", "Bulgarian", OcrScript.LATIN),
        Language("hr", "Hrvatski", "Tiếng Croatia", "Croatian", OcrScript.LATIN),
        Language("sr", "Српски", "Tiếng Serbia", "Serbian", OcrScript.LATIN),
        Language("sl", "Slovenščina", "Tiếng Slovenia", "Slovenian", OcrScript.LATIN),
        Language("lt", "Lietuvių", "Tiếng Litva", "Lithuanian", OcrScript.LATIN),
        Language("lv", "Latviešu", "Tiếng Latvia", "Latvian", OcrScript.LATIN),
        Language("et", "Eesti", "Tiếng Estonia", "Estonian", OcrScript.LATIN),
        Language("is", "Íslenska", "Tiếng Iceland", "Icelandic", OcrScript.LATIN),
        Language("ga", "Gaeilge", "Tiếng Ireland", "Irish", OcrScript.LATIN),
        Language("cy", "Cymraeg", "Tiếng Wales", "Welsh", OcrScript.LATIN),
        Language("ca", "Català", "Tiếng Catalan", "Catalan", OcrScript.LATIN),
        Language("gl", "Galego", "Tiếng Galicia", "Galician", OcrScript.LATIN),
        Language("sq", "Shqip", "Tiếng Albania", "Albanian", OcrScript.LATIN),
        Language("mk", "Македонски", "Tiếng Macedonia", "Macedonian", OcrScript.LATIN),
        Language("af", "Afrikaans", "Tiếng Afrikaans", "Afrikaans", OcrScript.LATIN),
        Language("sw", "Kiswahili", "Tiếng Swahili", "Swahili", OcrScript.LATIN),
        Language("zu", "isiZulu", "Tiếng Zulu", "Zulu", OcrScript.LATIN),
        Language("be", "Беларуская", "Tiếng Belarus", "Belarusian", OcrScript.LATIN),
        Language("ka", "ქართული", "Tiếng Georgia", "Georgian", OcrScript.LATIN),
        Language("mt", "Malti", "Tiếng Malta", "Maltese", OcrScript.LATIN),
        Language("eo", "Esperanto", "Tiếng Esperanto", "Esperanto", OcrScript.LATIN),
        Language("ar", "العربية", "Tiếng Ả Rập", "Arabic", OcrScript.LATIN),
        Language("fa", "فارسی", "Tiếng Ba Tư", "Persian", OcrScript.LATIN),
        Language("he", "עברית", "Tiếng Do Thái", "Hebrew", OcrScript.LATIN),
        Language("ur", "اردو", "Tiếng Urdu", "Urdu", OcrScript.LATIN),
        Language("hi", "हिन्दी", "Tiếng Hindi", "Hindi", OcrScript.DEVANAGARI),
        Language("bn", "বাংলা", "Tiếng Bengal", "Bengali", OcrScript.DEVANAGARI),
        Language("ta", "தமிழ்", "Tiếng Tamil", "Tamil", OcrScript.DEVANAGARI),
        Language("te", "తెలుగు", "Tiếng Telugu", "Telugu", OcrScript.DEVANAGARI),
        Language("gu", "ગુજરાતી", "Tiếng Gujarati", "Gujarati", OcrScript.DEVANAGARI),
        Language("mr", "मराठी", "Tiếng Marathi", "Marathi", OcrScript.DEVANAGARI),
        Language("kn", "ಕನ್ನಡ", "Tiếng Kannada", "Kannada", OcrScript.DEVANAGARI),
        Language("ml", "മലയാളം", "Tiếng Malayalam", "Malayalam", OcrScript.DEVANAGARI),
        Language("tr", "Türkçe", "Tiếng Thổ Nhĩ Kỳ", "Turkish", OcrScript.LATIN),
        Language("el", "Ελληνικά", "Tiếng Hy Lạp", "Greek", OcrScript.LATIN),
    )

    private val byCode = all.associateBy { it.code }

    fun get(code: String): Language? = byCode[code]

    fun name(code: String, viUi: Boolean = true): String {
        if (code == "auto") return if (viUi) "Tự động nhận diện" else "Detect automatically"
        val l = byCode[code] ?: return code
        return l.native
    }

    /** Primary languages surfaced first in the picker. */
    val priority: List<String> = listOf("vi", "en", "zh", "ja", "ko")

    val autoDetect = Language("auto", "Tự động", "Tự động nhận diện", "Auto-detect", OcrScript.LATIN)

    /** OCR script to use for a given source language code. */
    fun scriptFor(code: String): OcrScript = when (code) {
        "zh" -> OcrScript.CHINESE
        "ja" -> OcrScript.JAPANESE
        "ko" -> OcrScript.KOREAN
        "hi", "bn", "ta", "te", "gu", "mr", "kn", "ml" -> OcrScript.DEVANAGARI
        else -> OcrScript.LATIN
    }
}
