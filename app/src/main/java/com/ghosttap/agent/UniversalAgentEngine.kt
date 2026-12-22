package com.ghosttap.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

enum class AiProvider(val displayName: String, val defaultModel: String, val defaultBaseUrl: String) {
    GEMINI("Gemini (Google)", "gemini-3.5-flash-lite", "https://generativelanguage.googleapis.com/v1beta"),
    OPENAI("OpenAI (ChatGPT)", "gpt-4o-mini", "https://api.openai.com/v1"),
    GROQ("Groq (Ultra-Fast Free)", "llama-3.3-70b-versatile", "https://api.groq.com/openai/v1"),
    OPENROUTER("OpenRouter (100+ Models)", "google/gemini-2.0-flash-exp:free", "https://openrouter.ai/api/v1"),
    CLAUDE("Claude (Anthropic)", "claude-3-5-sonnet-latest", "https://api.anthropic.com/v1"),
    CUSTOM("Custom OpenAI-Compatible", "local-model", "http://127.0.0.1:11434/v1");

    companion object {
        fun fromName(name: String?): AiProvider = entries.firstOrNull { it.name == name } ?: GEMINI
    }
}

enum class PerfMode(val label: String, val maxTreeChars: Int, val maxHistory: Int) {
    ECO_COMPACT("Eco / Low-Model Optimized", 3500, 4),
    FLAGSHIP_PRO("Flagship High-Performance", 9000, 12);

    companion object {
        fun fromName(name: String?): PerfMode = entries.firstOrNull { it.name == name } ?: ECO_COMPACT
    }
}

data class AgentConfig(
    val provider: AiProvider,
    val apiKey: String,
    val model: String,
    val baseUrl: String,
    val perfMode: PerfMode
)

data class AgentStep(
    val action: String,
    val x: Float = 0f,
    val y: Float = 0f,
    val x2: Float = 0f,
    val y2: Float = 0f,
    val text: String = "",
    val appPackage: String = "",
    val targetLabel: String = "",
    val ghostState: GhostState = GhostState.THINKING,
    val requiresPermission: Boolean = false,
    val reason: String = ""
)

object UniversalAgentEngine {

    @Volatile
    private var activeConn: HttpURLConnection? = null

    fun cancelActiveCall() {
        runCatching { activeConn?.disconnect() }
        activeConn = null
    }

    fun decideNextStep(
        config: AgentConfig,
        userGoal: String,
        currentPackage: String,
        screenTreeJson: String,
        history: List<String>,
        appsIndex: String,
        skillHint: String
    ): AgentStep {
        val prompt = buildString {
            appendLine("You are GhostTap, an Android Accessibility AI Agent.")
            appendLine("User may command in Marathi, Hindi, Hinglish, or English.")
            appendLine("STRICT RULES:")
            appendLine("1. Always keep 'reason' and 'text' replies ultra-short: MAX 1-2 short lines.")
            appendLine("2. To open an app (e.g. YouTube, Chrome, VN, CapCut), return action='open_app' with exact package from INSTALLED_APPS.")
            appendLine("3. If user only asks a question (no phone tap needed), return action='reply' with a 1-2 line answer in 'text'.")
            appendLine("4. If user asks to scan their phone apps, return action='scan_phone'.")
            appendLine("5. For multi-step goals (open -> search -> open video -> like -> comment), execute ONE next step per call and check COMPLETED_HISTORY.")
            appendLine("6. Set requires_permission=true BEFORE posting comments, sending messages/emails, submitting forms, or deleting items.")
            appendLine()
            appendLine("GOAL: $userGoal")
            appendLine("CURRENT_APP: $currentPackage")
            appendLine("INSTALLED_APPS: ${appsIndex.take(1800)}")
            if (skillHint.isNotBlank()) appendLine("SAVED_SKILL_PLAYBOOK: $skillHint")
            appendLine("COMPLETED_HISTORY: ${history.takeLast(config.perfMode.maxHistory).joinToString(" -> ")}")
            appendLine("VISIBLE_ELEMENTS: ${screenTreeJson.take(config.perfMode.maxTreeChars)}")
            appendLine()
            appendLine("Return ONLY valid JSON:")
            appendLine("""{"action":"open_app|tap|type|swipe|draw|back|home|scan_phone|reply|done","app_package":"","x":0,"y":0,"x2":0,"y2":0,"text":"","target_label":"","ghost_state":"TAPPING|TYPING|DRAWING|IDLE","requires_permission":false,"reason":"1 short line"}""")
        }

        val rawText = when (config.provider) {
            AiProvider.GEMINI -> callGemini(config, prompt)
            AiProvider.CLAUDE -> callClaude(config, prompt)
            else -> callOpenAiCompat(config, prompt)
        } ?: return AgentStep(action = "done", ghostState = GhostState.IDLE, reason = "Stopped or API error")

        val cleaned = rawText
            .replace(Regex("^```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("```$"), "")
            .trim()
        val startIdx = cleaned.indexOf('{')
        val endIdx = cleaned.lastIndexOf('}')
        val jsonSlice = if (startIdx >= 0 && endIdx > startIdx) cleaned.substring(startIdx, endIdx + 1) else cleaned

        val json = JSONObject(jsonSlice)
        return AgentStep(
            action = json.optString("action", "done").lowercase(),
            x = json.optDouble("x", 0.0).toFloat(),
            y = json.optDouble("y", 0.0).toFloat(),
            x2 = json.optDouble("x2", 0.0).toFloat(),
            y2 = json.optDouble("y2", 0.0).toFloat(),
            text = json.optString("text", ""),
            appPackage = json.optString("app_package", ""),
            targetLabel = json.optString("target_label", ""),
            ghostState = GhostState.fromString(json.optString("ghost_state", "TAPPING")),
            requiresPermission = json.optBoolean("requires_permission", false),
            reason = json.optString("reason", "")
        )
    }

    private fun callGemini(cfg: AgentConfig, prompt: String): String? {
        val base = cfg.baseUrl.trimEnd('/')
        val url = URL("$base/models/${cfg.model}:generateContent?key=${cfg.apiKey}")
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.15)
                put("responseMimeType", "application/json")
            })
        }
        val body = postJson(url, payload.toString(), emptyMap()) ?: return null
        return JSONObject(body).getJSONArray("candidates")
            .getJSONObject(0).getJSONObject("content")
            .getJSONArray("parts").getJSONObject(0).getString("text")
    }

    private fun callOpenAiCompat(cfg: AgentConfig, prompt: String): String? {
        val base = cfg.baseUrl.trimEnd('/')
        val url = URL("$base/chat/completions")
        val payload = JSONObject().apply {
            put("model", cfg.model)
            put("temperature", 0.15)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }))
        }
        val headers = mutableMapOf<String, String>()
        if (cfg.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${cfg.apiKey}"
        if (cfg.provider == AiProvider.OPENROUTER) headers["HTTP-Referer"] = "https://github.com/praduman-supanekar/GhostTap"
        val body = postJson(url, payload.toString(), headers) ?: return null
        return JSONObject(body).getJSONArray("choices")
            .getJSONObject(0).getJSONObject("message").getString("content")
    }

    private fun callClaude(cfg: AgentConfig, prompt: String): String? {
        val base = cfg.baseUrl.trimEnd('/')
        val url = URL("$base/messages")
        val payload = JSONObject().apply {
            put("model", cfg.model)
            put("max_tokens", 512)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }))
        }
        val headers = mapOf(
            "x-api-key" to cfg.apiKey,
            "anthropic-version" to "2023-06-01"
        )
        val body = postJson(url, payload.toString(), headers) ?: return null
        return JSONObject(body).getJSONArray("content").getJSONObject(0).getString("text")
    }

    private fun postJson(url: URL, jsonBody: String, headers: Map<String, String>): String? {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            connectTimeout = 12000
            readTimeout = 20000
            doOutput = true
        }
        activeConn = conn
        return try {
            OutputStreamWriter(conn.outputStream).use { it.write(jsonBody) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream.bufferedReader().use { it.readText() }
            if (conn.responseCode in 200..299) text else null
        } catch (_: Exception) {
            null
        } finally {
            if (activeConn === conn) activeConn = null
            runCatching { conn.disconnect() }
        }
    }
}
