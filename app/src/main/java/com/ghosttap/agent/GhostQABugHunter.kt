package com.ghosttap.agent

import android.content.Context
import android.graphics.Rect
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class QAFinding(
    val severity: String,
    val category: String,
    val detail: String
)

object GhostQABugHunter {

    private val UNSAFE_QA_WORDS = listOf(
        "delete", "remove", "logout", "log out", "sign out", "uninstall", "pay", "upi",
        "checkout", "buy", "order", "transfer", "send", "post", "publish", "call", "dial",
        "reset", "clear", "block", "report", "unsubscribe",
        "eliminar", "borrar", "pagar", "supprimer", "payer", "löschen", "bezahlen",
        "削除", "決済", "支払", "삭제", "결제", "删除", "支付", "удалить", "оплатить", "حذف", "دفع"
    )

    fun isSafeToProbe(label: String): Boolean {
        val low = label.lowercase()
        return UNSAFE_QA_WORDS.none { low.contains(it) }
    }

    fun pickSafeCandidates(spatialText: String, bounds: Map<Int, Rect>, limit: Int = 6): List<Triple<Int, String, Rect>> {
        val out = mutableListOf<Triple<Int, String, Rect>>()
        val lineRx = Regex("#(\\d+)\\s+\\[([^\\]]+)\\]\\s+\"([^\"]*)\"")
        for (ln in spatialText.lines()) {
            if (out.size >= limit) break
            val m = lineRx.find(ln) ?: continue
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val tag = m.groupValues[2]
            val label = m.groupValues[3]
            if (tag.startsWith("TXT") || tag.startsWith("HEADER") || tag.startsWith("INPUT")) continue
            if (!isSafeToProbe(label)) continue
            val r = bounds[id] ?: continue
            if (r.width() < 24 || r.height() < 24) continue
            out.add(Triple(id, label.ifBlank { "Unlabeled #$id" }, r))
        }
        return out
    }

    fun auditAccessibility(spatialText: String): List<QAFinding> {
        val findings = mutableListOf<QAFinding>()
        val rx = Regex("\\[BTN\\]\\s+\"(ImageView|ImageButton|View|FrameLayout|LinearLayout)\"")
        val unlabeledCount = rx.findAll(spatialText).count()
        if (unlabeledCount >= 2) {
            findings.add(QAFinding("MEDIUM", "A11y Missing Labels", "$unlabeledCount clickable icon buttons have no contentDescription/label."))
        }
        return findings
    }

    fun saveReport(ctx: Context, targetPkg: String, testedCount: Int, findings: List<QAFinding>): Pair<File, String> {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = File(ctx.filesDir, "qa_reports").apply { mkdirs() }
        val f = File(dir, "QA_${targetPkg.replace('.', '_')}_$ts.md")
        val md = buildString {
            appendLine("# GhostDive v5.1 Autonomous QA Bug Report")
            appendLine("- **Target App:** `$targetPkg`")
            appendLine("- **Timestamp:** $ts")
            appendLine("- **Safe Controls Probed:** $testedCount")
            appendLine("- **Issues Found:** ${findings.size}")
            appendLine()
            if (findings.isEmpty()) {
                appendLine("All probed controls responded cleanly with zero crashes or dead buttons.")
            } else {
                appendLine("## Findings")
                for ((idx, item) in findings.withIndex()) {
                    appendLine("${idx + 1}. **[${item.severity}] ${item.category}:** ${item.detail}")
                }
            }
        }
        f.writeText(md, Charsets.UTF_8)
        return f to md
    }
}
