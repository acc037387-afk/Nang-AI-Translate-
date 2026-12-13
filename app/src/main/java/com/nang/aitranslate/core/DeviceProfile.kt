package com.nang.aitranslate.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * Performance tier used to scale every expensive knob of the app:
 * OCR resolution, translation concurrency, debounce interval, block budgets.
 */
enum class PerfTier { LOW, MID, HIGH }

/**
 * Immutable description of the device capabilities plus the derived budgets.
 *
 * The goal is simple: a 2 GB / 4-core phone must never stutter, and a flagship must
 * not be artificially slowed down. Everything is derived from RAM, core count and
 * `ActivityManager.isLowRamDevice` (which OEMs set correctly for Go-edition phones).
 */
data class DeviceProfile(
    val tier: PerfTier,
    val totalRamMb: Int,
    val cores: Int,
    val sdk: Int,
    val lowRamDevice: Boolean,
    /**
     * Pixel budget for the bitmap handed to OCR.
     *
     * This replaced a "longest edge" cap, and the change is the single biggest OCR
     * quality fix in the app. A 1080x2400 screenshot capped to a 1280 px long edge is
     * scaled by 0.53, so a 12 px caption becomes 6 px tall — well under the ~16 px ML Kit
     * needs to separate glyphs, which is why dense screens came back as garbage. Budgeting
     * by total pixels instead lets a normal phone screen through at full resolution while
     * still bounding memory on a 1440p panel.
     */
    val maxOcrPixels: Int,
    /** How many translations may run at the same time. */
    val maxConcurrentTranslations: Int,
    /** Minimum delay between two automatic screen translations. */
    val autoDebounceMs: Long,
    /** Upper bound of text blocks handled in one pass. */
    val maxBlocks: Int,
    /** Upper bound of characters handled in one pass. */
    val maxChars: Int,
    /** Whether the optional on-device LLM may be used at all. */
    val allowLlm: Boolean,
) {
    val isLowEnd: Boolean get() = tier == PerfTier.LOW

    companion object {
        fun detect(ctx: Context): DeviceProfile {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val totalMb = (mi.totalMem / (1024L * 1024L)).toInt()
            val cores = Runtime.getRuntime().availableProcessors()
            val lowRam = am.isLowRamDevice
            val sdk = Build.VERSION.SDK_INT

            val tier = when {
                lowRam -> PerfTier.LOW
                totalMb <= 2300 -> PerfTier.LOW
                totalMb <= 3600 && cores <= 4 -> PerfTier.LOW
                totalMb >= 6000 && cores >= 8 -> PerfTier.HIGH
                else -> PerfTier.MID
            }
            return forTier(tier, totalMb, cores, sdk, lowRam)
        }

        fun forTier(
            tier: PerfTier,
            totalMb: Int = 4000,
            cores: Int = 8,
            sdk: Int = Build.VERSION.SDK_INT,
            lowRam: Boolean = false,
        ): DeviceProfile = when (tier) {
            PerfTier.LOW -> DeviceProfile(
                tier = tier,
                totalRamMb = totalMb,
                cores = cores,
                sdk = sdk,
                lowRamDevice = lowRam,
                maxOcrPixels = 2_000_000,
                maxConcurrentTranslations = 2,
                autoDebounceMs = 1100L,
                maxBlocks = 32,
                maxChars = 2600,
                allowLlm = false,
            )
            PerfTier.MID -> DeviceProfile(
                tier = tier,
                totalRamMb = totalMb,
                cores = cores,
                sdk = sdk,
                lowRamDevice = lowRam,
                maxOcrPixels = 3_200_000,
                maxConcurrentTranslations = 4,
                autoDebounceMs = 650L,
                maxBlocks = 64,
                maxChars = 6000,
                allowLlm = true,
            )
            PerfTier.HIGH -> DeviceProfile(
                tier = tier,
                totalRamMb = totalMb,
                cores = cores,
                sdk = sdk,
                lowRamDevice = lowRam,
                maxOcrPixels = 5_000_000,
                maxConcurrentTranslations = 6,
                autoDebounceMs = 420L,
                maxBlocks = 96,
                maxChars = 10_000,
                allowLlm = true,
            )
        }
    }
}
