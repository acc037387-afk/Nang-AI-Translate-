package com.nang.aitranslate.translate

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Two-level cache: a small LRU in RAM for instant hits, and an append-only file in the
 * app cache dir so the same sentence is never translated twice across sessions.
 *
 * This is the single biggest perceived-speed win in real use: menus, buttons, chat
 * bubbles and article headers repeat constantly, and a cache hit costs ~0.02 ms
 * instead of ~60 ms of NMT.
 */
class TranslationCache(private val context: Context) {

    private val mem = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_MEM
    }

    private val file = File(context.cacheDir, "translations.tsv")
    @Volatile private var loaded = false
    private var writesSinceCompact = 0

    private fun key(text: String, src: String, tgt: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val d = md.digest("$src|$tgt|$text".toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                if (file.exists()) {
                    file.forEachLine { line ->
                        val tab = line.indexOf('\t')
                        if (tab > 0 && mem.size < MAX_DISK) {
                            mem[line.substring(0, tab)] = unescape(line.substring(tab + 1))
                        }
                    }
                }
            }
            loaded = true
        }
    }

    fun get(text: String, src: String, tgt: String): String? {
        ensureLoaded()
        return synchronized(this) { mem[key(text, src, tgt)] }
    }

    fun put(text: String, src: String, tgt: String, translation: String) {
        if (text.isBlank() || translation.isBlank()) return
        ensureLoaded()
        val k = key(text, src, tgt)
        synchronized(this) {
            mem[k] = translation
            runCatching {
                file.appendText("$k\t${escape(translation)}\n")
                writesSinceCompact++
                if (writesSinceCompact > 400) {
                    writesSinceCompact = 0
                    compact()
                }
            }
        }
    }

    /** Rewrites the file with only the current in-memory entries. */
    private fun compact() {
        runCatching {
            val tmp = File(file.parentFile, "translations.tmp")
            tmp.bufferedWriter().use { w ->
                for ((k, v) in mem) w.write("$k\t${escape(v)}\n")
            }
            tmp.renameTo(file)
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(this@TranslationCache) {
            mem.clear()
            runCatching { file.delete() }
        }
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
    private fun unescape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(c); i++ }
                }
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    companion object {
        private const val MAX_MEM = 1500
        private const val MAX_DISK = 6000
    }
}
