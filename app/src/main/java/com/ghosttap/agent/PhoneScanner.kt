package com.ghosttap.agent

import android.content.Context
import android.content.Intent

object PhoneScanner {

    fun scanAndSave(context: Context): String {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val seen = HashSet<String>()
        val entries = mutableListOf<AppEntry>()

        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (!seen.add(pkg)) continue
            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            val isRed = TrustZones.classifyPackage(pkg) == TrustLevel.RED
            val cat = categorize(pkg, label, isRed)
            entries.add(AppEntry(pkg, label, cat, isRed))
        }

        val db = SkillMemoryDb(context)
        db.replaceApps(entries)
        val editors = entries.count { it.category == "video" }
        val social = entries.count { it.category == "social" }
        return "Scanned ${entries.size} apps ($social social, $editors video) & saved!"
    }

    private fun categorize(pkg: String, label: String, isRed: Boolean): String {
        if (isRed) return "banking_red"
        val s = "$pkg $label".lowercase()
        return when {
            s.contains("vlog") || s.contains("capcut") || s.contains("vn") || s.contains("inshot") || s.contains("kinemaster") -> "video"
            s.contains("canva") || s.contains("pixellab") || s.contains("snapseed") || s.contains("lightroom") -> "design"
            s.contains("youtube") || s.contains("instagram") || s.contains("whatsapp") || s.contains("telegram") || s.contains("twitter") || s.contains("facebook") -> "social"
            s.contains("chrome") || s.contains("browser") || s.contains("firefox") || s.contains("brave") -> "browser"
            else -> "app"
        }
    }
}
