package com.ghosttap.agent

sealed class ReflexResult {
    object None : ReflexResult()
    object Back : ReflexResult()
    object Home : ReflexResult()
    object ScrollDown : ReflexResult()
    object ScrollUp : ReflexResult()
    object ScrollToTop : ReflexResult()
    object ShowNumbers : ReflexResult()
    object HideNumbers : ReflexResult()
    data class TapNumber(val id: Int) : ReflexResult()
    data class SetGuideMode(val enabled: Boolean) : ReflexResult()
    data class SetSilentMode(val enabled: Boolean) : ReflexResult()
    data class RecordSkill(val name: String) : ReflexResult()
    object StopRecordSkill : ReflexResult()
    data class ReplaySkill(val name: String) : ReflexResult()
    object ListSkills : ReflexResult()
    object RunQABugHunter : ReflexResult()
}

object LocalReflexEngine {

    private fun normalizeDigits(s: String): String {
        val dev = "०१२३४५६७८९"
        val sb = StringBuilder(s.length)
        for (ch in s) {
            val idx = dev.indexOf(ch)
            sb.append(if (idx >= 0) ('0' + idx) else ch)
        }
        return sb.toString()
    }

    private val TAP_NUM_REGEX = Regex(
        """^(?:tap|click|press|open|number|no\.?|#|दाब|क्लिक|टॅप|नंबर)?\s*#?(\d{1,2})\s*(?:दाब|क्लिक|टॅप|ओपन|वर क्लिक कर|वर टॅप कर|dab|daba|click|tap|press|open)?$""",
        RegexOption.IGNORE_CASE
    )

    fun match(rawGoal: String, numbersVisible: Boolean): ReflexResult {
        val norm = normalizeDigits(rawGoal).lowercase().trim()
        if (norm.isEmpty()) return ReflexResult.None
        val words = norm.split(Regex("\\s+")).filter { it.isNotBlank() }

        // 0. GhostLearn ("Show Once, Replay Forever") & Autonomous QA Bug-Hunter
        for (pfx in listOf("record skill ", "start recording ", "रेकॉर्ड सुरू कर ", "स्किल रेकॉर्ड कर ")) {
            if (norm.startsWith(pfx)) {
                val nm = norm.removePrefix(pfx).trim()
                if (nm.isNotEmpty()) return ReflexResult.RecordSkill(nm)
            }
        }
        if (norm in setOf("stop recording", "save skill", "stop record", "रेकॉर्ड बंद कर", "रेकॉर्ड थांबव", "स्किल सेव्ह कर")) {
            return ReflexResult.StopRecordSkill
        }
        for (pfx in listOf("replay skill ", "run skill ", "play skill ", "स्किल चालव ", "स्किल प्ले कर ")) {
            if (norm.startsWith(pfx)) {
                val nm = norm.removePrefix(pfx).trim()
                if (nm.isNotEmpty()) return ReflexResult.ReplaySkill(nm)
            }
        }
        if (norm in setOf("list skills", "show skills", "my skills", "स्किल्स दाखव", "सेव्ह स्किल्स")) {
            return ReflexResult.ListSkills
        }
        if (norm in setOf("qa test", "qa test this app", "find bugs", "bug hunter", "run qa", "बग हंटर चालव", "बग शोध", "अ‍ॅप टेस्ट कर")) {
            return ReflexResult.RunQABugHunter
        }

        // 1. Guide / Teach Mode toggles
        if (norm in setOf("guide mode", "guide mode on", "teach mode", "teach mode on", "गाईड मोड", "गाईड मोड ऑन", "गाईड मोड चालू", "शिकव मोड")) {
            return ReflexResult.SetGuideMode(true)
        }
        if (norm in setOf("guide mode off", "teach mode off", "exit guide", "normal mode", "गाईड मोड बंद", "गाईड मोड ऑफ", "शिकव मोड बंद")) {
            return ReflexResult.SetGuideMode(false)
        }

        // 2. Skydive-Style Silent Pill Mode toggles
        if (norm in setOf("silent mode", "silent mode on", "silent pill", "mute voice", "सायलेंट मोड", "सायलेंट मोड ऑन", "सायलेंट मोड चालू", "आवाज बंद")) {
            return ReflexResult.SetSilentMode(true)
        }
        if (norm in setOf("silent mode off", "unmute voice", "voice reply on", "सायलेंट मोड बंद", "सायलेंट मोड ऑफ", "आवाज चालू")) {
            return ReflexResult.SetSilentMode(false)
        }

        // 3. Live Number Badges
        if (norm in setOf("show numbers", "numbers", "number grid", "show grid", "नंबर दाखव", "नंबर्स दाखव", "बटण नंबर दाखव", "number dakhav")) {
            return ReflexResult.ShowNumbers
        }
        if (norm in setOf("hide numbers", "clear numbers", "remove numbers", "नंबर लपव", "नंबर बंद", "नंबर काढ", "number band")) {
            return ReflexResult.HideNumbers
        }

        // 4. Direct Number Tap
        if (words.size <= 4) {
            val m = TAP_NUM_REGEX.matchEntire(norm)
            if (m != null) {
                val id = m.groupValues[1].toIntOrNull() ?: 0
                val explicitTapWord = listOf("tap", "click", "press", "number", "#", "दाब", "क्लिक", "टॅप", "नंबर", "dab", "daba").any { norm.contains(it) }
                if (id in 1..95 && (numbersVisible || explicitTapWord)) {
                    return ReflexResult.TapNumber(id)
                }
            }
        }

        // 5. Pure instant navigation reflexes (0 ms offline)
        if (words.size <= 3) {
            if (norm in setOf("back", "go back", "मागे", "मागे जा", "पळ मागे", "वापस जा", "piche jao")) return ReflexResult.Back
            if (norm in setOf("home", "go home", "होम", "होमवर जा", "घरी जा", "home screen")) return ReflexResult.Home
            if (norm in setOf("scroll down", "खाली स्क्रोल", "खाली जा", "खालती घे", "niche scroll")) return ReflexResult.ScrollDown
            if (norm in setOf("scroll up", "वर स्क्रोल", "वर जा", "वरती घे", "upar scroll")) return ReflexResult.ScrollUp
            if (norm in setOf("scroll to top", "go to top", "top", "सगळ्यात वर", "सगळ्यात वर जा", "वरती जा एकदम")) return ReflexResult.ScrollToTop
        }

        return ReflexResult.None
    }
}
