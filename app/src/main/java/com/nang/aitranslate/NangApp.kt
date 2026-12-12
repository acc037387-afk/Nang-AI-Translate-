package com.nang.aitranslate

import android.app.Application
import com.nang.aitranslate.capture.OcrEngine
import com.nang.aitranslate.core.PerfGovernor
import com.nang.aitranslate.data.Prefs
import com.nang.aitranslate.translate.LlmEngine
import com.nang.aitranslate.translate.NmtEngine
import com.nang.aitranslate.translate.TranslationPipeline

/**
 * Application entry point and tiny service locator.
 *
 * Deliberately no DI framework: the graph is four objects, and on a low-end phone the
 * reflection cost of Hilt/Dagger at startup is measurable.
 */
class NangApp : Application() {

    lateinit var prefs: Prefs
        private set
    lateinit var governor: PerfGovernor
        private set
    lateinit var nmt: NmtEngine
        private set
    lateinit var llm: LlmEngine
        private set
    lateinit var ocr: OcrEngine
        private set
    lateinit var pipeline: TranslationPipeline
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        governor = PerfGovernor(this).also { it.start() }
        governor.setOverride(prefs.current.perfTier)
        nmt = NmtEngine(this)
        llm = LlmEngine(this)
        ocr = OcrEngine(this)
        pipeline = TranslationPipeline(this, governor, nmt, llm)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Give the LLM's RAM back before the system starts killing things.
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            llm.releaseIfIdle(force = true)
        }
    }

    companion object {
        @Volatile
        lateinit var instance: NangApp
            private set
    }
}
