package com.ghosttap.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

data class SpatialScreenResult(
    val text: String,
    val bounds: Map<Int, Rect>,
    val nodeCount: Int
)

object SpatialScreenMapper {
    /** Preserves BOTH head (title) and tail (date/age/price/channel metadata) so LLM never goes blind to recency or entity type. */
    private fun smartTrim(raw: String, maxLen: Int): String {
        val s = raw.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (s.length <= maxLen) return s
        val head = (maxLen * 62) / 100
        val tail = maxLen - head - 3
        return s.take(head).trimEnd() + "..." + s.takeLast(tail).trimStart()
    }


    private data class Item(
        val id: Int,
        val zone: String,
        val tag: String,
        val flags: String,
        val display: String,
        val cx: Int,
        val cy: Int,
        val rect: Rect
    ) {
        fun compactLine(): String = "#$id [$tag$flags] \"$display\" ($cx,$cy)"
    }

    fun capture(root: AccessibilityNodeInfo?, screenHeight: Int): SpatialScreenResult {
        if (root == null) return SpatialScreenResult("EMPTY_SCREEN", emptyMap(), 0)
        val h = if (screenHeight > 200) screenHeight else 2400
        val topCut = (h * 0.14f).toInt()
        val botCut = (h * 0.87f).toInt()

        val items = mutableListOf<Item>()
        val boundsMap = LinkedHashMap<Int, Rect>()
        val seenKeys = HashSet<String>()
        var nextId = 1

        fun collectChildTexts(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
            if (depth > 4 || out.size >= 6) return
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && !out.contains(t)) out.add(smartTrim(t, 120))
            else if (d.isNotEmpty() && !out.contains(d)) out.add(smartTrim(d, 140))
            for (i in 0 until node.childCount) {
                val ch = node.getChild(i) ?: continue
                if (ch.isVisibleToUser) collectChildTexts(ch, out, depth + 1)
            }
        }

        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (nextId > 95 || depth > 22) return
            if (!node.isVisibleToUser) return

            val r = Rect()
            node.getBoundsInScreen(r)
            val w = r.width()
            val nh = r.height()
            if (w < 8 || nh < 8 || r.bottom <= 0 || r.top >= h + 100) {
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { walk(it, depth + 1) }
                }
                return
            }

            val cls = node.className?.toString().orEmpty()
            val isEditable = node.isEditable || cls.contains("EditText", ignoreCase = true)
            val isClickable = node.isClickable || node.isCheckable || node.isLongClickable
            val ownText = node.text?.toString()?.trim().orEmpty()
            val ownDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                node.hintText?.toString()?.trim().orEmpty()
            } else ""

            if (isEditable || isClickable) {
                val parts = mutableListOf<String>()
                if (ownText.isNotEmpty()) parts.add(smartTrim(ownText, 130))
                if (ownDesc.isNotEmpty() && !ownDesc.equals(ownText, ignoreCase = true)) parts.add(smartTrim(ownDesc, 160))
                if (hint.isNotEmpty() && parts.isEmpty()) parts.add("hint:$hint".take(55))
                if (parts.isEmpty() || (isClickable && !isEditable && node.childCount in 1..14 && nh < h * 0.45f)) {
                    collectChildTexts(node, parts, 0)
                }
                val label = parts.distinct().joinToString(" | ").replace('\n', ' ').let { smartTrim(it, 210) }
                val vid = node.viewIdResourceName?.substringAfterLast("/")?.take(28).orEmpty()

                if (label.isNotEmpty() || isEditable || vid.isNotEmpty()) {
                    val cx = r.centerX()
                    val cy = r.centerY()
                    val dedup = "${label.lowercase()}:${cx / 24}:${cy / 24}"
                    if (seenKeys.add(dedup)) {
                        val tag = when {
                            isEditable -> "INPUT"
                            node.isCheckable -> if (node.isChecked) "CHECKED" else "UNCHECKED"
                            nh > 130 && w > 450 -> "ROW"
                            else -> "BTN"
                        }
                        val flags = buildString {
                            if (node.isFocused) append(" FOCUSED")
                            if (node.isSelected) append(" SELECTED")
                            if (node.isLongClickable && !isEditable) append(" LONG")
                            if (node.isScrollable) append(" SCROLL")
                        }
                        val zone = when {
                            cy <= topCut -> "TOP_BAR"
                            cy >= botCut -> "BOTTOM_NAV"
                            else -> "MAIN_CONTENT"
                        }
                        val display = label.ifBlank { vid.ifBlank { cls.substringAfterLast(".") } }
                        val id = nextId++
                        boundsMap[id] = Rect(r)
                        items.add(Item(id, zone, tag, flags, display, cx, cy, Rect(r)))
                    }
                }
                if (!isEditable && node.childCount > 0 && (nh >= h * 0.35f || parts.size <= 1)) {
                    for (i in 0 until node.childCount) {
                        node.getChild(i)?.let { walk(it, depth + 1) }
                    }
                }
                return
            }

            val txt = ownText.ifBlank { ownDesc }.replace('\n', ' ').let { smartTrim(it, 150) }
            if (txt.length >= 2 && node.childCount == 0) {
                val cx = r.centerX()
                val cy = r.centerY()
                val dedup = "${txt.lowercase()}:${cx / 24}:${cy / 24}"
                if (seenKeys.add(dedup)) {
                    val zone = when {
                        cy <= topCut -> "TOP_BAR"
                        cy >= botCut -> "BOTTOM_NAV"
                        else -> "MAIN_CONTENT"
                    }
                    val tag = if (txt.length <= 28 && r.left < 280) "HEADER" else "TXT"
                    val id = nextId++
                    boundsMap[id] = Rect(r)
                    items.add(Item(id, zone, tag, "", txt, cx, cy, Rect(r)))
                }
                return
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { walk(it, depth + 1) }
            }
        }

        walk(root, 0)

        if (items.isEmpty()) return SpatialScreenResult("EMPTY_SCREEN", emptyMap(), 0)

        // Format each zone with true 2D horizontal row clustering ([H-ROW]) so carousels & sibling cards stay visually grouped!
        val sb = StringBuilder()
        for (z in listOf("TOP_BAR", "MAIN_CONTENT", "BOTTOM_NAV")) {
            val zItems = items.filter { it.zone == z }.sortedBy { it.cy }
            if (zItems.isEmpty()) continue
            sb.appendLine("[$z]")
            val rows = mutableListOf<MutableList<Item>>()
            for (it in zItems) {
                val targetRow = rows.lastOrNull { row ->
                    val avgY = row.map { r -> r.cy }.average()
                    abs(it.cy - avgY) <= 85.0
                }
                if (targetRow != null) {
                    targetRow.add(it)
                } else {
                    rows.add(mutableListOf(it))
                }
            }
            for (row in rows) {
                row.sortBy { it.cx }
                if (row.size >= 2 && z == "MAIN_CONTENT") {
                    sb.appendLine("[H-ROW] " + row.joinToString("  |  ") { it.compactLine() })
                } else {
                    for (it in row) sb.appendLine(it.compactLine())
                }
            }
        }
        return SpatialScreenResult(sb.toString().trim(), boundsMap, items.size)
    }
}
