package com.ghosttap.agent

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class AppEntry(
    val packageName: String,
    val label: String,
    val category: String,
    val isRed: Boolean
)

data class SkillCartridge(
    val skillId: String,
    val appPkg: String,
    val title: String,
    val stepsCompact: String
)

class SkillMemoryDb(context: Context) : SQLiteOpenHelper(context, "ghosttap_memory.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS apps (" +
                "pkg TEXT PRIMARY KEY, " +
                "label TEXT, " +
                "category TEXT, " +
                "is_red INTEGER DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS skills (" +
                "skill_id TEXT PRIMARY KEY, " +
                "app_pkg TEXT, " +
                "title TEXT, " +
                "steps_compact TEXT, " +
                "updated_at INTEGER)"
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS activity_log (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, summary TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun replaceApps(entries: List<AppEntry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("apps", null, null)
            entries.forEach { e ->
                val cv = ContentValues().apply {
                    put("pkg", e.packageName)
                    put("label", e.label)
                    put("category", e.category)
                    put("is_red", if (e.isRed) 1 else 0)
                }
                db.insert("apps", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getAppCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM apps", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getSkillCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM skills", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun saveSkill(skill: SkillCartridge) {
        val cv = ContentValues().apply {
            put("skill_id", skill.skillId.lowercase().trim().take(60))
            put("app_pkg", skill.appPkg.trim().take(120))
            put("title", skill.title.trim().take(80))
            put("steps_compact", skill.stepsCompact.trim().take(1600))
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("skills", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getAllSkills(): List<SkillCartridge> {
        val out = mutableListOf<SkillCartridge>()
        readableDatabase.rawQuery(
            "SELECT skill_id, app_pkg, title, steps_compact FROM skills ORDER BY updated_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(SkillCartridge(c.getString(0), c.getString(1), c.getString(2), c.getString(3)))
            }
        }
        return out
    }

    fun findPackageByQuery(query: String): AppEntry? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val all = getAllApps()
        return all.firstOrNull { it.label.lowercase() == q }
            ?: all.firstOrNull { it.packageName.lowercase() == q }
            ?: all.firstOrNull { it.label.lowercase().contains(q) }
            ?: all.firstOrNull { q.contains(it.label.lowercase()) && it.label.length >= 3 }
    }

    fun getAllApps(): List<AppEntry> {
        val out = mutableListOf<AppEntry>()
        readableDatabase.rawQuery("SELECT pkg, label, category, is_red FROM apps ORDER BY label ASC", null).use { c ->
            while (c.moveToNext()) {
                out.add(AppEntry(c.getString(0), c.getString(1), c.getString(2), c.getInt(3) == 1))
            }
        }
        return out
    }

    fun getCompactAppsIndex(limit: Int = 160, goalHint: String = ""): String {
        val all = getAllApps()
        if (all.isEmpty()) return "Not scanned yet."
        val g = goalHint.lowercase()
        val priority = setOf("youtube", "whatsapp", "chrome", "instagram", "spotify", "settings", "gmail", "telegram", "camera", "maps", "gallery", "play store")
        val sorted = all.sortedByDescending { a ->
            val l = a.label.lowercase()
            when {
                g.isNotBlank() && l.length >= 3 && g.contains(l) -> 3
                priority.any { l.contains(it) } -> 2
                else -> 1
            }
        }.take(limit)
        return sorted.joinToString(", ") { "${it.label}=${it.packageName}" }
    }

    fun findRelevantSkill(goal: String): SkillCartridge? {
        val g = goal.lowercase()
        readableDatabase.rawQuery("SELECT skill_id, app_pkg, title, steps_compact FROM skills", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val title = c.getString(2)
                if (g.contains(title.lowercase()) || g.contains(id.replace("_", " "))) {
                    return SkillCartridge(id, c.getString(1), title, c.getString(3))
                }
            }
        }
        return null
    }

    fun exportSkillsJson(): String {
        val arr = JSONArray()
        getAllSkills().forEach { s ->
            arr.put(JSONObject().apply {
                put("skill_id", s.skillId); put("app_pkg", s.appPkg)
                put("title", s.title); put("steps_compact", s.stepsCompact)
            })
        }
        return arr.toString(2)
    }

    fun importSkillsJson(raw: String): Int {
        val trimmed = raw.trim()
        var count = 0
        val arr = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONArray().put(JSONObject(trimmed))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title", "").trim()
            val steps = o.optString("steps_compact", "").trim()
            if (title.isNotEmpty() && steps.isNotEmpty()) {
                val id = o.optString("skill_id", title.lowercase().replace(Regex("[^a-z0-9]+"), "_")).ifBlank { "imp_$i" }
                saveSkill(SkillCartridge(id, o.optString("app_pkg", ""), title, steps))
                count++
            }
        }
        return count
    }

    data class HistoryEntry(val ts: Long, val summary: String)

    fun addLog(summary: String) {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("ts", now)
            put("summary", summary.trim().take(140))
        }
        writableDatabase.insert("activity_log", null, cv)
        // Ultra-low-memory auto-prune: keep strictly last 7 days & max 250 compact rows (<150 KB total)
        val sevenDaysAgo = now - 7L * 24L * 60L * 60L * 1000L
        writableDatabase.execSQL("DELETE FROM activity_log WHERE ts < ?", arrayOf(sevenDaysAgo.toString()))
        writableDatabase.execSQL("DELETE FROM activity_log WHERE id NOT IN (SELECT id FROM activity_log ORDER BY id DESC LIMIT 250)")
    }

    fun getRecentLogs(limit: Int = 15): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT summary FROM activity_log ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun getHistoryEntries(onlyToday: Boolean, limit: Int = 120): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        val cutoff = if (onlyToday) {
            val cal = java.util.Calendar.getInstance()
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            cal.timeInMillis
        } else {
            System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
        }
        readableDatabase.rawQuery(
            "SELECT ts, summary FROM activity_log WHERE ts >= ? ORDER BY id DESC LIMIT ?",
            arrayOf(cutoff.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(HistoryEntry(c.getLong(0), c.getString(1)))
        }
        return out
    }

    fun clearHistory() {
        writableDatabase.execSQL("DELETE FROM activity_log")
    }
}
