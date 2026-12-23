package com.ghosttap.agent

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class LearnedStep(
    val action: String,       // "tap" | "type"
    val pkg: String,
    val label: String,
    val viewId: String,
    val text: String,
    val cx: Int,
    val cy: Int
)

object GhostLearnEngine {

    @Volatile var isRecording: Boolean = false
        private set
    @Volatile var currentSkillName: String = ""
        private set

    private val recordedSteps = mutableListOf<LearnedStep>()
    private var lastEventTs: Long = 0L

    private fun skillDir(ctx: Context): File = File(ctx.filesDir, "ghostskills").apply { mkdirs() }

    private fun cleanName(raw: String): String =
        raw.lowercase().trim().replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").trim('_').take(40).ifBlank { "skill_${System.currentTimeMillis() / 1000}" }

    fun startRecording(name: String): String {
        val clean = cleanName(name)
        recordedSteps.clear()
        currentSkillName = clean
        isRecording = true
        lastEventTs = 0L
        return "GhostLearn Recording ON: '$clean' — आता काम एकदा स्वतः करून दाखव!"
    }

    fun onUserEvent(event: AccessibilityEvent?) {
        if (!isRecording || event == null) return
        val now = System.currentTimeMillis()
        if (now - lastEventTs < 280L) return

        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == "com.ghosttap.agent") return

        val src = event.source
        val r = Rect()
        if (src != null) runCatching { src.getBoundsInScreen(r) }
        val vid = src?.viewIdResourceName?.substringAfterLast("/")?.take(36).orEmpty()
        val label = (
            src?.text?.toString()?.trim().orEmpty()
                .ifBlank { src?.contentDescription?.toString()?.trim().orEmpty() }
                .ifBlank { event.text?.joinToString(" ")?.trim().orEmpty() }
        ).take(80)

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (label.isNotEmpty() || vid.isNotEmpty() || (r.width() > 8 && r.height() > 8)) {
                    recordedSteps.add(LearnedStep("tap", pkg, label, vid, "", r.centerX(), r.centerY()))
                    lastEventTs = now
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val typed = event.text?.joinToString(" ")?.trim().orEmpty().take(120)
                if (typed.isNotEmpty()) {
                    // Coalesce consecutive typing in the same box
                    if (recordedSteps.isNotEmpty() && recordedSteps.last().action == "type" && recordedSteps.last().pkg == pkg) {
                        recordedSteps[recordedSteps.lastIndex] = recordedSteps.last().copy(text = typed)
                    } else {
                        recordedSteps.add(LearnedStep("type", pkg, label, vid, typed, r.centerX(), r.centerY()))
                    }
                    lastEventTs = now
                }
            }
        }
    }

    fun stopAndSave(ctx: Context): String {
        if (!isRecording) return "कोणतंही रेकॉर्डिंग चालू नाही."
        isRecording = false
        val name = currentSkillName
        if (recordedSteps.isEmpty()) return "रिकामं रेकॉर्डिंग — एकही टॅप सापडला नाही."

        val root = JSONObject().apply {
            put("name", name)
            put("version", "5.0")
            put("saved_at", System.currentTimeMillis())
            put("start_pkg", recordedSteps.first().pkg)
            val arr = JSONArray()
            for (st in recordedSteps.take(40)) {
                arr.put(JSONObject().apply {
                    put("action", st.action)
                    put("pkg", st.pkg)
                    put("label", st.label)
                    put("viewId", st.viewId)
                    put("text", st.text)
                    put("cx", st.cx)
                    put("cy", st.cy)
                })
            }
            put("steps", arr)
        }
        val f = File(skillDir(ctx), "$name.ghostskill")
        val jsonStr = root.toString(2)
        f.writeText(jsonStr, Charsets.UTF_8)
        val kb = maxOf(1, jsonStr.toByteArray().size / 1024)
        val cnt = recordedSteps.size
        recordedSteps.clear()
        return "Saved '$name.ghostskill' ($cnt steps, ~${kb} KB) — आता 'स्किल चालव $name' म्हण!"
    }

    fun listSkills(ctx: Context): List<String> =
        skillDir(ctx).listFiles()?.filter { it.name.endsWith(".ghostskill") }
            ?.map { it.name.removeSuffix(".ghostskill") }?.sorted() ?: emptyList()

    fun loadSkill(ctx: Context, queryName: String): Pair<String, List<LearnedStep>>? {
        val clean = cleanName(queryName)
        val dir = skillDir(ctx)
        val direct = File(dir, "$clean.ghostskill")
        val file = if (direct.exists()) direct else dir.listFiles()?.firstOrNull {
            it.name.endsWith(".ghostskill") && it.name.lowercase().contains(clean)
        } ?: return null

        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val startPkg = obj.optString("start_pkg", "")
            val arr = obj.optJSONArray("steps") ?: return null
            val steps = mutableListOf<LearnedStep>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                steps.add(LearnedStep(
                    action = o.optString("action", "tap"),
                    pkg = o.optString("pkg", ""),
                    label = o.optString("label", ""),
                    viewId = o.optString("viewId", ""),
                    text = o.optString("text", ""),
                    cx = o.optInt("cx", 0),
                    cy = o.optInt("cy", 0)
                ))
            }
            startPkg to steps
        }.getOrNull()
    }

    /** Finds the live screen node matching a learned step semantically (viewId -> label -> fallback coords). */
    fun findMatchingRect(root: AccessibilityNodeInfo?, step: LearnedStep): Rect? {
        if (root == null) return null
        var bestByLabel: Rect? = null
        val wantLabel = step.label.lowercase().trim()
        val wantVid = step.viewId.lowercase().trim()

        fun walk(n: AccessibilityNodeInfo, depth: Int): Rect? {
            if (depth > 20 || !n.isVisibleToUser) return null
            val vid = n.viewIdResourceName?.substringAfterLast("/")?.lowercase().orEmpty()
            val txt = n.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() >= 10 && r.height() >= 10) {
                if (wantVid.isNotEmpty() && vid == wantVid && (wantLabel.isEmpty() || txt.contains(wantLabel) || desc.contains(wantLabel))) {
                    return r
                }
                if (wantLabel.isNotEmpty() && (txt == wantLabel || desc == wantLabel || txt.contains(wantLabel) || desc.contains(wantLabel))) {
                    if (bestByLabel == null) bestByLabel = Rect(r)
                }
            }
            for (i in 0 until n.childCount) {
                val hit = n.getChild(i)?.let { walk(it, depth + 1) }
                if (hit != null) return hit
            }
            return null
        }

        return walk(root, 0) ?: bestByLabel
    }

    /** Save an auto-crystallized or self-healed .ghostskill to disk (2-5 KB). */
    fun saveCrystallizedSkill(ctx: Context, rawName: String, steps: List<LearnedStep>): File? {
        if (steps.isEmpty()) return null
        val name = cleanName(rawName)
        val root = JSONObject().apply {
            put("name", name)
            put("version", "5.2")
            put("saved_at", System.currentTimeMillis())
            put("start_pkg", steps.first().pkg)
            val arr = JSONArray()
            for (st in steps.take(40)) {
                arr.put(JSONObject().apply {
                    put("action", st.action)
                    put("pkg", st.pkg)
                    put("label", st.label)
                    put("viewId", st.viewId)
                    put("text", st.text)
                    put("cx", st.cx)
                    put("cy", st.cy)
                })
            }
            put("steps", arr)
        }
        val f = File(skillDir(ctx), "$name.ghostskill")
        f.writeText(root.toString(2), Charsets.UTF_8)
        return f
    }
}
