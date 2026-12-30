package com.doubaohsk.overlay

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Listens to live Chinese text updates from the Doubao app screen.
 * Deduplicates streaming/partial utterances so the overlay only receives
 * newly spoken or finalized Chinese sentences.
 *
 * Fallback note (if Doubao renders live subtitles onto Canvas/SurfaceView
 * without exporting Accessibility text nodes): capture the screen region
 * using MediaProjection + ImageReader, crop the subtitle band, and run
 * ML Kit Chinese Text Recognition (com.google.mlkit:text-recognition-chinese)
 * on throttled frames (~1 fps) feeding into TranscriptBus.emitChineseText().
 */
class DoubaoAccessibilityService : AccessibilityService() {

    private val seenExact = LinkedHashSet<String>()
    private var lastEmitted = ""
    private var lastEmitTime = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == applicationContext.packageName) return

        val targetPkg = AppPrefs.getTargetPackage(this)
        if (targetPkg.isNotBlank() && pkg != targetPkg) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                extractAndEmit(event)
            }
        }
    }

    private fun extractAndEmit(event: AccessibilityEvent) {
        val collected = mutableListOf<String>()

        // 1. Check event text payload first (fast path)
        event.text?.forEach { cs ->
            val t = cs?.toString()?.trim().orEmpty()
            if (isCandidate(t)) collected.add(t)
        }

        // 2. Walk the active node tree for live subtitle nodes
        val source = event.source ?: rootInActiveWindow
        if (source != null) {
            collectChineseNodes(source, collected, depth = 0)
        }

        val now = System.currentTimeMillis()
        for (raw in collected) {
            val cleaned = cleanText(raw)
            if (!isCandidate(cleaned)) continue

            // Skip exact duplicates already emitted recently
            if (seenExact.contains(cleaned)) continue

            // Debounce rapid streaming updates with identical prefix within 900ms
            if (lastEmitted.isNotEmpty() && cleaned.startsWith(lastEmitted) && (now - lastEmitTime) < 900L) {
                continue
            }

            remember(cleaned)
            lastEmitted = cleaned
            lastEmitTime = now
            TranscriptBus.emitChineseText(cleaned)
        }
    }

    private fun collectChineseNodes(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 18) return
        val text = node.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() && isCandidate(text)) {
            out.add(text)
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = node.getChild(i) ?: continue
            collectChineseNodes(child, out, depth + 1)
        }
    }

    private fun cleanText(s: String): String =
        s.replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

    private val ignoredUiSubstrings = listOf(
        "选择情景",
        "正在听",
        "内容由 AI 生成",
        "AI 生成可能有误",
        "注意核实"
    )

    private fun isCandidate(text: String): Boolean {
        if (text.length < 2 || text.length > 260) return false
        if (ignoredUiSubstrings.any { text.contains(it) && text.length <= 24 }) return false
        return PinyinHelperUtil.containsEnoughChinese(text, minChars = 2)
    }

    private fun remember(text: String) {
        seenExact.add(text)
        if (seenExact.size > 80) {
            val it = seenExact.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            }
        }
    }

    override fun onInterrupt() {
        // No-op
    }
}
