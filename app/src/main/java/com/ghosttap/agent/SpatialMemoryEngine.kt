package com.ghosttap.agent

data class SpatialObservation(
    val warnings: List<String>,
    val forceVision: Boolean
)

class SpatialMemoryTracker(goalText: String) {
    private val visionTriggeredAnchors = HashSet<String>()
    private val goalTokens = goalText.lowercase()
        .split(Regex("[^a-z0-9\u0900-\u097F]+"))
        .filter { it.length >= 4 && it !in setOf("open", "search", "play", "click", "like", "comment", "video", "channel", "latest", "recent", "newest", "karo", "kara", "kholo", "ओपन", "सर्च", "चॅनेल", "व्हिडिओ", "लाईक", "कमेंट") }
        .distinct()
        .take(5)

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
    private val recentAnchors = ArrayDeque<String>()
    private val recentScrollDirs = ArrayDeque<String>()
    private val triedTargetsByAnchor = HashMap<String, MutableSet<String>>()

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

    fun observeBeforeAction(stepNum: Int, pkg: String, spatialText: String): SpatialObservation {
        val signals = mutableListOf<String>()
        var forceVision = false

        val labels = extractLabels(spatialText)
        val labelSet = labels.map { it.lowercase() }.toSet()
        val anchor = buildAnchor(pkg, labels)

        // 1. Package change or accidental Page Drift detection
        if (lastPkg.isNotBlank() && lastPkg != pkg) {
            scrollDepth = 0
            consecutiveScrollDir = ""
            consecutiveScrollCount = 0
            recentScrollDirs.clear()
        } else if (lastAction == "tap" && lastAnchor.isNotBlank() && anchor != lastAnchor && lastLabels.isNotEmpty()) {
            val overlap = labelSet.intersect(lastLabels).size.toFloat() / maxOf(1, minOf(labelSet.size, lastLabels.size))
            if (overlap < 0.30f) {
                val prevHead = lastAnchor.substringAfter("::").take(55)
                val curHead = anchor.substringAfter("::").take(55)
                signals.add("PAGE_DRIFT: Previous tap navigated from [$prevHead] -> [$curHead]. If unintended, press 'back' immediately.")
                scrollDepth = 0
                consecutiveScrollDir = ""
                consecutiveScrollCount = 0
            }
        }

        // 2. Failed-Target Blacklist on this exact screen anchor (prevents tapping "My status" 3x in a row!)
        val triedHere = triedTargetsByAnchor[anchor]
        if (!triedHere.isNullOrEmpty()) {
            signals.add("ALREADY_TRIED_ON_THIS_SCREEN: [${triedHere.take(5).joinToString(", ")}] — DO NOT tap these again! Pick a DIFFERENT sibling item in the [H-ROW] or try a new control.")
            if (triedHere.size >= 2) forceVision = true
        }

        // 3. A -> B -> A Screen Oscillation Cycle Detector!
        if (recentAnchors.size >= 2 && recentAnchors[recentAnchors.size - 2] == anchor && lastAnchor != anchor) {
            signals.add("LOOP_DETECTED: You bounced A->B->A back to this exact screen! Stop repeating the same element — inspect [H-ROW] siblings or screenshot and pick a DIFFERENT target.")
            forceVision = true
        }

        // 4. Scroll Ping-Pong Detector (DOWN->UP->DOWN or UP->DOWN->UP) + Anti-Blind-Scroll Guard
        if (recentScrollDirs.size >= 3) {
            val d1 = recentScrollDirs[recentScrollDirs.size - 3]
            val d2 = recentScrollDirs[recentScrollDirs.size - 2]
            val d3 = recentScrollDirs[recentScrollDirs.size - 1]
            if (d1 != d2 && d2 != d3) {
                signals.add("SCROLL_PINGPONG: You are bouncing $d1->$d2->$d3 (net scroll_depth=$scrollDepth)! Stop swiping back and forth — use 'scroll_to_top' to reset to top, or inspect screenshot.")
                forceVision = true
            }
        }
        if (consecutiveScrollCount >= 2) {
            val opposite = if (consecutiveScrollDir == "DOWN") "UP" else "DOWN"
            val recovery = if (scrollDepth >= 2) "use action='scroll_to_top' to jump all the way back to top" else "scroll $opposite or press 'back'"
            signals.add("SCROLL_GUARD: Already scrolled $consecutiveScrollDir ${consecutiveScrollCount}x in a row (CURRENT_SCROLL_DEPTH=$scrollDepth). Do NOT keep scrolling $consecutiveScrollDir blindly — $recovery.")
            if (consecutiveScrollCount >= 3) forceVision = true
        } else if (scrollDepth >= 2) {
            signals.add("SCROLL_STATE: CURRENT_SCROLL_DEPTH=+$scrollDepth screens below top (use 'scroll_to_top' if target is near the top).")
        }

        // 5. Working Spatial Landmark Memory: detect if a goal-matching element was visible at an earlier scroll_depth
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
                    val recovery = if (scrollDepth >= 2 && prevMatch.scrollDepth <= 0) {
                        "Use 'scroll_to_top' to jump straight back to it!"
                    } else {
                        "Scroll ${if (scrollDepth > prevMatch.scrollDepth) "UP" else "DOWN"} to return to it!"
                    }
                    signals.add("SPATIAL_MEMORY: Goal-relevant element \"$matchedLabel\" WAS visible at Step ${prevMatch.stepNum} (scroll_depth=${prevMatch.scrollDepth}, now=$scrollDepth). $recovery")
                }
            }
        }

        snapshots.addLast(PageSnapshot(stepNum, pkg, scrollDepth, anchor, labels))
        while (snapshots.size > 10) snapshots.removeFirst()

        recentAnchors.addLast(anchor)
        while (recentAnchors.size > 6) recentAnchors.removeFirst()

        lastPkg = pkg
        lastAnchor = anchor
        lastLabels = labelSet
        // 5. Universal Duplicate-Name Ambiguity Sensor -> auto-triggers Set-of-Mark Vision once per screen!
        if (goalTokens.isNotEmpty() && !visionTriggeredAnchors.contains(anchor)) {
            val lines = spatialText.lines()
            var compactHits = 0
            var largeHits = 0
            var totalHits = 0
            for (ln in lines) {
                val low = ln.lowercase()
                if (goalTokens.any { low.contains(it) }) {
                    totalHits++
                    if (ln.contains("[COMPACT-ROW")) compactHits++
                    if (ln.contains("[LARGE-CARD")) largeHits++
                }
            }
            if ((compactHits >= 1 && largeHits >= 1) || totalHits >= 3) {
                visionTriggeredAnchors.add(anchor)
                forceVision = true
                signals.add("AMBIGUOUS_MATCHES: Multiple cards match your target name (compact rows/profiles AND large content cards). Inspect the Set-of-Mark [#ID] numbered screenshot & card sizes ([COMPACT-ROW] vs [LARGE-CARD] vs [AD]) to tap the EXACT target the user asked for!")
            }
        }
        return SpatialObservation(signals, forceVision)
    }

    fun recordAction(action: String, targetLabel: String, nodeId: Int, x1: Float, y1: Float, x2: Float, y2: Float) {
        lastAction = action
        when (action) {
            "tap", "long_press" -> {
                if (lastAnchor.isNotBlank()) {
                    val key = targetLabel.trim().ifBlank { if (nodeId > 0) "#$nodeId" else "(${x1.toInt()},${y1.toInt()})" }.take(45)
                    triedTargetsByAnchor.getOrPut(lastAnchor) { LinkedHashSet() }.add(key)
                }
                consecutiveScrollDir = ""
                consecutiveScrollCount = 0
            }
            "scroll_to_top" -> {
                scrollDepth = 0
                consecutiveScrollDir = ""
                consecutiveScrollCount = 0
                recentScrollDirs.clear()
            }
            "swipe" -> {
                val dy = y2 - y1
                val dir = when {
                    dy < -80f -> "DOWN"
                    dy > 80f -> "UP"
                    else -> ""
                }
                if (dir == "DOWN") scrollDepth++ else if (dir == "UP") scrollDepth--
                if (dir.isNotBlank()) {
                    recentScrollDirs.addLast(dir)
                    while (recentScrollDirs.size > 6) recentScrollDirs.removeFirst()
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
                recentScrollDirs.clear()
            }
            else -> {
                consecutiveScrollDir = ""
                consecutiveScrollCount = 0
            }
        }
    }
}
