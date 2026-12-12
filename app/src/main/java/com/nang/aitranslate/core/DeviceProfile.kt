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
    /** Longest edge used when down-scaling a screenshot before OCR. */
    val maxOcrDimension: Int,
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
                maxOcrDimension = 960,
                maxConcurrentTranslations = 2,
                autoDebounceMs = 1100L,
                maxBlocks = 26,
                maxChars = 1800,
                allowLlm = false,
            )
            PerfTier.MID -> DeviceProfile(
                tier = tier,
                totalRamMb = totalMb,
                cores = cores,
                sdk = sdk,
                lowRamDevice = lowRam,
                maxOcrDimension = 1280,
                maxConcurrentTranslations = 4,
                autoDebounceMs = 650L,
                maxBlocks = 50,
                maxChars = 4200,
                allowLlm = true,
            )
            PerfTier.HIGH -> DeviceProfile(
                tier = tier,
                totalRamMb = totalMb,
                cores = cores,
                sdk = sdk,
                lowRamDevice = lowRam,
                maxOcrDimension = 1600,
                maxConcurrentTranslations = 6,
                autoDebounceMs = 420L,
                maxBlocks = 80,
                maxChars = 7000,
                allowLlm = true,
            )
        }
    }
}
