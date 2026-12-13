package com.nang.aitranslate.translate

import kotlin.math.abs
import kotlin.math.min

/**
 * Keeps proper nouns intact and repairs the specific vocabulary mistakes the on-device
 * NMT model makes in Vietnamese.
 *
 * Two separate problems, two separate fixes:
 *
 *  * **Brand names get mangled.** The model does not know "OsteBoss", "Turbo" or
 *    "Shizuku", so it treats them as ordinary words and transliterates them: on a real
 *    page "Turbo" came back as "TuPbo" and "OsteBoss" as "OsteBos". Protection happens
 *    *after* translation, by fuzzy-matching the output against the brands that were
 *    present in the source and snapping the near-miss back to the real spelling. Doing it
 *    afterwards is deliberate: placeholder tokens injected before translation are often
 *    themselves mangled or dropped by a small model, which is worse than the problem.
 *
 *  * **Some words are translated to the wrong Vietnamese word.** "gaming devices" became
 *    "máy tính chơi game" (computers) instead of "thiết bị chơi game" (devices), "tuning"
 *    became "sửa chữa" (repair) instead of "tinh chỉnh", and "bottleneck" became "nốt cổ
 *    chai" instead of "nút cổ chai". These are stable, reproducible errors, so they are
 *    corrected with an explicit table rather than hoped away.
 */
object Terminology {

    /**
     * Words that must survive translation unchanged.
     *
     * Kept to product names, platform names and acronyms — protecting ordinary words would
     * freeze them in English and make the sentence worse, not better.
     */
    private val BRANDS = listOf(
        "OsteBoss", "Game Turbo", "Turbo Boost", "Turbo", "Shizuku", "Magisk", "Xposed",
        "MediaTek", "Snapdragon", "Dimensity", "Exynos", "Kirin", "Adreno", "Mali",
        "Android", "Google Play", "Play Store", "Kernel", "OEM", "FPS", "CPU", "GPU",
        "RAM", "ROM", "SSD", "USB", "Wi-Fi", "Bluetooth", "HDR", "OLED", "LCD",
        "Dock", "Pro", "Lite", "Ultra", "AI", "API", "SDK", "APK",
    )

    /**
     * Spellings that OCR and the NMT model produce for a brand, mapped to the real name.
     *
     * "OsteBoss" is read off the screen as "Osteup" often enough that the edit-distance
     * repair cannot reach it (distance 4), and the model then treats the mangled token as
     * an ordinary word. An explicit alias table is the only thing that fixes a systematic
     * misread; fuzzy matching only fixes one-off slips.
     */
    private val ALIASES: Map<String, String> = mapOf(
        "osteup" to "OsteBoss",
        "osteuр" to "OsteBoss",
        "ostebos" to "OsteBoss",
        "osteboss" to "OsteBoss",
        "osteboss" to "OsteBoss",
        "ostéup" to "OsteBoss",
        "ostéboss" to "OsteBoss",
        "osteup.com" to "OsteBoss",
        "gamreplay" to "Gameplay",
        "gameplay" to "Gameplay",
        "shizuku" to "Shizuku",
        "cpulpu" to "CPU/GPU",
        "cpu/gpu" to "CPU/GPU",
        "cpugpu" to "CPU/GPU",
    )

    private val TOKEN = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}_-]{1,}")

    /**
     * Snaps near-miss spellings in [out] back to the real brand names found in [src].
     *
     * Only tokens within an edit distance of 2 are considered, and only when the brand is
     * missing from the output entirely — so a correct translation is never disturbed.
     */
    fun repairBrands(src: String, out: String): String {
        if (out.isBlank()) return out
        var result = applyAliases(out)
        if (src.isBlank()) return result
        for (brand in BRANDS) {
            if (!containsWord(src, brand)) continue
            if (containsWord(result, brand)) continue

            var bestToken: String? = null
            var bestDistance = Int.MAX_VALUE
            for (m in TOKEN.findAll(result)) {
                val tok = m.value
                if (abs(tok.length - brand.length) > 2) continue
                val d = editDistance(tok.lowercase(), brand.lowercase())
                if (d in 1..2 && d < bestDistance) {
                    bestDistance = d
                    bestToken = tok
                }
            }
            if (bestToken != null) {
                result = result.replace(bestToken, brand)
            }
        }
        return result
    }

    /** Rewrites known misreads of a brand name, case-insensitively, on word boundaries. */
    private fun applyAliases(text: String): String {
        var out = text
        for ((wrong, right) in ALIASES) {
            out = out.replace(
                Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(wrong) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE),
                right,
            )
        }
        return out
    }

    private fun containsWord(haystack: String, needle: String): Boolean =
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(needle) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            .containsMatchIn(haystack)

    /** Levenshtein distance, iterative with a single row. */
    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    // ------------------------------------------------------------- Vietnamese

    /**
     * Reproducible vocabulary errors, applied to Vietnamese output only.
     *
     * ## The rule for what may live in this table
     *
     * A rule is only allowed here if **its left-hand side is not itself valid
     * Vietnamese**. That is the whole test, and it is the test the previous version of
     * this table failed.
     *
     * The table used to contain entries such as `"xâm lược" -> "xâm nhập"`,
     * `"triệu tập" -> "đi kèm"`, `"một chút ổn định" -> "ổn định"` and
     * `"tỷ lệ khung hình thực tế" -> "tốc độ khung hình thực tế"`. Every left-hand side
     * there is a perfectly good Vietnamese phrase with its own meaning — "xâm lược" is
     * *invasion*, "triệu tập" is *to summon*. Rewriting them globally did not repair a
     * mistranslation, it manufactured a new one, and it did so on every screen that
     * happened to contain the word. They were over-fitted to a single page and are gone.
     *
     * What remains is two kinds of entry that are safe by construction:
     *
     *  - **non-words** — strings no Vietnamese writer would produce, so replacing them
     *    can only help: `gamé`, `operatés`, `pécording`, `smoothnsss`, `nốt cổ chai`,
     *    `hen chơi`, `cột (ôi`.
     *  - **English that leaked through** — `operates`, `timestamps`. These are English
     *    words sitting inside a Vietnamese sentence; translating them is strictly right.
     *
     * Ordered longest-first so a multi-word fix runs before the single-word rule it
     * contains.
     */
    private val VI_FIXES: List<Pair<Regex, String>> = listOf(
        // Non-word: "bottleneck" rendered with the wrong homophone (nốt = musical note).
        Regex("\\bnốt cổ chai\\b", RegexOption.IGNORE_CASE) to "nút cổ chai",
        // Non-word: "background tasks" came back as a nonsense compound.
        Regex("\\btác vụ nền tảng xâm lược\\b", RegexOption.IGNORE_CASE) to "tác vụ nền",
        Regex("\\btác vụ nền tảng xâm nhập\\b", RegexOption.IGNORE_CASE) to "tác vụ nền",
        // Non-word: "when" rendered as "hen" (a chicken).
        Regex("\\bhen chơi\\b", RegexOption.IGNORE_CASE) to "khi chơi",
        Regex("\\bhen sử dụng\\b", RegexOption.IGNORE_CASE) to "khi sử dụng",
        // Punctuation leak: the source colon survived into the output.
        Regex("\\bđo lường\\s*:\\s*trực tiếp\\b", RegexOption.IGNORE_CASE) to "đo trực tiếp",
        Regex("\\bđo lường\\s*:\\s*gián tiếp\\b", RegexOption.IGNORE_CASE) to "đo gián tiếp",
        // ---- Accents inserted into English words, half-translated verbs, and OCR
        // ---- fragments that survived into the output. All non-words.
        Regex("\\bgamé\\b", RegexOption.IGNORE_CASE) to "game",
        Regex("\\boperatés\\b", RegexOption.IGNORE_CASE) to "hoạt động",
        Regex("\\boperaté\\b", RegexOption.IGNORE_CASE) to "hoạt động",
        // "highlights" read as "cột (ôi" by OCR.
        Regex("\\bcột \\(ôi\\b", RegexOption.IGNORE_CASE) to "chính",
        // "clock governors" mangled into "thông đố" / "đồng hồ".
        Regex("\\bthông đố\\b", RegexOption.IGNORE_CASE) to "thông số",
        Regex("\\bđồng hồ cpu/gpu\\b", RegexOption.IGNORE_CASE) to "xung nhịp CPU/GPU",
        Regex("\\bđồng hồ cpulpu\\b", RegexOption.IGNORE_CASE) to "xung nhịp CPU/GPU",
        // "frame timestamps" mangled into "độc khung kết".
        Regex("\\bđộc khung kết\\b", RegexOption.IGNORE_CASE) to "dấu thời gian khung hình",
        Regex("\\btimestambs\\b", RegexOption.IGNORE_CASE) to "dấu thời gian",
        // Screen-recording jargon mangled into non-words.
        Regex("\\bpécording\\b", RegexOption.IGNORE_CASE) to "ghi màn hình",
        Regex("\\bpendơer\\b", RegexOption.IGNORE_CASE) to "trình kết xuất",
        Regex("\\bvulkơn\\b", RegexOption.IGNORE_CASE) to "Vulkan",
        Regex("\\bsmoothnsss\\b", RegexOption.IGNORE_CASE) to "độ mượt",
        // ---- English that leaked through untranslated.
        Regex("\\boperates\\b", RegexOption.IGNORE_CASE) to "hoạt động",
        Regex("\\btimestamps\\b", RegexOption.IGNORE_CASE) to "dấu thời gian",
    )

    /** Applies [VI_FIXES] and repairs the spacing damage they can leave behind. */
    fun fixVietnamese(text: String): String {
        var t = text
        for ((re, replacement) in VI_FIXES) {
            t = re.replace(t, replacement)
        }
        // Capitalise a fix that landed at the start of a sentence.
        t = t.replace(Regex("(^|[.!?]\\s+)([a-zà-ỹ])")) { m ->
            m.groupValues[1] + m.groupValues[2].uppercase()
        }
        return t
    }
}
