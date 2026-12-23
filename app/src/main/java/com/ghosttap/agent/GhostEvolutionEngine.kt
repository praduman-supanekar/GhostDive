package com.ghosttap.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object GhostEvolutionEngine {

    private const val FILE_NAME = "ghost_evolution.json"
    private const val MAX_LESSONS = 60
    private const val MAX_SKILLS = 30
    private const val MAX_PROFILES = 40

    private fun storeFile(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    @Synchronized
    private fun loadDb(ctx: Context): JSONObject {
        val f = storeFile(ctx)
        if (!f.exists()) return defaultDb()
        return runCatching { JSONObject(f.readText(Charsets.UTF_8)) }.getOrElse { defaultDb() }
    }

    private fun defaultDb(): JSONObject = JSONObject().apply {
        put("version", "5.2.0")
        put("tasks_completed", 0)
        put("mistakes_learned", 0)
        put("skills_crystallized", 0)
        put("self_healed_drifts", 0)
        put("lessons", JSONArray())
        put("app_profiles", JSONObject())
        put("auto_skills", JSONArray())
    }

    @Synchronized
    private fun saveDb(ctx: Context, db: JSONObject) {
        runCatching { storeFile(ctx).writeText(db.toString(2), Charsets.UTF_8) }
    }

    private fun tokenize(s: String): Set<String> =
        s.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
            .toSet()

    /** 1. Auto-Reflexion: Record a failed/stuck action so GhostDive never repeats it. */
    fun recordFailureLesson(ctx: Context, pkg: String, goal: String, failedAction: String, reason: String) {
        if (pkg.isBlank() || failedAction.isBlank()) return
        val db = loadDb(ctx)
        val lessons = db.optJSONArray("lessons") ?: JSONArray()
        val key = "${pkg.lowercase()}|${failedAction.lowercase().take(48)}"
        var updated = false
        for (i in 0 until lessons.length()) {
            val o = lessons.optJSONObject(i) ?: continue
            if (o.optString("key") == key) {
                o.put("hits", o.optInt("hits", 1) + 1)
                o.put("reason", reason.take(100))
                o.put("ts", System.currentTimeMillis())
                updated = true
                break
            }
        }
        if (!updated) {
            lessons.put(JSONObject().apply {
                put("key", key)
                put("pkg", pkg)
                put("goal", goal.take(80))
                put("failed_action", failedAction.take(80))
                put("reason", reason.take(100))
                put("hits", 1)
                put("ts", System.currentTimeMillis())
            })
            db.put("mistakes_learned", db.optInt("mistakes_learned", 0) + 1)
        }
        val trimmed = JSONArray()
        val start = maxOf(0, lessons.length() - MAX_LESSONS)
        for (i in start until lessons.length()) trimmed.put(lessons.get(i))
        db.put("lessons", trimmed)
        saveDb(ctx, db)
    }

    /** Retrieve top relevant self-improved lessons + crystallized playbook hint for prompt injection. */
    fun buildEvolutionPromptHint(ctx: Context, pkg: String, goal: String): String {
        val db = loadDb(ctx)
        val gToks = tokenize(goal)
        val out = mutableListOf<String>()

        val lessons = db.optJSONArray("lessons") ?: JSONArray()
        val matchedLessons = mutableListOf<Pair<Int, String>>()
        for (i in 0 until lessons.length()) {
            val o = lessons.optJSONObject(i) ?: continue
            val lPkg = o.optString("pkg")
            if (lPkg != pkg && pkg.isNotBlank()) continue
            val score = tokenize(o.optString("goal")).intersect(gToks).size + o.optInt("hits", 1)
            matchedLessons.add(score to "AVOID [${o.optString("failed_action")}] (${o.optString("reason")})")
        }
        matchedLessons.sortedByDescending { it.first }.take(3).forEach { out.add(it.second) }

        val skills = db.optJSONArray("auto_skills") ?: JSONArray()
        var bestSkill: Pair<Int, String>? = null
        for (i in 0 until skills.length()) {
            val s = skills.optJSONObject(i) ?: continue
            val overlap = tokenize(s.optString("goal")).intersect(gToks).size
            if (overlap >= 2) {
                val hint = "PROVEN_PATH(${s.optInt("wins", 1)}x): ${s.optString("summary")}"
                if (bestSkill == null || overlap > bestSkill.first) bestSkill = overlap to hint
            }
        }
        bestSkill?.let { out.add(it.second) }

        return if (out.isEmpty()) "" else "SELF_EVOLUTION: " + out.joinToString(" | ")
    }

    /** 2. Auto-Skill Crystallization: Turn successful multi-step runs into reusable skills automatically. */
    fun recordSuccessfulTask(ctx: Context, goal: String, pkg: String, trajectory: List<LearnedStep>) {
        val db = loadDb(ctx)
        db.put("tasks_completed", db.optInt("tasks_completed", 0) + 1)

        if (trajectory.size >= 2) {
            val summary = trajectory.take(8).joinToString(" -> ") {
                if (it.label.isNotBlank()) "${it.action}(${it.label.take(22)})" else it.action
            }
            val skills = db.optJSONArray("auto_skills") ?: JSONArray()
            val cleanGoal = goal.lowercase().trim().take(72)
            var found = false
            for (i in 0 until skills.length()) {
                val s = skills.optJSONObject(i) ?: continue
                if (s.optString("goal") == cleanGoal) {
                    s.put("wins", s.optInt("wins", 1) + 1)
                    s.put("summary", summary)
                    s.put("ts", System.currentTimeMillis())
                    found = true
                    break
                }
            }
            if (!found) {
                skills.put(JSONObject().apply {
                    put("goal", cleanGoal)
                    put("pkg", pkg)
                    put("summary", summary)
                    put("wins", 1)
                    put("ts", System.currentTimeMillis())
                })
                db.put("skills_crystallized", db.optInt("skills_crystallized", 0) + 1)
            }
            val trimmed = JSONArray()
            val start = maxOf(0, skills.length() - MAX_SKILLS)
            for (i in start until skills.length()) trimmed.put(skills.get(i))
            db.put("auto_skills", trimmed)

            // Also materialize as a replayable .ghostskill automatically
            runCatching {
                GhostLearnEngine.saveCrystallizedSkill(ctx, "auto_${cleanGoal.take(28)}", trajectory)
            }
        }
        saveDb(ctx, db)
    }

    /** 3. Self-Healing Drift Tracker: Increment counter when a moved button is auto-repaired. */
    fun recordSelfHeal(ctx: Context) {
        val db = loadDb(ctx)
        db.put("self_healed_drifts", db.optInt("self_healed_drifts", 0) + 1)
        saveDb(ctx, db)
    }

    /** 4. Adaptive Per-App Speed Self-Tuner: Optimize post-action settle delay per app. */
    fun recordAppTiming(ctx: Context, pkg: String, uiChanged: Boolean, observedMs: Long) {
        if (pkg.isBlank()) return
        val db = loadDb(ctx)
        val profiles = db.optJSONObject("app_profiles") ?: JSONObject()
        val p = profiles.optJSONObject(pkg) ?: JSONObject().apply {
            put("avg_ms", 420L)
            put("ok", 0)
            put("stalls", 0)
        }
        val prevAvg = p.optLong("avg_ms", 420L)
        val clamped = observedMs.coerceIn(180L, 1200L)
        val newAvg = ((prevAvg * 3) + clamped) / 4
        p.put("avg_ms", if (uiChanged) newAvg else (newAvg + 120L).coerceAtMost(950L))
        if (uiChanged) p.put("ok", p.optInt("ok", 0) + 1) else p.put("stalls", p.optInt("stalls", 0) + 1)
        if (profiles.length() < MAX_PROFILES || profiles.has(pkg)) {
            profiles.put(pkg, p)
        }
        db.put("app_profiles", profiles)
        saveDb(ctx, db)
    }

    fun recommendedDelayMs(ctx: Context, pkg: String, defaultMs: Long): Long {
        if (pkg.isBlank()) return defaultMs
        val db = loadDb(ctx)
        val p = db.optJSONObject("app_profiles")?.optJSONObject(pkg) ?: return defaultMs
        val avg = p.optLong("avg_ms", defaultMs)
        return avg.coerceIn(220L, 950L)
    }

    /** 5. Evolution IQ Scorecard (0ms local display). */
    fun getScorecardSummary(ctx: Context): String {
        val db = loadDb(ctx)
        val tasks = db.optInt("tasks_completed", 0)
        val mistakes = db.optInt("mistakes_learned", 0)
        val skills = db.optInt("skills_crystallized", 0)
        val healed = db.optInt("self_healed_drifts", 0)
        val tuned = db.optJSONObject("app_profiles")?.length() ?: 0
        return "Evolution IQ v5.2 • Tasks: $tasks | Lessons: $mistakes | Auto-Skills: $skills | Self-Healed: $healed | Tuned Apps: $tuned"
    }
}
