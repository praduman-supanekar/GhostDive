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
    object ShowEvolutionStats : ReflexResult()
}

object LocalReflexEngine {

    /** Normalizes ANY Unicode decimal digit worldwide (Devanagari, Arabic, Persian, Bengali, Tamil, CJK full-width, etc.) -> ASCII 0-9. */
    private fun normalizeDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            if (Character.isDigit(ch)) {
                val v = Character.getNumericValue(ch)
                sb.append(if (v in 0..9) ('0' + v) else ch)
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private val TAP_NUM_REGEX = Regex(
        "^(?:tap|click|press|open|number|no\\.?|#|दाब|क्लिक|टॅप|नंबर|tocar|cliquer|klicken|番号|번호|点击|اضغط|нажми)?\\s*#?(\\d{1,2})\\s*(?:दाब|क्लिक|टॅप|ओपन|वर क्लिक कर|वर टॅप कर|dab|daba|click|tap|press|open|番|번|号)?$",
        RegexOption.IGNORE_CASE
    )

    fun match(rawGoal: String, numbersVisible: Boolean): ReflexResult {
        val norm = normalizeDigits(rawGoal).lowercase().trim()
        if (norm.isEmpty()) return ReflexResult.None
        val words = norm.split(Regex("\\s+")).filter { it.isNotBlank() }

        // 0. GhostLearn & Autonomous QA Bug-Hunter (Global Multilingual)
        for (pfx in listOf("record skill ", "start recording ", "रेकॉर्ड सुरू कर ", "स्किल रेकॉर्ड कर ", "grabar ", "enregistrer ", "aufnehmen ", "スキル記録 ", "스킬 녹화 ", "录制技能 ", "سجل ")) {
            if (norm.startsWith(pfx)) {
                val nm = norm.removePrefix(pfx).trim()
                if (nm.isNotEmpty()) return ReflexResult.RecordSkill(nm)
            }
        }
        if (norm in setOf("stop recording", "save skill", "stop record", "रेकॉर्ड बंद कर", "रेकॉर्ड थांबव", "स्किल सेव्ह कर", "detener grabación", "arrêter enregistrement", "aufnahme stoppen", "記録停止", "녹화 중지", "停止录制", "أوقف التسجيل")) {
            return ReflexResult.StopRecordSkill
        }
        for (pfx in listOf("replay skill ", "run skill ", "play skill ", "स्किल चालव ", "स्किल प्ले कर ", "ejecutar ", "exécuter ", "スキル実行 ", "스킬 실행 ", "运行技能 ", "شغل ")) {
            if (norm.startsWith(pfx)) {
                val nm = norm.removePrefix(pfx).trim()
                if (nm.isNotEmpty()) return ReflexResult.ReplaySkill(nm)
            }
        }
        if (norm in setOf("list skills", "show skills", "my skills", "स्किल्स दाखव", "सेव्ह स्किल्स", "スキル一覧", "스킬 목록", "显示技能")) {
            return ReflexResult.ListSkills
        }
        if (norm in setOf("evolution stats", "self improve stats", "evolution iq", "my evolution", "स्वतः सुधारणा दाखव", "सुधारणा दाखव", "आतापर्यंत काय शिकलास", "estadísticas evolución", "進化統計", "진화 통계", "进化统计")) {
            return ReflexResult.ShowEvolutionStats
        }
        if (norm in setOf("qa test", "qa test this app", "find bugs", "bug hunter", "run qa", "बग हंटर चालव", "बग शोध", "अ‍ॅप टेस्ट कर", "buscar errores", "バグ検索", "버그 찾기", "查找错误")) {
            return ReflexResult.RunQABugHunter
        }

        // 1. Guide Mode toggles (Global)
        if (norm in setOf("guide mode", "guide mode on", "teach mode", "teach mode on", "गाईड मोड", "गाईड मोड ऑन", "गाईड मोड चालू", "शिकव मोड", "modo guía", "mode guide", "ガイドモード", "가이드 모드", "引导模式", "وضع الدليل")) {
            return ReflexResult.SetGuideMode(true)
        }
        if (norm in setOf("guide mode off", "teach mode off", "exit guide", "normal mode", "गाईड मोड बंद", "गाईड मोड ऑफ", "शिकव मोड बंद", "salir guía", "ガイド終了", "가이드 끄기", "关闭引导")) {
            return ReflexResult.SetGuideMode(false)
        }

        // 2. Silent Pill Mode toggles (Global)
        if (norm in setOf("silent mode", "silent mode on", "silent pill", "mute voice", "सायलेंट मोड", "सायलेंट मोड ऑन", "सायलेंट मोड चालू", "आवाज बंद", "modo silencio", "mode silencieux", "サイレントモード", "무음 모드", "静音模式", "الوضع الصامت")) {
            return ReflexResult.SetSilentMode(true)
        }
        if (norm in setOf("silent mode off", "unmute voice", "voice reply on", "सायलेंट मोड बंद", "सायलेंट मोड ऑफ", "आवाज चालू", "サイレント解除", "무음 해제", "关闭静音")) {
            return ReflexResult.SetSilentMode(false)
        }

        // 3. Live Number Badges (Global)
        if (norm in setOf("show numbers", "numbers", "number grid", "show grid", "नंबर दाखव", "नंबर्स दाखव", "बटण नंबर दाखव", "number dakhav", "mostrar números", "afficher numéros", "nummern zeigen", "番号表示", "번호 표시", "显示数字", "أظهر الأرقام", "показать номера")) {
            return ReflexResult.ShowNumbers
        }
        if (norm in setOf("hide numbers", "clear numbers", "remove numbers", "नंबर लपव", "नंबर बंद", "नंबर काढ", "number band", "ocultar números", "cacher numéros", "番号非表示", "번호 숨기기", "隐藏数字", "أخف الأرقام")) {
            return ReflexResult.HideNumbers
        }

        // 4. Direct Number Tap (Global)
        if (words.size <= 4) {
            val m = TAP_NUM_REGEX.matchEntire(norm)
            if (m != null) {
                val id = m.groupValues[1].toIntOrNull() ?: 0
                val explicitTapWord = listOf("tap", "click", "press", "number", "#", "दाब", "क्लिक", "टॅप", "नंबर", "dab", "daba", "tocar", "cliquer", "klicken", "番", "번", "号", "اضغط", "нажми").any { norm.contains(it) }
                if (id in 1..95 && (numbersVisible || explicitTapWord)) {
                    return ReflexResult.TapNumber(id)
                }
            }
        }

        // 5. Instant Navigation Reflexes (Global 15+ Languages)
        if (words.size <= 3) {
            if (norm in setOf("back", "go back", "मागे", "मागे जा", "पळ मागे", "वापस जा", "piche jao", "atrás", "volver", "retour", "zurück", "voltar", "戻る", "뒤로", "返回", "رجوع", "назад", "geri", "kembali")) return ReflexResult.Back
            if (norm in setOf("home", "go home", "होम", "होमवर जा", "घरी जा", "home screen", "inicio", "accueil", "startseite", "ホーム", "홈", "主页", "الرئيسية", "домой")) return ReflexResult.Home
            if (norm in setOf("scroll down", "खाली स्क्रोल", "खाली जा", "खालती घे", "niche scroll", "bajar", "descendre", "nach unten", "下にスクロール", "아래로 스크롤", "向下滚动", "انزل", "вниз")) return ReflexResult.ScrollDown
            if (norm in setOf("scroll up", "वर स्क्रोल", "वर जा", "वरती घे", "upar scroll", "subir", "monter", "nach oben", "上にスクロール", "위로 스크롤", "向上滚动", "اصعد", "вверх")) return ReflexResult.ScrollUp
            if (norm in setOf("scroll to top", "go to top", "top", "सगळ्यात वर", "सगळ्यात वर जा", "वरती जा एकदम", "arriba del todo", "一番上", "맨 위로", "回到顶部")) return ReflexResult.ScrollToTop
        }

        return ReflexResult.None
    }
}
