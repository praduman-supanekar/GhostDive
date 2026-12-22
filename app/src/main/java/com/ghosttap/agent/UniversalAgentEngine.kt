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
    FLAGSHIP_PRO("Flagship High-Performance", 9500, 14);

    companion object {
        fun fromName(name: String?): PerfMode = entries.firstOrNull { it.name == name } ?: ECO_COMPACT
    }
}

data class AgentConfig(
    val provider: AiProvider,
    val apiKey: String,
    val model: String,
    val baseUrl: String,
    val perfMode: PerfMode,
    val customInstructions: String = "",
    val enableVision: Boolean = true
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
    val planSummary: String = "",
    val skillTopic: String = "",
    val ghostState: GhostState = GhostState.THINKING,
    val requiresPermission: Boolean = false,
    val reason: String = "",
    val planSteps: List<String> = emptyList()
)

object UniversalAgentEngine {

    @Volatile
    private var activeConn: HttpURLConnection? = null

    @Volatile
    var lastError: String = ""

    @Volatile
    private var lastWorkingGeminiModel: String = ""

    @Volatile
    var onApiCall: (() -> Unit)? = null

    fun cancelActiveCall() {
        runCatching { activeConn?.disconnect() }
        activeConn = null
    }

    fun createMasterPlan(
        config: AgentConfig,
        userGoal: String,
        currentPackage: String,
        appsIndex: String,
        skillHint: String,
        sessionMemory: List<String>
    ): List<String> {
        val prompt = buildString {
            appendLine("You are GhostTap v1.0 Planner. Analyze the user's FULL request (in any language) and produce a concise step-by-step Android execution plan (2 to 8 steps).")
            appendLine("Reply steps in the user's language (short 3-6 words per step). If no phone action is needed (just a chat/question), return empty steps [].")
            if (config.customInstructions.isNotBlank()) {
                appendLine("USER_CUSTOM_INSTRUCTIONS: ${config.customInstructions.take(400)}")
            }
            if (sessionMemory.isNotEmpty()) {
                appendLine("RECENT_SESSION: ${sessionMemory.takeLast(5).joinToString(" | ")}")
            }
            appendLine("USER_FULL_REQUEST: $userGoal")
            appendLine("CURRENT_APP: $currentPackage")
            appendLine("INSTALLED_APPS: ${appsIndex.take(1500)}")
            if (skillHint.isNotBlank()) appendLine("SAVED_SKILL_PLAYBOOK: $skillHint")
            appendLine("""Return ONLY valid JSON: {"steps":["1. Open YouTube","2. Search topic","3. Open video","4. Tap Like"]}""")
        }
        val raw = callProvider(config, prompt, screenshotBase64 = null, trackAsActive = true) ?: return emptyList()
        val json = runCatching { extractJsonObject(raw) }.getOrNull() ?: return emptyList()
        val arr = json.optJSONArray("steps") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out.take(10)
    }

    fun decideNextStep(
        config: AgentConfig,
        userGoal: String,
        currentPackage: String,
        screenTreeJson: String,
        history: List<String>,
        appsIndex: String,
        skillHint: String,
        masterPlan: List<String> = emptyList(),
        sessionMemory: List<String> = emptyList(),
        screenshotBase64: String? = null
    ): AgentStep {
        val prompt = buildString {
            appendLine("You are GhostTap v1.0, an OpenAI-Skydive-class Android Phone-Use AI Agent.")
            appendLine("User may speak or type in ANY language (Marathi, Hindi, Hinglish, English, German, etc.).")
            appendLine("STRICT RULES:")
            appendLine("1. Always reply in the SAME language the user used, keeping 'reason', 'plan_summary', and 'text' ultra-short (MAX 1-2 short lines).")
            appendLine("2. If user greets you, asks how you are, or asks a general question (no phone tap needed), return action='reply' with a warm 1-2 line reply in 'text'.")
            appendLine("3. To open any app (YouTube, Chrome, VN, CapCut, WhatsApp), return action='open_app' with exact package from INSTALLED_APPS.")
            appendLine("4. If user asks to TEACH or SHOW WHERE to click ('shikav', 'dakhav', 'teach me', 'show where'), return action='point' with target (x,y) and 1-line tip in 'reason' — DO NOT tap.")
            appendLine("5. If user asks to LEARN a new skill/app workflow ('learn', 'shik', 'mastery'), return action='learn_skill' with 'skill_topic'.")
            appendLine("6. If user asks to scan phone apps, return action='scan_phone'.")
            appendLine("7. Follow MASTER_PLAN strictly one step at a time, check COMPLETED_HISTORY, and put concise progress in 'plan_summary' (e.g. '2/5: Tap Search').")
            appendLine("8. Set requires_permission=true BEFORE posting comments, sending messages/emails, submitting forms, payments, or deleting items.")
            if (config.customInstructions.isNotBlank()) {
                appendLine("USER_CUSTOM_INSTRUCTIONS: ${config.customInstructions.take(400)}")
            }
            if (sessionMemory.isNotEmpty()) {
                appendLine("RECENT_SESSION: ${sessionMemory.takeLast(5).joinToString(" | ")}")
            }
            if (masterPlan.isNotEmpty()) {
                appendLine("MASTER_PLAN: ${masterPlan.joinToString(" -> ")}")
            }
            appendLine()
            appendLine("GOAL: $userGoal")
            appendLine("CURRENT_APP: $currentPackage")
            appendLine("INSTALLED_APPS: ${appsIndex.take(1800)}")
            if (skillHint.isNotBlank()) appendLine("SAVED_SKILL_PLAYBOOK: $skillHint")
            appendLine("COMPLETED_HISTORY: ${history.takeLast(config.perfMode.maxHistory).joinToString(" -> ")}")
            appendLine("VISIBLE_ELEMENTS: ${screenTreeJson.take(config.perfMode.maxTreeChars)}")
            if (screenshotBase64 != null) appendLine("SCREENSHOT_ATTACHED: Use visual layout + coordinates if UI labels are missing.")
            appendLine()
            appendLine("Return ONLY valid JSON:")
            appendLine("""{"action":"open_app|tap|type|swipe|draw|point|back|home|scan_phone|learn_skill|reply|done","app_package":"","x":0,"y":0,"x2":0,"y2":0,"text":"","target_label":"","plan_summary":"1/4: short step","plan_steps":["1. Open app","2. Search"],"skill_topic":"","ghost_state":"TAPPING|TYPING|DRAWING|IDLE","requires_permission":false,"reason":"1 short line"}""")
        }

        lastError = ""
        val rawText = callProvider(config, prompt, screenshotBase64 = screenshotBase64, trackAsActive = true)
            ?: return AgentStep(
                action = "done",
                ghostState = GhostState.IDLE,
                reason = lastError.ifBlank { "API error — check key & internet" }
            )

        val json = runCatching { extractJsonObject(rawText) }.getOrElse {
            return AgentStep(action = "reply", ghostState = GhostState.IDLE, text = rawText.trim().take(160), reason = "Reply")
        }
        return AgentStep(
            action = json.optString("action", "done").lowercase(),
            x = json.optDouble("x", 0.0).toFloat(),
            y = json.optDouble("y", 0.0).toFloat(),
            x2 = json.optDouble("x2", 0.0).toFloat(),
            y2 = json.optDouble("y2", 0.0).toFloat(),
            text = json.optString("text", ""),
            appPackage = json.optString("app_package", ""),
            targetLabel = json.optString("target_label", ""),
            planSummary = json.optString("plan_summary", ""),
            skillTopic = json.optString("skill_topic", ""),
            ghostState = GhostState.fromString(json.optString("ghost_state", "TAPPING")),
            requiresPermission = json.optBoolean("requires_permission", false),
            reason = json.optString("reason", ""),
            planSteps = buildList {
                val arr = json.optJSONArray("plan_steps")
                if (arr != null) for (i in 0 until arr.length()) arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }.take(8)
        )
    }

    fun learnSkillInBackground(config: AgentConfig, topic: String, appsIndex: String): SkillCartridge? {
        val prompt = buildString {
            appendLine("Create a compact Android UI Skill Cartridge (max 1200 chars) for an AI phone agent.")
            appendLine("TOPIC: $topic")
            appendLine("INSTALLED_APPS: ${appsIndex.take(1000)}")
            appendLine("Return ONLY valid JSON:")
            appendLine("""{"skill_id":"short_snake_id","app_pkg":"package.or.empty","title":"Short Skill Title","steps_compact":"1. Open app -> 2. Tap X -> 3. Apply Y -> 4. Export"}""")
        }
        val raw = callProvider(config, prompt, trackAsActive = false) ?: return null
        val json = runCatching { extractJsonObject(raw) }.getOrNull() ?: return null
        val title = json.optString("title", topic).ifBlank { topic }
        val id = json.optString("skill_id", topic.lowercase().replace(Regex("[^a-z0-9]+"), "_")).ifBlank { "skill_${System.currentTimeMillis()}" }
        val steps = json.optString("steps_compact", "")
        if (steps.isBlank()) return null
        return SkillCartridge(id, json.optString("app_pkg", ""), title, steps)
    }

    private fun callProvider(
        config: AgentConfig,
        prompt: String,
        screenshotBase64: String? = null,
        trackAsActive: Boolean = true
    ): String? {
        runCatching { onApiCall?.invoke() }
        return when (config.provider) {
            AiProvider.GEMINI -> callGemini(config, prompt, screenshotBase64, trackAsActive)
            AiProvider.CLAUDE -> callClaude(config, prompt, trackAsActive)
            else -> callOpenAiCompat(config, prompt, screenshotBase64, trackAsActive)
        }
    }

    private fun extractJsonObject(rawText: String): JSONObject {
        val cleaned = rawText
            .replace(Regex("^```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("```$"), "")
            .trim()
        val startIdx = cleaned.indexOf('{')
        val endIdx = cleaned.lastIndexOf('}')
        val jsonSlice = if (startIdx >= 0 && endIdx > startIdx) cleaned.substring(startIdx, endIdx + 1) else cleaned
        return JSONObject(jsonSlice)
    }

    private fun callGemini(cfg: AgentConfig, prompt: String, screenshotBase64: String?, trackAsActive: Boolean): String? {
        val base = cfg.baseUrl.trimEnd('/')
        val partsArr = JSONArray().put(JSONObject().put("text", prompt))
        if (!screenshotBase64.isNullOrBlank()) {
            partsArr.put(JSONObject().put("inline_data", JSONObject().apply {
                put("mime_type", "image/jpeg")
                put("data", screenshotBase64)
            }))
        }
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", partsArr)))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.15)
                put("responseMimeType", "application/json")
            })
        }.toString()
        val candidates = listOf(lastWorkingGeminiModel, cfg.model, "gemini-3.5-flash-lite", "gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.0-flash").filter { it.isNotBlank() }.distinct()
        for (modelName in candidates) {
            val url = URL("$base/models/$modelName:generateContent?key=${cfg.apiKey}")
            val body = postJson(url, payload, emptyMap(), trackAsActive)
            if (body != null) {
                lastWorkingGeminiModel = modelName
                return runCatching {
                    JSONObject(body).getJSONArray("candidates")
                        .getJSONObject(0).getJSONObject("content")
                        .getJSONArray("parts").getJSONObject(0).getString("text")
                }.getOrNull()
            }
            // Retry next free model only on 404 (not found) or 429 (rate limit)
            if (lastError.startsWith("API 400") || lastError.startsWith("API 401") || lastError.startsWith("API 403")) break
        }
        return null
    }

    private fun callOpenAiCompat(cfg: AgentConfig, prompt: String, screenshotBase64: String?, trackAsActive: Boolean): String? {
        val base = cfg.baseUrl.trimEnd('/')
        val url = URL("$base/chat/completions")
        val msgContent: Any = if (!screenshotBase64.isNullOrBlank()) {
            JSONArray().apply {
                put(JSONObject().put("type", "text").put("text", prompt))
                put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$screenshotBase64")))
            }
        } else {
            prompt
        }
        val payload = JSONObject().apply {
            put("model", cfg.model)
            put("temperature", 0.15)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", msgContent)
            }))
        }
        val headers = mutableMapOf<String, String>()
        if (cfg.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${cfg.apiKey}"
        if (cfg.provider == AiProvider.OPENROUTER) headers["HTTP-Referer"] = "https://github.com/praduman-supanekar/GhostTap"
        val body = postJson(url, payload.toString(), headers, trackAsActive) ?: return null
        return JSONObject(body).getJSONArray("choices")
            .getJSONObject(0).getJSONObject("message").getString("content")
    }

    private fun callClaude(cfg: AgentConfig, prompt: String, trackAsActive: Boolean): String? {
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
        val body = postJson(url, payload.toString(), headers, trackAsActive) ?: return null
        return JSONObject(body).getJSONArray("content").getJSONObject(0).getString("text")
    }

    private fun postJson(url: URL, jsonBody: String, headers: Map<String, String>, trackAsActive: Boolean): String? {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            connectTimeout = 6000
            readTimeout = 9000
            doOutput = true
        }
        if (trackAsActive) activeConn = conn
        return try {
            OutputStreamWriter(conn.outputStream).use { it.write(jsonBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code in 200..299) {
                text
            } else {
                val msg = runCatching {
                    JSONObject(text).optJSONObject("error")?.optString("message", "").orEmpty()
                }.getOrDefault("").ifBlank { text.take(80) }
                lastError = when (code) {
                    400, 401, 403 -> "API $code: Invalid API key (${msg.take(45)})"
                    404 -> "API 404: Model not found"
                    429 -> "API 429: Rate limit — wait 30s"
                    else -> "API $code: ${msg.take(60)}"
                }
                null
            }
        } catch (e: Exception) {
            lastError = "Net error: ${e.javaClass.simpleName}"
            null
        } finally {
            if (trackAsActive && activeConn === conn) activeConn = null
            runCatching { conn.disconnect() }
        }
    }
}
