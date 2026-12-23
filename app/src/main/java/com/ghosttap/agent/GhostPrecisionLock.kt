package com.ghosttap.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

object GhostPrecisionLock {

    /**
     * Zero-Misclick Pre-Tap Guard: 1ms before tapping, checks the live Accessibility tree.
     * If a popup/scroll shifted `targetLabel` by >= 24px while the LLM was thinking,
     * automatically retargets (x, y) to the live element's exact center!
     */
    fun verifyOrRetarget(
        root: AccessibilityNodeInfo?,
        targetLabel: String,
        plannedX: Float,
        plannedY: Float
    ): Pair<Float, Float> {
        val want = targetLabel.lowercase().trim()
        if (root == null || want.length < 2) return plannedX to plannedY

        var exactMatch: Rect? = null
        var containsMatch: Rect? = null
        var bestDist = Float.MAX_VALUE

        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 22 || !n.isVisibleToUser) return
            val txt = n.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            if (txt == want || desc == want || (want.length >= 3 && (txt.contains(want) || desc.contains(want)))) {
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.width() >= 12 && r.height() >= 12) {
                    val d = abs(r.centerX() - plannedX) + abs(r.centerY() - plannedY)
                    if (txt == want || desc == want) {
                        if (exactMatch == null || d < bestDist) {
                            exactMatch = Rect(r)
                            bestDist = d
                        }
                    } else if (containsMatch == null) {
                        containsMatch = Rect(r)
                    }
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { walk(it, depth + 1) }
            }
        }

        runCatching { walk(root, 0) }
        val chosen = exactMatch ?: containsMatch ?: return plannedX to plannedY
        val dx = abs(chosen.centerX() - plannedX)
        val dy = abs(chosen.centerY() - plannedY)
        return if (dx >= 24f || dy >= 24f) {
            chosen.centerX().toFloat() to chosen.centerY().toFloat()
        } else {
            plannedX to plannedY
        }
    }

    /**
     * Post-Click 0ms Native Rescue: If a gesture tap did not trigger a UI change,
     * directly invoke AccessibilityNodeInfo.ACTION_CLICK on the smallest clickable node covering (x, y).
     */
    fun tryNativeNodeClick(root: AccessibilityNodeInfo?, x: Float, y: Float): Boolean {
        if (root == null) return false
        val ix = x.toInt()
        val iy = y.toInt()
        var bestNode: AccessibilityNodeInfo? = null
        var bestArea = Int.MAX_VALUE

        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 22 || !n.isVisibleToUser) return
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.contains(ix, iy)) {
                val area = r.width() * r.height()
                if (n.isClickable && area in 100 until bestArea) {
                    bestArea = area
                    bestNode = n
                }
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { walk(it, depth + 1) }
                }
            }
        }

        runCatching { walk(root, 0) }
        return runCatching { bestNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }.getOrDefault(false)
    }
}
