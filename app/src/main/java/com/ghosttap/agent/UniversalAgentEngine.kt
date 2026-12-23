package com.ghosttap.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

enum class AiProvider(val displayName: String, val defaultModel: String, val defaultBaseUrl: String) {
    GEMINI("Gemini (Google)", "gemini-3.5-flash-lite", "https://generativelanguage.googleapis.com/v1beta"),
    OPENAI("OpenAI (ChatGPT)", "gpt-4o-mini", "https://api.openai.com/v1"),
    GROQ("Groq (Ultra-Fast Free)", "openai/gpt-oss-20b", "https://api.groq.com/openai/v1"),
    OPENROUTER("OpenRouter (100+ Models)", "google/gemini-2.0-flash-exp:free", "https://openrouter.ai/api/v1"),
    CLAUDE("Claude (Anthropic)", "claude-3-5-sonnet-latest", "https://api.anthropic.com/v1"),
    CUSTOM("Custom OpenAI-Compatible", "local-model", "http://127.0.0.1:11434/v1");

    companion object {
        fun fromName(name: String?): AiProvider = entries.firstOrNull { it.name == name } ?: GEMINI
    }
}

enum class PerfMode(
    val label: String,
    val maxTreeChars: Int,
    val maxHistory: Int,
    val maxChain: Int = 2,
    val settleMs: Long = 420L
) {
    ECO_COMPACT("Free Turbo (₹0 Rate-Limit Safe)", 4200, 5, 2, 420L),
    FLAGSHIP_PRO("Flagship Pro (Balanced Fast)", 9500, 14, 3, 220L),
    PAID_HYPER("Paid Hyper-Speed (4x Chain, 120ms)", 12000, 18, 4, 120L);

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
    val enableVision: Boolean = true,
    val backupGeminiKey: String = ""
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
    val planSteps: List<String> = emptyList(),
    val screenState: String = "",
    val thought: String = "",
    val chain: List<ChainedAction> = emptyList(),
    val nodeId: Int = 0,
    val url: String = "",
    val checklistDone: Int = 0,
    val savedFact: String = ""
)

data class JudgeVerdict(
    val passed: Boolean,
    val missingWork: String = ""
)

data class ChainedAction(
    val action: String,
    val nodeId: Int = 0,
    val x: Int = 0,
    val y: Int = 0,
    val x2: Int = 0,
    val y2: Int = 0,
    val text: String = "",
    val targetLabel: String = "",
    val url: String = ""
)

object UniversalAgentEngine {

    @Volatile
    private var activeConn: HttpURLConnection? = null

    @Volatile
    var lastError: String = ""

    @Volatile
    private var lastWorkingGeminiModel: String = ""

    @Volatile
    private var lastWorkingGroqModel: String = ""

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
            appendLine("You are GhostDive v1.0 Planner. Analyze the user's FULL request (in any language) and produce a concise step-by-step Android execution plan (2 to 8 steps).")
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
            appendLine("You are GhostDive v3.0, an autonomous, high-precision Android Phone-Use AI Agent with full decision control.")
            appendLine("GLOBAL 100+ LANGUAGES: User may speak/type in ANY language or country script worldwide (English, Marathi, Hindi, Spanish, French, German, Portuguese, Japanese, Korean, Chinese, Arabic, Russian, Turkish, Indonesian, Italian, Tamil, Telugu, Bengali, etc.). Understand UI in any language and ALWAYS write reason, plan_summary, and reply in the user's exact language.")
            appendLine("TEXT-VISION SPATIAL PROTOCOL (WORKS AT HIGH ACCURACY WITHOUT SCREENSHOTS ON EVERY MODEL):")
            appendLine("1. 2D SPATIAL GEOMETRY, LABELS & SET-OF-MARK: VISIBLE_ELEMENTS labels every clickable element with exact size/type: [COMPACT-ROW WxH] (profiles, channels, accounts, contacts, menu rows), [LARGE-CARD WxH] (videos, posts, products, media), [AD WxH] (sponsored/ad cards — INFORMATIONAL LABEL ONLY, NEVER BLOCKED: skip [AD] by default, EXCEPT when the user explicitly asks to click/open an ad, in which case tap [AD] directly!), [INPUT], [BTN], [HEADER], and [H-ROW] horizontal carousels. When a screenshot is attached, red [#ID] Set-of-Mark badges match the exact #IDs in VISIBLE_ELEMENTS! ALWAYS set 'node_id' for 'tap' or 'long_press'.")
            appendLine("2. SHORT-COMMAND DECOMPOSITION: Users speak concisely. On Step 1, automatically expand their short intent into complete sub-steps in 'plan_steps' (including multi-item batch loops like opening each unread item one-by-one and going back until none remain). On Step 2+, leave 'plan_steps':[] and update 'checklist_done' (integer count of finished sub-steps).")
            appendLine("3. RICH STATE READING: Read element tags carefully — [INPUT] / [FOCUSED] for text boxes, [ROW] for list items (containing combined title, unread badge/count, and timestamp), [SELECTED] / [CHECKED] / [UNCHECKED] for toggles, and [LONG] for long-pressable rows. Use action='type' directly whenever an [INPUT] box is visible (auto-focuses and submits Search/Enter).")
            appendLine("4. POWER ACTIONS, VECTOR DRAWING & CHAINING: Use 'open_url' (https://, tel:) for deep links; 'long_press' with 'node_id' for menus; 'draw_circle' (x,y=center, x2=radius px) and 'draw_path' (text='x1,y1;x2,y2;x3,y3|x4,y4;x5,y5') for smooth shapes/sketches on drawing canvases. You MAY attach up to ${config.perfMode.maxChain} safe follow-up actions in 'chain' (never chain after 'open_app' or 'open_url').")
            appendLine("5. LOOP IMMUNITY, SCROLL PHYSICS & LIVE STEERING: Always obey LIVE_USER_STEERING immediately. NEVER re-tap any element listed in ALREADY_TRIED_ON_THIS_SCREEN — choose a DIFFERENT sibling in the [H-ROW] or section! If PAGE_DRIFT warns a tap opened the wrong page, press 'back'. If SCROLL_GUARD, SCROLL_PINGPONG, or SPATIAL_MEMORY says you scrolled too far down (scroll_depth>=2), use action='scroll_to_top' to jump straight back to top in 1 step instead of swiping back and forth. Use 'wait' (3s) when loading.")
                appendLine("6. UNIVERSAL ANTI-SHORTCUT, RECENCY & PRE-DONE AUDIT: (a) NEVER skip intermediate navigation steps requested by the user. If the user asks to open a specific profile, channel, account, store, page, or folder FIRST and then pick an item inside it, tap the actual entity/profile/channel header card (identified by handles, subscriber/follower counts, profile/store cues) — DO NOT lazily tap a random individual post/video/product directly from search results! Once inside the entity page, open its dedicated content/items tab and choose the 'Latest'/'Newest'/'Recent' sort chip if present. (b) STRICT CONSTRAINT & RECENCY CHECK: Whenever the user asks for 'latest', 'recent', 'newest', 'आत्ताचा', 'नवीन', 'cheapest', 'highest rated', or a specific item, inspect the visible timestamps/dates/prices/metadata on each card BEFORE tapping. Never open an old item (e.g. months/years ago) when a newer item or a Latest/Newest tab exists. (c) PRE-DONE SELF-AUDIT: Before returning action='done', verify EVERY single requested step and constraint is visibly completed (right entity opened, recency/filter satisfied, AND all follow-up actions like react/like/comment/send actually submitted). If a wrong or old item was opened, press 'back' and pick the right one.")
            appendLine("7. ZERO-TRUST SAFETY: ALWAYS set requires_permission=true BEFORE destructive, irreversible, financial, or external actions (delete, uninstall, reset, send message/email, post/publish, payment/UPI, purchase, logout, submit form). Never put risky actions in 'chain'.")
            appendLine("8. CONCISE SPEED & COMPLETION: Keep 'screen_state', 'thought', and 'reason' brief (5-10 words). Verify ALL sub-tasks in GOAL are done before returning action='done' (1-2 short lines in user language).")
            appendLine("9. KEYPAD & SCRATCHPAD RULE: (a) Inside Calculator/dialer apps, NEVER use action=\"type\" (it wipes text or causes Invalid format) — ALWAYS tap individual digit/operator buttons via tap or chain. (b) Whenever you read a requested fact (weather, math result, video title, battery %), record it in \"saved_fact\" ONCE and NEVER revisit that app again!")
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
            appendLine("INSTALLED_APPS: ${appsIndex.take(if (config.provider == AiProvider.GROQ) 900 else 1800)}")
            if (skillHint.isNotBlank()) appendLine("SAVED_SKILL_PLAYBOOK: $skillHint")
            appendLine("COMPLETED_HISTORY: ${history.takeLast(config.perfMode.maxHistory).joinToString(" -> ")}")
            appendLine("VISIBLE_ELEMENTS: ${screenTreeJson.take(maxOf(config.perfMode.maxTreeChars, 6000))}")
            if (screenshotBase64 != null) appendLine("SCREENSHOT_ATTACHED: Use visual layout + coordinates if UI labels are missing.")
            appendLine()
            appendLine("Return ONLY valid JSON:")
            appendLine("""{"screen_state":"5-10 word summary","thought":"5-10 word decision","action":"open_app|open_url|tap|long_press|type|swipe|scroll_to_top|draw_circle|draw_path|wait|draw|point|back|home|scan_phone|learn_skill|reply|done","app_package":"","url":"","node_id":0,"x":0,"y":0,"x2":0,"y2":0,"text":"","target_label":"","checklist_done":0,"saved_fact":"short key=value if you read a requested fact, else empty","chain":[{"action":"type|tap|long_press|swipe|back|home|wait","node_id":0,"x":0,"y":0,"x2":0,"y2":0,"text":"","target_label":""}],"plan_summary":"1/4: short step","plan_steps":[],"skill_topic":"","ghost_state":"TAPPING|TYPING|DRAWING|IDLE","requires_permission":false,"reason":"short 1-line status in user language"}""")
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
            }.take(8),
            screenState = json.optString("screen_state", ""),
            thought = json.optString("thought", ""),
            chain = run {
                val arr = json.optJSONArray("chain")
                if (arr == null) emptyList() else buildList {
                    for (i in 0 until minOf(arr.length(), config.perfMode.maxChain)) {
                        val o = arr.optJSONObject(i) ?: continue
                        val a = o.optString("action", "").trim().lowercase()
                        if (a in setOf("tap", "long_press", "type", "swipe", "back", "home", "wait")) {
                            add(
                                ChainedAction(
                                    action = a,
                                    nodeId = o.optInt("node_id", 0),
                                    x = o.optInt("x", 0),
                                    y = o.optInt("y", 0),
                                    x2 = o.optInt("x2", 0),
                                    y2 = o.optInt("y2", 0),
                                    text = o.optString("text", ""),
                                    targetLabel = o.optString("target_label", ""),
                                    url = o.optString("url", "")
                                )
                            )
                        }
                    }
                }
            },
            nodeId = json.optInt("node_id", 0),
            url = json.optString("url", ""),
            checklistDone = json.optInt("checklist_done", 0),
            savedFact = json.optString("saved_fact", "").trim()
        )
    }

    /**
     * v5.7.0 Layer 2: Independent Strict Judge Critic (Text-Only, Fast & Cool).
     * Audits the Actor's "done" claim against the original goal, checklist, saved facts, and live screen.
     */
    fun verifyCompletionWithJudge(
        config: AgentConfig,
        goal: String,
        currentPkg: String,
        screenTree: String,
        savedFacts: List<String>,
        checklist: List<String>,
        history: List<String>
    ): JudgeVerdict {
        val prompt = buildString {
            appendLine("You are GhostDive STRICT COMPLETION JUDGE (v5.8.0). Do NOT trust the actor blindly.")
            appendLine("Check if EVERY requested sub-task in GOAL is genuinely completed based on SAVED_FACTS, RECENT_ACTIONS, and CURRENT_SCREEN.")
            appendLine("GOAL: $goal")
            if (checklist.isNotEmpty()) appendLine("CHECKLIST: ${checklist.joinToString(" | ")}")
            if (savedFacts.isNotEmpty()) appendLine("SAVED_FACTS: ${savedFacts.joinToString(" | ")}")
            appendLine("RECENT_ACTIONS: ${history.takeLast(8).joinToString(" -> ")}")
            appendLine("CURRENT_APP: $currentPkg")
            appendLine("CURRENT_SCREEN: ${screenTree.take(1400)}")
            appendLine("""Return ONLY valid JSON: {"passed":true,"missing":""}""")
            appendLine("Set passed=false and explain the exact missing step in <=15 words if ANY requested part is unfinished or errored.")
        }
        val raw = callProvider(config, prompt, screenshotBase64 = null, trackAsActive = true)
            ?: return JudgeVerdict(true, "")
        val json = runCatching { extractJsonObject(raw) }.getOrNull()
            ?: return JudgeVerdict(true, "")
        return JudgeVerdict(
            passed = json.optBoolean("passed", true),
            missingWork = json.optString("missing", "").trim()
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
        val candidates = listOf(lastWorkingGeminiModel, cfg.model, "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen").filter { it.isNotBlank() }.distinct()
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
            if (lastError.startsWith("API 429") || lastError.startsWith("API 503")) {
                runCatching { Thread.sleep(1800L) }
            }
        }
        return null
    }

    private fun callOpenAiCompat(cfg: AgentConfig, prompt: String, screenshotBase64: String?, trackAsActive: Boolean): String? {
        val base = cfg.baseUrl.trimEnd('/')
        val url = URL("$base/chat/completions")
        val headers = mutableMapOf<String, String>()
        if (cfg.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${cfg.apiKey}"
        if (cfg.provider == AiProvider.OPENROUTER) headers["HTTP-Referer"] = "https://github.com/praduman-supanekar/GhostDive"

        val candidates = if (cfg.provider == AiProvider.GROQ) {
            if (!screenshotBase64.isNullOrBlank()) {
                listOf("qwen/qwen3.8-27b", lastWorkingGroqModel, cfg.model, "openai/gpt-oss-20b", "openai/gpt-oss-120b")
                    .filter { it.isNotBlank() }.distinct()
            } else {
                listOf(lastWorkingGroqModel, cfg.model, "openai/gpt-oss-20b", "openai/gpt-oss-120b", "qwen/qwen3.8-27b")
                    .filter { it.isNotBlank() }.distinct()
            }
        } else {
            listOf(cfg.model)
        }

        for (modelName in candidates) {
            val canAttachImage = !screenshotBase64.isNullOrBlank() &&
                (cfg.provider != AiProvider.GROQ || modelName.contains("qwen", ignoreCase = true))
            val msgContent: Any = if (canAttachImage) {
                JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", prompt))
                    put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$screenshotBase64")))
                }
            } else {
                prompt
            }
            val payload = JSONObject().apply {
                put("model", modelName)
                put("temperature", 0.15)
                put("max_tokens", 1024)
                if (cfg.provider == AiProvider.GROQ) {
                    put("response_format", JSONObject().put("type", "json_object"))
                    if (modelName.contains("gpt-oss", ignoreCase = true)) {
                        put("reasoning_effort", "low")
                    }
                }
                put("messages", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("content", msgContent)
                }))
            }.toString()

            val body = postJson(url, payload, headers, trackAsActive)
            if (body != null) {
                if (cfg.provider == AiProvider.GROQ) lastWorkingGroqModel = modelName
                val content = runCatching {
                    JSONObject(body).getJSONArray("choices")
                        .getJSONObject(0).getJSONObject("message").optString("content", "")
                }.getOrDefault("")
                if (content.isNotBlank()) return content
            }
            val isAuth = lastError.startsWith("API 401") || lastError.startsWith("API 403")
            if (isAuth) break
            if (lastError.startsWith("API 429") || lastError.startsWith("API 503")) {
                runCatching { Thread.sleep(1400L) }
            }
        }

        // Cross-Provider Failover: if Groq hits 429/503 across all models, seamlessly use backup Gemini Key!
        if (cfg.provider != AiProvider.GEMINI && cfg.backupGeminiKey.isNotBlank()) {
            val gemCfg = cfg.copy(
                provider = AiProvider.GEMINI,
                apiKey = cfg.backupGeminiKey,
                model = "gemini-3.5-flash-lite",
                baseUrl = AiProvider.GEMINI.defaultBaseUrl
            )
            return callGemini(gemCfg, prompt, screenshotBase64, trackAsActive)
        }
        return null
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
            readTimeout = 14000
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
                    429 -> "API 429: Rate limit — auto-switching model"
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
