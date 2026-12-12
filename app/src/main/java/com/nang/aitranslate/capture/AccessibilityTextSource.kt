package com.nang.aitranslate.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.nang.aitranslate.core.DeviceProfile

/**
 * Reads the text currently displayed on screen straight from the view hierarchy.
 *
 * This is the fast path: no screenshot, no OCR, no pixels — typically 5-25 ms for a
 * whole screen and *exact* bounding boxes, which makes pixel-perfect in-place
 * translation possible. Works for every app that renders real Android views
 * (all native apps, most Flutter/React Native screens, WebViews).
 *
 * Apps that draw text into a canvas (games, some video players, some custom-rendered
 * UIs) expose nothing here; those fall back to [OcrEngine].
 */
class AccessibilityTextSource(private val service: AccessibilityService) {

    private val ownPackages = setOf(
        "com.nang.aitranslate",
        "com.nang.aitranslate.debug",
        "com.android.systemui",
    )

    fun capture(profile: DeviceProfile): List<TextBlock> {
        val roots = ArrayList<AccessibilityNodeInfo>(2)
        runCatching {
            service.windows?.forEach { w ->
                val root = w.root ?: return@forEach
                if (w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) return@forEach
                roots.add(root)
            }
        }
        if (roots.isEmpty()) {
            service.rootInActiveWindow?.let { roots.add(it) }
        }
        if (roots.isEmpty()) return emptyList()

        val frags = ArrayList<Frag>(128)
        // A hard node budget keeps a pathological hierarchy (huge lists, WebViews)
        // from stalling the walk; 3500 nodes covers every real screen we measured.
        var budget = 3500
        for (root in roots) {
            val pkg = root.packageName?.toString()
            if (pkg != null && pkg in ownPackages) continue
            budget = walk(root, frags, 0, budget)
            if (budget <= 0) break
        }
        val merged = mergeLines(frags.take(MAX_FRAGS))
        return merged
            .asSequence()
            .filter { it.rect.width() > 2 && it.rect.height() > 2 }
            .filter { TextUtils.hasContent(it.text) }
            .filter { it.text.length <= 2000 }
            .sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
            .take(profile.maxBlocks)
            .toList()
    }

    private data class Frag(val text: String, val rect: Rect, val height: Int)

    /**
     * Depth-first walk. A node's own text is only used when its children produced
     * nothing, which prevents the classic "text duplicated 3 times" bug.
     */
    private fun walk(
        node: AccessibilityNodeInfo,
        out: MutableList<Frag>,
        depth: Int,
        budget: Int,
    ): Int {
        var remaining = budget
        if (remaining <= 0 || depth > 40) return remaining
        remaining--

        val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
        if (!visible) return remaining
        if (runCatching { node.isPassword }.getOrDefault(false)) return remaining
        // Respect apps that explicitly hide a subtree from accessibility.
        if (runCatching { node.isImportantForAccessibility }.getOrDefault(true).not()) return remaining

        val before = out.size
        val count = node.childCount
        for (i in 0 until count) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            remaining = walk(child, out, depth + 1, remaining)
            if (remaining <= 0) break
        }

        if (out.size == before) {
            val raw = node.text?.toString()
                ?: node.contentDescription?.toString()
                ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString() else null
            if (!raw.isNullOrBlank()) {
                val r = Rect()
                runCatching { node.getBoundsInScreen(r) }
                if (!r.isEmpty) {
                    val t = TextUtils.clean(raw)
                    if (t.isNotEmpty()) out.add(Frag(t, r, r.height()))
                }
            }
        }
        return remaining
    }

    /**
     * Groups fragments that sit on the same visual line and concatenates them in
     * reading order. This is what turns a pile of short labels into real sentences,
     * which is what makes the translation read naturally instead of word-by-word.
     */
    private fun mergeLines(frags: List<Frag>): List<TextBlock> {
        if (frags.isEmpty()) return emptyList()
        val sorted = frags.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
        val lines = ArrayList<MutableLine>()

        for (f in sorted) {
            val cy = f.rect.centerY()
            var target: MutableLine? = null
            // only compare against the last few lines: the list is top-sorted
            for (i in lines.indices.reversed()) {
                val l = lines[i]
                if (f.rect.top > l.rect.bottom + l.height) break
                val overlap = minOf(l.rect.bottom, f.rect.bottom) - maxOf(l.rect.top, f.rect.top)
                val minH = minOf(l.rect.height(), f.rect.height()).coerceAtLeast(1)
                if (overlap.toFloat() / minH >= 0.45f) {
                    target = l
                    break
                }
                if (cy < l.rect.top - l.height) break
            }
            if (target == null) {
                lines.add(MutableLine(f.text, Rect(f.rect), f.height))
            } else {
                // insert respecting horizontal order
                target.add(f)
            }
        }

        return lines.mapNotNull { l ->
            val text = TextUtils.clean(l.text)
            if (text.isBlank()) null else TextBlock(text, l.rect, 1f, TextBlock.Source.ACCESSIBILITY)
        }
    }

    private companion object {
        /** Upper bound of fragments fed into the line merger. */
        const val MAX_FRAGS = 1400
    }

    private class MutableLine(var text: String, val rect: Rect, var height: Int) {
        fun add(f: Frag) {
            val leftOf = f.rect.left < rect.left
            text = if (leftOf) TextUtils.join(f.text, text) else TextUtils.join(text, f.text)
            rect.union(f.rect)
            height = maxOf(height, f.rect.height())
        }
    }
}
