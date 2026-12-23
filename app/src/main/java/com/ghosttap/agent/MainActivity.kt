package com.ghosttap.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.ghosttap.agent.UiKit.dp

class MainActivity : AppCompatActivity() {

    private lateinit var memoryDb: SkillMemoryDb
    private lateinit var previewMascot: GhostMascotView
    private lateinit var stateBadge: TextView
    private lateinit var livePill: TextView
    private lateinit var overlayActionBtn: TextView
    private lateinit var accessActionBtn: TextView
    private lateinit var micActionBtn: TextView
    private lateinit var memoryStatsText: TextView
    private lateinit var scanBtn: TextView

    private lateinit var tabGhostBtn: TextView
    private lateinit var tabMeshBtn: TextView
    private lateinit var tabBrainBtn: TextView
    private lateinit var tabHistoryBtn: TextView
    private lateinit var tabGhostContainer: LinearLayout
    private lateinit var tabMeshContainer: LinearLayout
    private lateinit var tabBrainContainer: LinearLayout
    private lateinit var tabHistoryContainer: LinearLayout
    private lateinit var historyListWrap: LinearLayout
    private lateinit var historyTodayPill: TextView
    private lateinit var historyWeekPill: TextView
    private var historyOnlyToday: Boolean = true

    private val stateChips = mutableListOf<Pair<GhostState, TextView>>()
    private val styleChips = mutableListOf<Pair<CursorStyle, TextView>>()
    private val speedChips = mutableListOf<Pair<CursorSpeed, TextView>>()
    private val providerChips = mutableListOf<Pair<AiProvider, TextView>>()
    private val perfCards = mutableListOf<Pair<PerfMode, LinearLayout>>()

    private var selectedProvider: AiProvider = AiProvider.GEMINI
    private var selectedPerf: PerfMode = PerfMode.FLAGSHIP_PRO
    private var selectedStyle: CursorStyle = CursorStyle.GHOST_ARROW
    private var selectedSpeed: CursorSpeed = CursorSpeed.BALANCED
    private var currentPreviewIdx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        memoryDb = SkillMemoryDb(this)
        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        selectedProvider = AiProvider.fromName(prefs.getString("ai_provider", AiProvider.GEMINI.name))
        selectedPerf = PerfMode.fromName(prefs.getString("ai_perf_mode", PerfMode.FLAGSHIP_PRO.name))
        selectedStyle = CursorStyle.fromName(prefs.getString("cursor_style", CursorStyle.GHOST_ARROW.name))
        selectedSpeed = CursorSpeed.fromName(prefs.getString("cursor_speed", CursorSpeed.BALANCED.name))

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.BG_VOID)
        }

        // ── Top Brand Header ───────────────────────────────────────────────
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(12))
        }
        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brandName = TextView(this).apply {
            text = "GhostDive"
            textSize = 23f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.02f
        }
        val verTag = UiKit.badge(this, "v4.1", UiKit.CYAN, 0x2038BDF8).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
        }
        titleLine.addView(brandName)
        titleLine.addView(verTag)
        brandCol.addView(titleLine)
        brandCol.addView(TextView(this).apply {
            text = "AI Cursor & Phone Agent • Any Model"
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, dp(2), 0, 0)
        })
        livePill = UiKit.badge(this, "SETUP", UiKit.AMBER, 0x22F59E0B)
        headerRow.addView(brandCol)
        headerRow.addView(livePill)
        outer.addView(headerRow)

        // ── Sleek 2-Tab Segmented Switcher ─────────────────────────────────
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.cardBg(this@MainActivity, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_SUBTLE, radiusDp = 16)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(18)
                rightMargin = dp(18)
                bottomMargin = dp(10)
            }
        }
        fun makeNavTab(label: String, idx: Int): TextView = TextView(this).apply {
            text = label
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(10), dp(6), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { switchTab(idx) }
        }
        tabGhostBtn = makeNavTab("Ghost", 0)
        tabMeshBtn = makeNavTab("Mesh", 1)
        tabBrainBtn = makeNavTab("Brain", 2)
        tabHistoryBtn = makeNavTab("History", 3)
        tabBar.addView(tabGhostBtn)
        tabBar.addView(tabMeshBtn)
        tabBar.addView(tabBrainBtn)
        tabBar.addView(tabHistoryBtn)
        outer.addView(tabBar)

        // ── Scrollable Tab Content ─────────────────────────────────────────
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), dp(18))
        }

        // ==================== TAB 1: GHOST & CURSOR ========================
        tabGhostContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.heroCardBg(this@MainActivity)
            setPadding(dp(16), dp(18), dp(16), dp(16))
        }
        previewMascot = GhostMascotView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(106), dp(106)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                currentPreviewIdx = (currentPreviewIdx + 1) % GhostState.entries.size
                applyPreviewState(GhostState.entries[currentPreviewIdx])
            }
        }
        stateBadge = UiKit.badge(this, "● IDLE — Tap ghost", UiKit.CYAN, 0x1A38BDF8).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(12)
            }
        }
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        GhostState.entries.forEachIndexed { idx, st ->
            val chip = TextView(this).apply {
                text = st.label
                textSize = 11f
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    currentPreviewIdx = idx
                    applyPreviewState(st)
                }
            }
            stateChips.add(st to chip)
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        refreshStateChips(GhostState.IDLE)

        heroCard.addView(previewMascot)
        heroCard.addView(stateBadge)
        heroCard.addView(chipScroll)
        tabGhostContainer.addView(heroCard)

        // Cursor Style & Speed Card (Skydive-style)
        val cursorCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val cursorTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        cursorTop.addView(TextView(this).apply {
            text = "Laptop Mouse Cursor"
            textSize = 14f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        cursorTop.addView(TextView(this).apply {
            text = "Test Cursor ▶"
            textSize = 11.5f
            setTextColor(UiKit.BG_VOID)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.CYAN)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                saveCursorPrefs(prefs)
                val svc = GhostAccessibilityService.instance
                if (svc != null) {
                    svc.runCursorDemo()
                } else {
                    Toast.makeText(this@MainActivity, "Enable Accessibility first!", Toast.LENGTH_SHORT).show()
                }
            }
        })
        cursorCard.addView(cursorTop)

        val styleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        CursorStyle.entries.forEachIndexed { i, st ->
            val btn = TextView(this).apply {
                text = st.label
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i == 0) rightMargin = dp(8)
                }
                setOnClickListener {
                    selectedStyle = st
                    saveCursorPrefs(prefs)
                    refreshCursorChips()
                }
            }
            styleChips.add(st to btn)
            styleRow.addView(btn)
        }
        cursorCard.addView(styleRow)

        val speedRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        CursorSpeed.entries.forEachIndexed { i, sp ->
            val btn = TextView(this).apply {
                text = sp.label
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i < 2) rightMargin = dp(6)
                }
                setOnClickListener {
                    selectedSpeed = sp
                    saveCursorPrefs(prefs)
                    refreshCursorChips()
                }
            }
            speedChips.add(sp to btn)
            speedRow.addView(btn)
        }
        cursorCard.addView(speedRow)
        refreshCursorChips()
        tabGhostContainer.addView(cursorCard)

        // Quick Controls: Scan Phone + Hide Ghost
        val quickBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        scanBtn = TextView(this).apply {
            text = "Scan Phone Apps"
            textSize = 12.5f
            setTextColor(UiKit.CYAN)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_ACCENT, radiusDp = 14)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val msg = PhoneScanner.scanAndSave(this@MainActivity)
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                GhostAccessibilityService.instance?.showBubble(msg, 3200L)
                refreshStatus()
            }
        }
        val hideGhostBtn = TextView(this).apply {
            text = "Show / Hide Ghost"
            textSize = 12.5f
            setTextColor(UiKit.ROSE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(this@MainActivity, fill = 0x1AF43F5E, stroke = 0x55F43F5E, radiusDp = 14)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val svc = GhostAccessibilityService.instance
                if (svc != null && svc.isOverlayVisible()) {
                    svc.hideOverlay()
                    Toast.makeText(this@MainActivity, "Ghost hidden", Toast.LENGTH_SHORT).show()
                } else {
                    svc?.ensureOverlayAttached()
                    Toast.makeText(this@MainActivity, "Ghost restored", Toast.LENGTH_SHORT).show()
                }
            }
        }
        quickBar.addView(scanBtn)
        quickBar.addView(hideGhostBtn)
        tabGhostContainer.addView(quickBar)

        // v1.0 Watch-Me Skill Recorder + Hybrid Screenshot Vision Row
        val v10Bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val recordSkillBtn = TextView(this).apply {
            text = "Record Skill"
            textSize = 12.5f
            setTextColor(UiKit.AMBER)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(this@MainActivity, fill = 0x1AF59E0B, stroke = 0x66F59E0B, radiusDp = 14)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val svc = GhostAccessibilityService.instance
                if (svc != null) {
                    svc.startSkillRecording()
                    moveTaskToBack(true)
                } else {
                    Toast.makeText(this@MainActivity, "Enable Accessibility first!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        var visionEnabled = prefs.getBoolean("enable_vision", true)
        val visionToggleBtn = TextView(this).apply {
            text = if (visionEnabled) "Vision: ON" else "Vision: OFF"
            textSize = 12.5f
            setTextColor(if (visionEnabled) UiKit.EMERALD else UiKit.TEXT_SECONDARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(
                this@MainActivity,
                fill = if (visionEnabled) 0x1A10B981 else UiKit.BG_CARD,
                stroke = if (visionEnabled) 0x6610B981 else UiKit.BORDER_SUBTLE,
                radiusDp = 14
            )
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                visionEnabled = !visionEnabled
                prefs.edit().putBoolean("enable_vision", visionEnabled).apply()
                text = if (visionEnabled) "Vision: ON" else "Vision: OFF"
                setTextColor(if (visionEnabled) UiKit.EMERALD else UiKit.TEXT_SECONDARY)
                background = UiKit.solidPill(
                    this@MainActivity,
                    fill = if (visionEnabled) 0x1A10B981 else UiKit.BG_CARD,
                    stroke = if (visionEnabled) 0x6610B981 else UiKit.BORDER_SUBTLE,
                    radiusDp = 14
                )
            }
        }
        v10Bar.addView(recordSkillBtn)
        v10Bar.addView(visionToggleBtn)
        tabGhostContainer.addView(v10Bar)

        // Permissions Card
        val permCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(4), dp(16), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val (rowOverlay, btnOverlay) = buildPermissionRow(
            "Floating Ghost Overlay",
            "Shows Ghost & Mouse Cursor above apps"
        ) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        overlayActionBtn = btnOverlay
        val divider = View(this).apply {
            setBackgroundColor(UiKit.BORDER_SUBTLE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        val (rowAccess, btnAccess) = buildPermissionRow(
            "Accessibility Engine",
            "Safe UI reading & permission-gated taps"
        ) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        accessActionBtn = btnAccess
        val divider2 = View(this).apply {
            setBackgroundColor(UiKit.BORDER_SUBTLE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        val (rowMic, btnMic) = buildPermissionRow(
            "Microphone (Voice Input)",
            "Lets Ghost hear your voice commands"
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }
        micActionBtn = btnMic
        permCard.addView(rowOverlay)
        permCard.addView(divider)
        permCard.addView(rowAccess)
        permCard.addView(divider2)
        permCard.addView(rowMic)
        tabGhostContainer.addView(permCard)

        // ==================== TAB 2: AI BRAIN & SKILLS =====================
        tabBrainContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val aiCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val modelInput = UiKit.styledInput(this, "Model ID (e.g. gemini-3.8-flash)", mono = true).apply {
            setText(prefs.getString("ai_model", selectedProvider.defaultModel))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val baseUrlInput = UiKit.styledInput(this, "Custom API Base URL", mono = true).apply {
            setText(prefs.getString("ai_base_url", selectedProvider.defaultBaseUrl))
            visibility = if (selectedProvider == AiProvider.CUSTOM) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        aiCard.addView(TextView(this).apply {
            text = "AI Provider (BYOM)"
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(8))
        })
        val provScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val provRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        AiProvider.entries.forEach { prov ->
            val shortName = when (prov) {
                AiProvider.GEMINI -> "Gemini"
                AiProvider.OPENAI -> "ChatGPT"
                AiProvider.GROQ -> "Groq"
                AiProvider.OPENROUTER -> "OpenRouter"
                AiProvider.CLAUDE -> "Claude"
                AiProvider.CUSTOM -> "Custom"
            }
            val chip = TextView(this).apply {
                text = shortName
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(13), dp(8), dp(13), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
                setOnClickListener {
                    selectedProvider = prov
                    modelInput.setText(prov.defaultModel)
                    baseUrlInput.setText(prov.defaultBaseUrl)
                    if (prov == AiProvider.CUSTOM) baseUrlInput.visibility = View.VISIBLE
                    refreshProviderChips()
                }
            }
            providerChips.add(prov to chip)
            provRow.addView(chip)
        }
        provScroll.addView(provRow)
        refreshProviderChips()
        aiCard.addView(provScroll)

        // 1-Tap Gemini Free Model Presets
        val presetRow = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val presetInner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "gemini-3.8-flash" to "3.8 Flash (Best)",
            "gemini-4-hydrogen" to "4 Hydrogen",
            "gemini-3.5-flash-lite" to "3.5 Lite (Eco)"
        ).forEach { (modelId, label) ->
            presetInner.addView(TextView(this).apply {
                text = label
                textSize = 11f
                setTextColor(UiKit.CYAN)
                background = UiKit.solidPill(this@MainActivity, fill = 0x1838BDF8, stroke = 0x5538BDF8)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener {
                    selectedProvider = AiProvider.GEMINI
                    modelInput.setText(modelId)
                    baseUrlInput.setText(AiProvider.GEMINI.defaultBaseUrl)
                    refreshProviderChips()
                }
            })
        }
        presetRow.addView(presetInner)
        aiCard.addView(presetRow)

        aiCard.addView(modelInput)

        // API Key row
        val keyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        var keyVisible = false
        val keyInput = UiKit.styledInput(this, "Paste API key (stored locally)...", mono = true).apply {
            setText(prefs.getString("ai_api_key", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggleKeyBtn = TextView(this).apply {
            text = "Show"
            textSize = 12f
            setTextColor(UiKit.CYAN)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.BG_CARD_ALT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 12)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
            setOnClickListener {
                keyVisible = !keyVisible
                keyInput.inputType = if (keyVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                keyInput.setSelection(keyInput.text?.length ?: 0)
                text = if (keyVisible) "Hide" else "Show"
            }
        }
        keyRow.addView(keyInput)
        keyRow.addView(toggleKeyBtn)
        aiCard.addView(keyRow)

        // Perf Scaling
        val perfRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        PerfMode.entries.forEachIndexed { idx, mode ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx == 0) rightMargin = dp(8)
                }
                setOnClickListener {
                    selectedPerf = mode
                    refreshPerfCards()
                }
            }
            card.addView(TextView(this).apply {
                text = if (mode == PerfMode.ECO_COMPACT) "Eco Fast" else "Flagship Pro"
                textSize = 13f
                setTextColor(UiKit.TEXT_PRIMARY)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = if (mode == PerfMode.ECO_COMPACT) "Lite/free speed" else "Max multi-step accuracy"
                textSize = 10.5f
                setTextColor(UiKit.TEXT_SECONDARY)
            })
            perfCards.add(mode to card)
            perfRow.addView(card)
        }
        refreshPerfCards()
        aiCard.addView(perfRow)

        val advToggle = TextView(this).apply {
            text = "Custom API Endpoint ▾"
            textSize = 11.5f
            setTextColor(UiKit.TEXT_MUTED)
            setOnClickListener {
                val show = baseUrlInput.visibility != View.VISIBLE
                baseUrlInput.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "Hide API Endpoint ▴" else "Custom API Endpoint ▾"
            }
        }
        aiCard.addView(advToggle)
        aiCard.addView(baseUrlInput)
        tabBrainContainer.addView(aiCard)

        // Custom Instructions Card (Skydive-style Personal Defaults)
        val customCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        customCard.addView(TextView(this).apply {
            text = "Custom Instructions (Your Personal Rules)"
            textSize = 14f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })
        val customInstrInput = UiKit.styledInput(this, "e.g. Always reply in Marathi. Use Chrome for web.").apply {
            setText(prefs.getString("custom_instructions", ""))
            minLines = 2
            maxLines = 4
        }
        customCard.addView(customInstrInput)
        tabBrainContainer.addView(customCard)

        // Dual-Engine Gemini Voice & Natural Speaker Card
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        voiceCard.addView(TextView(this).apply {
            text = "Gemini Voice Ears & Natural Speaker (v4.1)"
            textSize = 14f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        })
        val voiceKeyInput = UiKit.styledInput(this, "Optional Gemini Voice Key (blank = uses main key)").apply {
            setText(prefs.getString("gemini_voice_key", ""))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        voiceCard.addView(voiceKeyInput)
        val toggleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var gemAudioOn = prefs.getBoolean("use_gemini_audio", true)
        var spkOn = prefs.getBoolean("enable_voice_reply", false)
        val gemAudioBtn = TextView(this).apply {
            text = if (gemAudioOn) "Gemini Audio: ON" else "Gemini Audio: OFF"
            textSize = 11.5f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (gemAudioOn) UiKit.EMERALD else UiKit.TEXT_SECONDARY)
            background = UiKit.solidPill(this@MainActivity, fill = if (gemAudioOn) 0x2210B981 else UiKit.BG_INPUT, stroke = if (gemAudioOn) 0x6610B981 else UiKit.BORDER_SUBTLE, radiusDp = 12)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
            setOnClickListener {
                gemAudioOn = !gemAudioOn
                prefs.edit().putBoolean("use_gemini_audio", gemAudioOn).apply()
                text = if (gemAudioOn) "Gemini Audio: ON" else "Gemini Audio: OFF"
                setTextColor(if (gemAudioOn) UiKit.EMERALD else UiKit.TEXT_SECONDARY)
                background = UiKit.solidPill(this@MainActivity, fill = if (gemAudioOn) 0x2210B981 else UiKit.BG_INPUT, stroke = if (gemAudioOn) 0x6610B981 else UiKit.BORDER_SUBTLE, radiusDp = 12)
            }
        }
        val spkBtn = TextView(this).apply {
            text = if (spkOn) "Google Voice: ON" else "Google Voice: OFF"
            textSize = 11.5f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (spkOn) UiKit.CYAN else UiKit.TEXT_SECONDARY)
            background = UiKit.solidPill(this@MainActivity, fill = if (spkOn) 0x2238BDF8 else UiKit.BG_INPUT, stroke = if (spkOn) 0x6638BDF8 else UiKit.BORDER_SUBTLE, radiusDp = 12)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                spkOn = !spkOn
                prefs.edit().putBoolean("enable_voice_reply", spkOn).apply()
                text = if (spkOn) "Google Voice: ON" else "Google Voice: OFF"
                setTextColor(if (spkOn) UiKit.CYAN else UiKit.TEXT_SECONDARY)
                background = UiKit.solidPill(this@MainActivity, fill = if (spkOn) 0x2238BDF8 else UiKit.BG_INPUT, stroke = if (spkOn) 0x6638BDF8 else UiKit.BORDER_SUBTLE, radiusDp = 12)
            }
        }
        toggleRow.addView(gemAudioBtn)
        toggleRow.addView(spkBtn)
        voiceCard.addView(toggleRow)
        tabBrainContainer.addView(voiceCard)

        // Memory & Background Skill Learner Card
        val memCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        memCard.addView(TextView(this).apply {
            text = "Skill Cartridge Memory (SQLite)"
            textSize = 14f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        memoryStatsText = TextView(this).apply {
            text = "Scanned Apps: 0 • Saved Skills: 0"
            textSize = 12f
            setTextColor(UiKit.CYAN)
            setPadding(0, dp(4), 0, dp(10))
        }
        memCard.addView(memoryStatsText)

        val skillRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val skillInput = UiKit.styledInput(this, "Learn skill (e.g. VN video edit)...").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val learnBtn = TextView(this).apply {
            text = "Learn"
            textSize = 12.5f
            setTextColor(UiKit.BG_VOID)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.EMERALD, radiusDp = 12)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
            setOnClickListener {
                val topic = skillInput.text.toString().trim()
                if (topic.isNotEmpty()) {
                    GhostAccessibilityService.instance?.triggerBackgroundSkillLearn(topic)
                        ?: Toast.makeText(this@MainActivity, "Enable Accessibility first!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        skillRow.addView(skillInput)
        skillRow.addView(learnBtn)
        memCard.addView(skillRow)

        val shareRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        val expBtn = TextView(this).apply {
            text = "Export Skills"
            textSize = 11.5f; gravity = Gravity.CENTER; setTextColor(UiKit.TEXT_PRIMARY)
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 10)
            setPadding(dp(8), dp(9), dp(8), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("GhostDive Skills", memoryDb.exportSkillsJson()))
                Toast.makeText(this@MainActivity, "Copied ${memoryDb.getSkillCount()} skills JSON!", Toast.LENGTH_SHORT).show()
            }
        }
        val impBtn = TextView(this).apply {
            text = "Import JSON"
            textSize = 11.5f; gravity = Gravity.CENTER; setTextColor(UiKit.TEXT_PRIMARY)
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 10)
            setPadding(dp(8), dp(9), dp(8), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                val n = runCatching { memoryDb.importSkillsJson(clip) }.getOrDefault(-1)
                if (n > 0) { refreshStatus(); Toast.makeText(this@MainActivity, "Imported $n skills!", Toast.LENGTH_SHORT).show() }
                else Toast.makeText(this@MainActivity, "Copy a valid GhostDive skills JSON first!", Toast.LENGTH_SHORT).show()
            }
        }
        val logBtn = TextView(this).apply {
            text = "Activity Log"
            textSize = 11.5f; gravity = Gravity.CENTER; setTextColor(UiKit.CYAN)
            background = UiKit.solidPill(this@MainActivity, fill = 0x2238BDF8, stroke = 0x6638BDF8, radiusDp = 10)
            setPadding(dp(8), dp(9), dp(8), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val logs = memoryDb.getRecentLogs(15)
                val body = if (logs.isEmpty()) "No tasks run yet." else logs.joinToString("\n• ", prefix = "• ")
                android.app.AlertDialog.Builder(this@MainActivity).setTitle("GhostDive Activity Log").setMessage(body).setPositiveButton("OK", null).show()
            }
        }
        shareRow.addView(expBtn); shareRow.addView(impBtn); shareRow.addView(logBtn)
        memCard.addView(shareRow)
        tabBrainContainer.addView(memCard)

        contentHost.addView(tabGhostContainer)
        contentHost.addView(tabBrainContainer)
        tabMeshContainer = buildMeshTab(prefs)
        tabHistoryContainer = buildHistoryTab()
        contentHost.addView(tabMeshContainer)
        contentHost.addView(tabHistoryContainer)
        scroll.addView(contentHost)
        outer.addView(scroll)

        // ── Sticky Bottom CTA Bar ──────────────────────────────────────────
        val bottomWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(14))
        }
        val saveBtn = TextView(this).apply {
            text = "Save & Summon Floating Ghost"
            textSize = 14.5f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.gradientPill(this@MainActivity)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                prefs.edit()
                    .putString("ai_provider", selectedProvider.name)
                    .putString("ai_model", modelInput.text.toString().trim().ifEmpty { selectedProvider.defaultModel })
                    .putString("ai_base_url", baseUrlInput.text.toString().trim().ifEmpty { selectedProvider.defaultBaseUrl })
                    .putString("ai_perf_mode", selectedPerf.name)
                    .putString("ai_api_key", keyInput.text.toString().trim())
                    .putString("custom_instructions", customInstrInput.text.toString().trim())
                    .putString("gemini_voice_key", voiceKeyInput.text.toString().trim())
                    .putString("cursor_style", selectedStyle.name)
                    .putString("cursor_speed", selectedSpeed.name)
                    .apply()
                GhostAccessibilityService.instance?.ensureOverlayAttached()
                Toast.makeText(this@MainActivity, "GhostDive v2.5 Ready!", Toast.LENGTH_SHORT).show()
                refreshStatus()
            }
        }
        bottomWrap.addView(saveBtn)
        outer.addView(bottomWrap)

        switchTab(0)
        setContentView(outer)
    }

    private fun switchTab(idx: Int) {
        tabGhostContainer.visibility = if (idx == 0) View.VISIBLE else View.GONE
        tabMeshContainer.visibility = if (idx == 1) View.VISIBLE else View.GONE
        tabBrainContainer.visibility = if (idx == 2) View.VISIBLE else View.GONE
        tabHistoryContainer.visibility = if (idx == 3) View.VISIBLE else View.GONE

        val tabs = listOf(tabGhostBtn, tabMeshBtn, tabBrainBtn, tabHistoryBtn)
        tabs.forEachIndexed { i, btn ->
            val active = i == idx
            btn.setTextColor(if (active) UiKit.BG_VOID else UiKit.TEXT_SECONDARY)
            btn.background = if (active) UiKit.primaryWhitePill(this, radiusDp = 12) else null
        }
        if (idx == 3) refreshHistoryList()
    }

    private fun buildMeshTab(prefs: android.content.SharedPreferences): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // Card 1: Minimal Cross-Device Pairing Hub (Android <-> Laptop <-> iPhone)
        val pairCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_SUBTLE, radiusDp = 20)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        pairCard.addView(UiKit.sectionTitle(this, "GhostDive Mesh • Local LAN"))

        val statusTv = TextView(this).apply {
            val savedHost = prefs.getString("mesh_host", "").orEmpty()
            text = if (savedHost.isBlank()) "No Laptop / iPhone paired yet" else "Target Node: $savedHost"
            textSize = 14f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(4))
        }
        val subTv = TextView(this).apply {
            text = "Zero-cloud local Wi-Fi bridge for Windows, macOS, Linux & iPhone."
            textSize = 12f
            setTextColor(UiKit.TEXT_MUTED)
            setPadding(0, 0, 0, dp(12))
        }
        val hostInput = UiKit.styledInput(this, "Laptop LAN IP (e.g. 192.168.1.12:8765)", mono = true).apply {
            setText(prefs.getString("mesh_host", "").orEmpty())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val tokenInput = UiKit.styledInput(this, "6-Char Pair Token (from Laptop)", mono = true).apply {
            setText(prefs.getString("mesh_token", "").orEmpty())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
        }
        val scanBtnMesh = TextView(this).apply {
            text = "Scan Wi-Fi"
            textSize = 12.5f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.BG_CARD_ALT, stroke = UiKit.BORDER_ACCENT, radiusDp = 14)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
            setOnClickListener {
                statusTv.text = "Scanning Wi-Fi for GhostDive PC..."
                Thread {
                    val nodes = MeshClient.discoverNodes(2200)
                    runOnUiThread {
                        val first = nodes.firstOrNull()
                        if (first != null) {
                            val addr = "${first.ip}:${first.port}"
                            hostInput.setText(addr)
                            prefs.edit().putString("mesh_host", addr).apply()
                            statusTv.text = "Found: ${first.name} ($addr)"
                        } else {
                            statusTv.text = "No PC found on Wi-Fi (or paste 5G Tunnel URL)"
                        }
                    }
                }.start()
            }
        }
        val pairBtn = TextView(this).apply {
            text = "Connect & Ping"
            textSize = 12.5f
            setTextColor(UiKit.BG_VOID)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.primaryWhitePill(this@MainActivity, radiusDp = 14)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val h = hostInput.text.toString().trim()
                val tk = tokenInput.text.toString().trim()
                prefs.edit().putString("mesh_host", h).putString("mesh_token", tk).apply()
                statusTv.text = "Pinging $h..."
                Thread {
                    val (ok, err) = MeshClient.pingStatus(h, tk)
                    runOnUiThread { statusTv.text = ok ?: "Offline: ${err ?: "Unreachable"}" }
                }.start()
            }
        }
        btnRow.addView(scanBtnMesh)
        btnRow.addView(pairBtn)

        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        fun meshChip(label: String, onTap: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 11.5f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.BG_CARD_ALT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 12)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
            setOnClickListener { onTap() }
        }
        actRow.addView(meshChip("Push Clip") {
            val h = hostInput.text.toString().trim()
            val tk = tokenInput.text.toString().trim()
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
            if (txt.isBlank()) {
                android.widget.Toast.makeText(this@MainActivity, "Phone clipboard is empty", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                Thread {
                    val (_, msg) = MeshClient.pushClipboard(h, tk, txt)
                    runOnUiThread { android.widget.Toast.makeText(this@MainActivity, msg, android.widget.Toast.LENGTH_SHORT).show() }
                }.start()
            }
        })
        actRow.addView(meshChip("Pull Clip") {
            val h = hostInput.text.toString().trim()
            val tk = tokenInput.text.toString().trim()
            Thread {
                val (txt, err) = MeshClient.pullClipboard(h, tk)
                runOnUiThread {
                    if (err != null) {
                        android.widget.Toast.makeText(this@MainActivity, err, android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("GhostDive", txt.orEmpty()))
                        android.widget.Toast.makeText(this@MainActivity, "Laptop clipboard copied!", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        })
        actRow.addView(meshChip("Beam File") {
            val h = hostInput.text.toString().trim()
            val tk = tokenInput.text.toString().trim()
            prefs.edit().putString("mesh_host", h).putString("mesh_token", tk).apply()
            val pick = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            @Suppress("DEPRECATION")
            startActivityForResult(pick, 4099)
        })
        actRow.addView(meshChip("Peek PC") {
            val h = hostInput.text.toString().trim()
            val tk = tokenInput.text.toString().trim()
            statusTv.text = "Fetching live screen peek..."
            Thread {
                val (bytes, err) = MeshClient.fetchScreenPeek(h, tk)
                runOnUiThread {
                    if (bytes == null) {
                        statusTv.text = "Peek error: ${err ?: "Unavailable"}"
                    } else {
                        statusTv.text = "Live Screen Peek ready"
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        val iv = android.widget.ImageView(this@MainActivity).apply {
                            setImageBitmap(bmp)
                            adjustViewBounds = true
                            setPadding(dp(8), dp(8), dp(8), dp(8))
                        }
                        android.app.AlertDialog.Builder(this@MainActivity)
                            .setTitle("Laptop Live Peek")
                            .setView(iv)
                            .setPositiveButton("Close", null)
                            .setNeutralButton("Pause PC") { _, _ ->
                                Thread { MeshClient.sendControl(h, tk, "pause") }.start()
                            }
                            .setNegativeButton("Stop PC") { _, _ ->
                                Thread { MeshClient.sendControl(h, tk, "stop") }.start()
                            }
                            .show()
                    }
                }
            }.start()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).rightMargin = 0
        })

        pairCard.addView(statusTv)
        pairCard.addView(subTv)
        pairCard.addView(hostInput)
        pairCard.addView(tokenInput)
        pairCard.addView(btnRow)
        pairCard.addView(actRow)
        wrap.addView(pairCard)

        // Card 2: 4 Clean Dual-Device Feature Toggles (Zero Clutter)
        val featCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_SUBTLE, radiusDp = 20)
            setPadding(dp(18), dp(16), dp(18), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        featCard.addView(UiKit.sectionTitle(this, "Dual-Device Capabilities").apply { setPadding(0, 0, 0, dp(10)) })

        val toggles = listOf(
            Triple("mesh_otp_teleport", "OTP & 2FA Teleport", "Auto-type phone OTPs onto paired laptop in 0.3s"),
            Triple("mesh_voice_remote", "Wireless Voice Remote", "Speak on phone to drive laptop + Allow/Deny"),
            Triple("mesh_clipboard", "Universal Clipboard & Drop", "Instant local Wi-Fi copy-paste & file handoff"),
            Triple("mesh_watchdog", "Away-Mode Watchdog", "Alert phone + Screen Peek when laptop finishes or hits errors"),
            Triple("mesh_split_brain", "Split-Brain Relay", "Chain Phone + Laptop into one seamless cross-device workflow")
        )
        toggles.forEach { (key, title, desc) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(12) }
            }
            left.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                setTextColor(UiKit.TEXT_PRIMARY)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            left.addView(TextView(this).apply {
                text = desc
                textSize = 11.5f
                setTextColor(UiKit.TEXT_MUTED)
            })
            var enabled = prefs.getBoolean(key, true)
            val pill = TextView(this).apply {
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(7), dp(14), dp(7))
                fun render() {
                    text = if (enabled) "ON" else "OFF"
                    setTextColor(if (enabled) UiKit.BG_VOID else UiKit.TEXT_MUTED)
                    background = if (enabled) UiKit.primaryWhitePill(this@MainActivity, radiusDp = 99)
                    else UiKit.solidPill(this@MainActivity, fill = UiKit.BG_CARD_ALT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 99)
                }
                render()
                setOnClickListener {
                    enabled = !enabled
                    prefs.edit().putBoolean(key, enabled).apply()
                    render()
                }
            }
            row.addView(left)
            row.addView(pill)
            featCard.addView(row)
        }
        wrap.addView(featCard)
        return wrap
    }

    private fun buildHistoryTab(): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // Top Filter Row: Today | 7 Days + Clear
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        historyTodayPill = TextView(this).apply {
            text = "Today"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
            setOnClickListener { historyOnlyToday = true; refreshHistoryList() }
        }
        historyWeekPill = TextView(this).apply {
            text = "7 Days"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { historyOnlyToday = false; refreshHistoryList() }
        }
        val spacer = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        val clearBtn = TextView(this).apply {
            text = "Clear"
            textSize = 12f
            setTextColor(UiKit.TEXT_MUTED)
            background = UiKit.solidPill(this@MainActivity, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_SUBTLE, radiusDp = 99)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener {
                memoryDb.clearHistory()
                refreshHistoryList()
            }
        }
        topRow.addView(historyTodayPill)
        topRow.addView(historyWeekPill)
        topRow.addView(spacer)
        topRow.addView(clearBtn)
        wrap.addView(topRow)

        val memHint = TextView(this).apply {
            text = "Ultra-Low Memory • Auto-prunes after 7 days (<150 KB)"
            textSize = 11f
            setTextColor(UiKit.TEXT_MUTED)
            setPadding(dp(4), 0, 0, dp(10))
        }
        wrap.addView(memHint)

        historyListWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_SUBTLE, radiusDp = 20)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        wrap.addView(historyListWrap)
        return wrap
    }

    private fun refreshHistoryList() {
        historyTodayPill.setTextColor(if (historyOnlyToday) UiKit.BG_VOID else UiKit.TEXT_SECONDARY)
        historyTodayPill.background = if (historyOnlyToday) UiKit.primaryWhitePill(this, radiusDp = 99)
        else UiKit.solidPill(this, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_SUBTLE, radiusDp = 99)

        historyWeekPill.setTextColor(if (!historyOnlyToday) UiKit.BG_VOID else UiKit.TEXT_SECONDARY)
        historyWeekPill.background = if (!historyOnlyToday) UiKit.primaryWhitePill(this, radiusDp = 99)
        else UiKit.solidPill(this, fill = UiKit.BG_CARD, stroke = UiKit.BORDER_SUBTLE, radiusDp = 99)

        historyListWrap.removeAllViews()
        val entries = memoryDb.getHistoryEntries(onlyToday = historyOnlyToday, limit = 120)
        if (entries.isEmpty()) {
            historyListWrap.addView(TextView(this).apply {
                text = if (historyOnlyToday) "No activity recorded today yet." else "No activity in the last 7 days."
                textSize = 13f
                setTextColor(UiKit.TEXT_MUTED)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(28), dp(12), dp(28))
            })
            return
        }
        val fmt = java.text.SimpleDateFormat(if (historyOnlyToday) "hh:mm a" else "EEE, hh:mm a", java.util.Locale.getDefault())
        entries.forEach { entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(9), 0, dp(9))
            }
            val dotColor = when {
                entry.summary.startsWith("Done:", ignoreCase = true) -> UiKit.EMERALD
                entry.summary.startsWith("Goal:", ignoreCase = true) -> UiKit.TEXT_PRIMARY
                else -> UiKit.TEXT_MUTED
            }
            val dot = View(this).apply {
                background = UiKit.solidPill(this@MainActivity, fill = dotColor, radiusDp = 99)
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { rightMargin = dp(10) }
            }
            val body = TextView(this).apply {
                text = entry.summary
                textSize = 12.5f
                setTextColor(UiKit.TEXT_PRIMARY)
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) }
            }
            val tsTv = TextView(this).apply {
                text = fmt.format(java.util.Date(entry.ts))
                textSize = 10.5f
                setTextColor(UiKit.TEXT_MUTED)
            }
            row.addView(dot)
            row.addView(body)
            row.addView(tsTv)
            historyListWrap.addView(row)
        }
    }

    private fun saveCursorPrefs(prefs: android.content.SharedPreferences) {
        prefs.edit()
            .putString("cursor_style", selectedStyle.name)
            .putString("cursor_speed", selectedSpeed.name)
            .apply()
        GhostAccessibilityService.instance?.applyCursorPrefs()
    }

    private fun buildPermissionRow(title: String, desc: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(10)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        textCol.addView(TextView(this).apply {
            text = desc
            textSize = 11.5f
            setTextColor(UiKit.TEXT_SECONDARY)
        })
        val actionBtn = TextView(this).apply {
            text = "ENABLE"
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
        row.addView(textCol)
        row.addView(actionBtn)
        return row to actionBtn
    }

    private fun applyPreviewState(st: GhostState) {
        previewMascot.ghostState = st
        GhostAccessibilityService.instance?.setMascotState(st)
        stateBadge.text = "● ${st.label.uppercase()}"
        refreshStateChips(st)
    }

    private fun refreshStateChips(active: GhostState) {
        stateChips.forEach { (st, chip) ->
            val isSel = st == active
            chip.setTextColor(if (isSel) UiKit.BG_VOID else UiKit.TEXT_SECONDARY)
            chip.background = if (isSel) UiKit.solidPill(this, fill = UiKit.CYAN)
            else UiKit.solidPill(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE)
        }
    }

    private fun refreshCursorChips() {
        styleChips.forEach { (st, btn) ->
            val isSel = st == selectedStyle
            btn.setTextColor(if (isSel) Color.WHITE else UiKit.TEXT_SECONDARY)
            btn.background = if (isSel) UiKit.solidPill(this, fill = 0x3338BDF8, stroke = UiKit.CYAN, radiusDp = 12)
            else UiKit.solidPill(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 12)
        }
        speedChips.forEach { (sp, btn) ->
            val isSel = sp == selectedSpeed
            btn.setTextColor(if (isSel) Color.WHITE else UiKit.TEXT_SECONDARY)
            btn.background = if (isSel) UiKit.solidPill(this, fill = 0x33818CF8, stroke = 0xFF818CF8.toInt(), radiusDp = 10)
            else UiKit.solidPill(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 10)
        }
    }

    private fun refreshProviderChips() {
        providerChips.forEach { (prov, chip) ->
            val isSel = prov == selectedProvider
            chip.setTextColor(if (isSel) Color.WHITE else UiKit.TEXT_SECONDARY)
            chip.background = if (isSel) UiKit.solidPill(this, fill = 0x3338BDF8, stroke = UiKit.CYAN, radiusDp = 12)
            else UiKit.solidPill(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 12)
        }
    }

    private fun refreshPerfCards() {
        perfCards.forEach { (mode, card) ->
            val isSel = mode == selectedPerf
            card.background = if (isSel) UiKit.cardBg(this, fill = 0x2038BDF8, stroke = UiKit.CYAN, radiusDp = 14)
            else UiKit.cardBg(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 14)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasService = GhostAccessibilityService.instance != null
        val apps = memoryDb.getAppCount()
        val skills = memoryDb.getSkillCount()
        val apiToday = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE).getInt("api_calls_count", 0)
        memoryStatsText.text = "Apps: $apps • Skills: $skills • API Calls Today: $apiToday"
        scanBtn.text = if (apps > 0) "Scan Apps ($apps)" else "Scan Phone Apps"

        overlayActionBtn.text = if (hasOverlay) "ACTIVE" else "GRANT"
        overlayActionBtn.setTextColor(if (hasOverlay) UiKit.EMERALD else UiKit.BG_VOID)
        overlayActionBtn.background = if (hasOverlay) UiKit.solidPill(this, fill = 0x2210B981, stroke = 0x6610B981)
        else UiKit.solidPill(this, fill = UiKit.CYAN)

        accessActionBtn.text = if (hasService) "ACTIVE" else "ENABLE"
        accessActionBtn.setTextColor(if (hasService) UiKit.EMERALD else UiKit.BG_VOID)
        accessActionBtn.background = if (hasService) UiKit.solidPill(this, fill = 0x2210B981, stroke = 0x6610B981)
        else UiKit.solidPill(this, fill = UiKit.CYAN)

        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        micActionBtn.text = if (hasMic) "ACTIVE" else "GRANT"
        micActionBtn.setTextColor(if (hasMic) UiKit.EMERALD else UiKit.BG_VOID)
        micActionBtn.background = if (hasMic) UiKit.solidPill(this, fill = 0x2210B981, stroke = 0x6610B981)
        else UiKit.solidPill(this, fill = UiKit.CYAN)

        val ready = hasOverlay && hasService
        livePill.text = if (ready) "● ONLINE" else "SETUP"
        livePill.setTextColor(if (ready) UiKit.EMERALD else UiKit.AMBER)
        livePill.background = if (ready) UiKit.solidPill(this, fill = 0x2210B981, stroke = 0x6610B981)
        else UiKit.solidPill(this, fill = 0x22F59E0B, stroke = 0x66F59E0B)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 4099 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
            val h = prefs.getString("mesh_host", "").orEmpty().trim()
            val tk = prefs.getString("mesh_token", "").orEmpty().trim()
            var fname = "ghostbeam_file"
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && nameIdx >= 0) fname = c.getString(nameIdx) ?: fname
            }
            android.widget.Toast.makeText(this, "GhostBeam sending $fname...", android.widget.Toast.LENGTH_SHORT).show()
            Thread {
                try {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                    val (_, msg) = MeshClient.dropFile(h, tk, fname, bytes)
                    runOnUiThread { android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show() }
                } catch (e: Exception) {
                    runOnUiThread { android.widget.Toast.makeText(this, "Beam failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show() }
                }
            }.start()
        }
    }
}
