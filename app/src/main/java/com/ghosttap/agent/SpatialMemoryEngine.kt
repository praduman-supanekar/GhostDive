package com.ghosttap.agent

class SpatialMemoryTracker(goalText: String) {

    private data class PageSnapshot(
        val stepNum: Int,
        val pkg: String,
        val scrollDepth: Int,
        val anchor: String,
        val labels: List<String>
    )

    private val stopWords = setOf(
        "open", "kar", "kara", "karaycha", "karayche", "var", "madhe", "la", "to", "the",
        "and", "for", "with", "that", "this", "from", "into", "please", "ghost", "video",
        "ek", "aahe", "ahe", "tu", "mi", "mala", "tya", "hya", "new", "navin", "click", "tap"
    )

    private val goalKeywords: List<String> = goalText
        .lowercase()
        .replace(Regex("[^a-z0-9\\u0900-\\u097f\\s]"), " ")
        .split(Regex("\\s+"))
        .filter { it.length >= 4 && it !in stopWords }
        .distinct()
        .take(10)

    private val snapshots = ArrayDeque<PageSnapshot>()
    private var scrollDepth: Int = 0
    private var consecutiveScrollDir: String = ""
    private var consecutiveScrollCount: Int = 0
    private var lastAction: String = ""
    private var lastPkg: String = ""
    private var lastAnchor: String = ""
    private var lastLabels: Set<String> = emptySet()

    private fun extractLabels(spatialText: String): List<String> {
        val regex = Regex("\"([^\"]{2,90})\"")
        return regex.findAll(spatialText)
            .map { it.groupValues[1].trim() }
            .filter { it.length >= 2 }
            .distinct()
            .take(45)
            .toList()
    }

    private fun buildAnchor(pkg: String, labels: List<String>): String {
        val head = labels.take(3).joinToString(" | ").take(90)
        return "$pkg::$head"
    }

    fun observeBeforeAction(stepNum: Int, pkg: String, spatialText: String): List<String> {
        val signals = mutableListOf<String>()
        val labels = extractLabels(spatialText)
        val labelSet = labels.map { it.lowercase() }.toSet()
        val anchor = buildAnchor(pkg, labels)

        // Reset scroll tracking if package changed
        if (lastPkg.isNotBlank() && lastPkg != pkg) {
            scrollDepth = 0
            consecutiveScrollDir = ""
            consecutiveScrollCount = 0
        } else if (lastAction == "tap" && lastAnchor.isNotBlank() && anchor != lastAnchor && lastLabels.isNotEmpty()) {
            // Check if a tap unexpectedly navigated to a completely different screen/item
            val overlap = labelSet.intersect(lastLabels).size.toFloat() / maxOf(1, minOf(labelSet.size, lastLabels.size))
            if (overlap < 0.30f) {
                val prevHead = lastAnchor.substringAfter("::").take(55)
                val curHead = anchor.substringAfter("::").take(55)
                signals.add("PAGE_DRIFT: Previous tap navigated page from [$prevHead] -> [$curHead]. Verify this is the intended screen; if accidental, press 'back' immediately.")
                scrollDepth = 0
                consecutiveScrollDir = ""
                consecutiveScrollCount = 0
            }
        }

        // Anti-Blind-Scroll Circuit Breaker
        if (consecutiveScrollCount >= 2) {
            val opposite = if (consecutiveScrollDir == "DOWN") "UP" else "DOWN"
            signals.add("SCROLL_GUARD: You already scrolled $consecutiveScrollDir ${consecutiveScrollCount}x in a row (net scroll_depth=$scrollDepth) without completing the step. Do NOT keep scrolling $consecutiveScrollDir blindly — reverse direction (scroll $opposite) or press 'back'.")
        }

        // Working Spatial Landmark Memory: detect if a goal-matching element was visible at an earlier scroll_depth
        if (scrollDepth != 0 && goalKeywords.isNotEmpty()) {
            val currentBlob = labels.joinToString(" ").lowercase()
            val prevMatch = snapshots.lastOrNull { snap ->
                snap.pkg == pkg && snap.scrollDepth != scrollDepth && snap.labels.any { lbl ->
                    val low = lbl.lowercase()
                    goalKeywords.any { kw -> low.contains(kw) } && !currentBlob.contains(low)
                }
            }
            if (prevMatch != null) {
                val matchedLabel = prevMatch.labels.firstOrNull { lbl ->
                    val low = lbl.lowercase()
                    goalKeywords.any { kw -> low.contains(kw) } && !currentBlob.contains(low)
                }?.take(50).orEmpty()
                if (matchedLabel.isNotBlank()) {
                    val dirToReturn = if (scrollDepth > prevMatch.scrollDepth) "UP" else "DOWN"
                    signals.add("SPATIAL_MEMORY: Goal-relevant element \"$matchedLabel\" WAS visible at Step ${prevMatch.stepNum} (scroll_depth=${prevMatch.scrollDepth}, current=$scrollDepth). Scroll $dirToReturn to return to it!")
                }
            }
        }

        snapshots.addLast(PageSnapshot(stepNum, pkg, scrollDepth, anchor, labels))
        while (snapshots.size > 10) snapshots.removeFirst()

        lastPkg = pkg
        lastAnchor = anchor
        lastLabels = labelSet
        return signals
    }

    fun recordAction(action: String, x1: Float, y1: Float, x2: Float, y2: Float) {
        lastAction = action
        when (action) {
            "swipe" -> {
                val dy = y2 - y1
                val dir = when {
                    dy < -80f -> "DOWN" // finger drags up -> viewport scrolls DOWN
                    dy > 80f -> "UP"    // finger drags down -> viewport scrolls UP
                    else -> ""
                }
                if (dir == "DOWN") scrollDepth++ else if (dir == "UP") scrollDepth--
                if (dir.isNotBlank()) {
                    if (dir == consecutiveScrollDir) {
                        consecutiveScrollCount++
                    } else {
                        consecutiveScrollDir = dir
                        consecutiveScrollCount = 1
                    }
                }
            }
            "open_app", "open_url", "home", "back" -> {
                scrollDepth = 0
                consecutiveScrollDir = ""
                consecutiveScrollCount = 0
            }
            else -> {
                consecutiveScrollDir = ""
                consecutiveScrollCount = 0
            }
        }
    }
}
