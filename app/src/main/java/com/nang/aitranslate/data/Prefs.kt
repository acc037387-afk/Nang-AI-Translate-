package com.nang.aitranslate.data

import android.content.Context
import android.content.SharedPreferences
import com.nang.aitranslate.core.PerfTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Translation strategy. */
enum class EngineMode {
    /** On-device NMT only — ~40-120 ms per screen. */
    FAST,

    /** NMT first for instant feedback, then the on-device LLM refines it. */
    HYBRID,

    /** On-device LLM only — best idioms/slang, slower. */
    SMART,
}

/** How translated text is drawn. */
enum class OverlayStyle {
    /** Painted directly on top of the original text, in place. */
    INLINE,

    /** A floating card listing every translated line. */
    CARD,
}

/** Where the translation card sits. */
enum class CardAnchor { TOP, CENTER, BOTTOM }

data class Settings(
    val sourceLang: String = "auto",
    val targetLang: String = "vi",
    val engineMode: EngineMode = EngineMode.HYBRID,
    val overlayStyle: OverlayStyle = OverlayStyle.INLINE,
    val cardAnchor: CardAnchor = CardAnchor.BOTTOM,
    val autoTranslate: Boolean = false,
    val bubbleEnabled: Boolean = false,
    val bubbleX: Int = -1,
    val bubbleY: Int = 420,
    val bubbleSizeDp: Int = 52,
    val overlayOpacity: Int = 94,      // percent
    val textScale: Int = 100,          // percent
    val showOriginal: Boolean = false,
    val ocrFallback: Boolean = true,
    val perfOverride: String = "auto", // auto | LOW | MID | HIGH
    val onboarded: Boolean = false,
    val llmEnabled: Boolean = false,
    val hapticFeedback: Boolean = true,
) {
    val perfTier: PerfTier?
        get() = when (perfOverride) {
            "LOW" -> PerfTier.LOW
            "MID" -> PerfTier.MID
            "HIGH" -> PerfTier.HIGH
            else -> null
        }
}

/**
 * Settings store. Deliberately SharedPreferences (synchronous, tiny, zero deps) with a
 * StateFlow facade so Compose and the services all observe the same values.
 */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("nang_settings", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state.asStateFlow()

    val current: Settings get() = _state.value

    private fun read(): Settings {
        val d = Settings()
        return Settings(
            sourceLang = sp.getString("sourceLang", d.sourceLang) ?: d.sourceLang,
            targetLang = sp.getString("targetLang", d.targetLang) ?: d.targetLang,
            engineMode = runCatching {
                EngineMode.valueOf(sp.getString("engineMode", d.engineMode.name)!!)
            }.getOrDefault(d.engineMode),
            overlayStyle = runCatching {
                OverlayStyle.valueOf(sp.getString("overlayStyle", d.overlayStyle.name)!!)
            }.getOrDefault(d.overlayStyle),
            cardAnchor = runCatching {
                CardAnchor.valueOf(sp.getString("cardAnchor", d.cardAnchor.name)!!)
            }.getOrDefault(d.cardAnchor),
            autoTranslate = sp.getBoolean("autoTranslate", d.autoTranslate),
            bubbleEnabled = sp.getBoolean("bubbleEnabled", d.bubbleEnabled),
            bubbleX = sp.getInt("bubbleX", d.bubbleX),
            bubbleY = sp.getInt("bubbleY", d.bubbleY),
            bubbleSizeDp = sp.getInt("bubbleSizeDp", d.bubbleSizeDp),
            overlayOpacity = sp.getInt("overlayOpacity", d.overlayOpacity),
            textScale = sp.getInt("textScale", d.textScale),
            showOriginal = sp.getBoolean("showOriginal", d.showOriginal),
            ocrFallback = sp.getBoolean("ocrFallback", d.ocrFallback),
            perfOverride = sp.getString("perfOverride", d.perfOverride) ?: d.perfOverride,
            onboarded = sp.getBoolean("onboarded", d.onboarded),
            llmEnabled = sp.getBoolean("llmEnabled", d.llmEnabled),
            hapticFeedback = sp.getBoolean("hapticFeedback", d.hapticFeedback),
        )
    }

    fun update(block: (Settings) -> Settings) {
        val next = block(_state.value)
        sp.edit().apply {
            putString("sourceLang", next.sourceLang)
            putString("targetLang", next.targetLang)
            putString("engineMode", next.engineMode.name)
            putString("overlayStyle", next.overlayStyle.name)
            putString("cardAnchor", next.cardAnchor.name)
            putBoolean("autoTranslate", next.autoTranslate)
            putBoolean("bubbleEnabled", next.bubbleEnabled)
            putInt("bubbleX", next.bubbleX)
            putInt("bubbleY", next.bubbleY)
            putInt("bubbleSizeDp", next.bubbleSizeDp)
            putInt("overlayOpacity", next.overlayOpacity)
            putInt("textScale", next.textScale)
            putBoolean("showOriginal", next.showOriginal)
            putBoolean("ocrFallback", next.ocrFallback)
            putString("perfOverride", next.perfOverride)
            putBoolean("onboarded", next.onboarded)
            putBoolean("llmEnabled", next.llmEnabled)
            putBoolean("hapticFeedback", next.hapticFeedback)
        }.apply()
        _state.value = next
    }

    /** Cheap, high-frequency writes (bubble drag position) skip the flow update. */
    fun saveBubblePosition(x: Int, y: Int) {
        sp.edit().putInt("bubbleX", x).putInt("bubbleY", y).apply()
        _state.value = _state.value.copy(bubbleX = x, bubbleY = y)
    }

    fun reload() {
        _state.value = read()
    }
}
