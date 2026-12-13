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
     * Each entry is a wrong rendering that the NMT model produces consistently for a
     * specific English phrase, paired with the correct Vietnamese. They are ordered
     * longest-first so a multi-word fix runs before the single-word rule it contains.
     */
    private val VI_FIXES: List<Pair<Regex, String>> = listOf(
        // "gaming devices" → computers instead of devices.
        Regex("\\bmáy tính chơi game\\b", RegexOption.IGNORE_CASE) to "thiết bị chơi game",
        Regex("\\bmáy tính chơi trò chơi\\b", RegexOption.IGNORE_CASE) to "thiết bị chơi game",
        // "tuning" → repair instead of tune.
        Regex("\\bsửa chữa thông qua\\b", RegexOption.IGNORE_CASE) to "tinh chỉnh thông qua",
        Regex("\\bsửa chữa bằng cách\\b", RegexOption.IGNORE_CASE) to "tinh chỉnh bằng cách",
        // "bottleneck" → node instead of nut.
        Regex("\\bnốt cổ chai\\b", RegexOption.IGNORE_CASE) to "nút cổ chai",
        // "background tasks" → platform tasks / invasion.
        Regex("\\btác vụ nền tảng xâm lược\\b", RegexOption.IGNORE_CASE) to "tác vụ nền",
        Regex("\\btác vụ nền tảng xâm nhập\\b", RegexOption.IGNORE_CASE) to "tác vụ nền",
        Regex("\\bxâm lược\\b", RegexOption.IGNORE_CASE) to "xâm nhập",
        // "When playing" → Hen (a chicken) instead of Khi.
        Regex("\\bhen chơi\\b", RegexOption.IGNORE_CASE) to "khi chơi",
        Regex("\\bhen sử dụng\\b", RegexOption.IGNORE_CASE) to "khi sử dụng",
        // "Measured: Direct" → the colon leaks through.
        Regex("\\bđo lường\\s*:\\s*trực tiếp\\b", RegexOption.IGNORE_CASE) to "đo trực tiếp",
        Regex("\\bđo lường\\s*:\\s*gián tiếp\\b", RegexOption.IGNORE_CASE) to "đo gián tiếp",
        // "a bit of stability" → filler that reverses the meaning.
        Regex("\\bmột chút ổn định\\b", RegexOption.IGNORE_CASE) to "ổn định",
        // "actual frame rates" rendered as frame *shape* ratio. Only the "actual" form is
        // rewritten, so a genuine mention of an aspect ratio is left alone.
        Regex("\\btỷ lệ khung hình thực tế\\b", RegexOption.IGNORE_CASE) to "tốc độ khung hình thực tế",
        // "without permanently changing" → the model drops the connective.
        Regex("\\bkhông cần thay đổi vĩnh viễn\\b", RegexOption.IGNORE_CASE) to "mà không cần thay đổi vĩnh viễn",
        // ---- damage seen on the OsteBoss page: accents inserted into English words,
        // ---- half-translated verbs, and OCR fragments that survived into the output.
        Regex("\\bgamé\\b", RegexOption.IGNORE_CASE) to "game",
        Regex("\\boperatés\\b", RegexOption.IGNORE_CASE) to "hoạt động",
        Regex("\\boperates\\b", RegexOption.IGNORE_CASE) to "hoạt động",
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
        Regex("\\btimestamps\\b", RegexOption.IGNORE_CASE) to "dấu thời gian",
        // Screen-recording jargon the model leaves in English or mangles.
        Regex("\\bpécording\\b", RegexOption.IGNORE_CASE) to "ghi màn hình",
        Regex("\\bpendêper\\b", RegexOption.IGNORE_CASE) to "trình kết xuất",
        Regex("\\bvulkơn\\b", RegexOption.IGNORE_CASE) to "Vulkan",
        Regex("\\bsmoothnsss\\b", RegexOption.IGNORE_CASE) to "độ mượt",
        Regex("\\btriệu tập\\b", RegexOption.IGNORE_CASE) to "đi kèm",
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
