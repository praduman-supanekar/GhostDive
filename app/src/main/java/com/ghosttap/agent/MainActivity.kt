package com.ghosttap.agent

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.ghosttap.agent.UiKit.dp

class MainActivity : AppCompatActivity() {

    private lateinit var previewMascot: GhostMascotView
    private lateinit var stateBadge: TextView
    private lateinit var livePill: TextView
    private lateinit var overlayActionBtn: TextView
    private lateinit var accessActionBtn: TextView

    private val stateChips = mutableListOf<Pair<GhostState, TextView>>()
    private val providerChips = mutableListOf<Pair<AiProvider, TextView>>()
    private val perfCards = mutableListOf<Pair<PerfMode, LinearLayout>>()

    private var selectedProvider: AiProvider = AiProvider.GEMINI
    private var selectedPerf: PerfMode = PerfMode.ECO_COMPACT
    private var currentPreviewIdx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        selectedProvider = AiProvider.fromName(prefs.getString("ai_provider", AiProvider.GEMINI.name))
        selectedPerf = PerfMode.fromName(prefs.getString("ai_perf_mode", PerfMode.ECO_COMPACT.name))

        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG_VOID)
            isVerticalScrollBarEnabled = false
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(36))
        }

        // ── Top Brand Header ───────────────────────────────────────────────
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(18))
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
            text = "GhostTap"
            textSize = 24f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.02f
        }

        val verTag = UiKit.badge(this, "v0.1", UiKit.CYAN, 0x2038BDF8).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
        }

        titleLine.addView(brandName)
        titleLine.addView(verTag)

        val subtitle = TextView(this).apply {
            text = "Zero-Root Phone AI Agent • Any Model"
            textSize = 12.5f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, dp(2), 0, 0)
        }

        brandCol.addView(titleLine)
        brandCol.addView(subtitle)

        livePill = UiKit.badge(this, "SETUP", UiKit.AMBER, 0x22F59E0B)
        headerRow.addView(brandCol)
        headerRow.addView(livePill)
        root.addView(headerRow)

        // ── Hero Interactive Mascot Stage ──────────────────────────────────
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.heroCardBg(this@MainActivity)
            setPadding(dp(16), dp(22), dp(16), dp(18))
        }

        previewMascot = GhostMascotView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(116), dp(116)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                currentPreviewIdx = (currentPreviewIdx + 1) % GhostState.entries.size
                applyPreviewState(GhostState.entries[currentPreviewIdx])
            }
        }

        stateBadge = UiKit.badge(this, "● IDLE — Tap ghost to animate", UiKit.CYAN, 0x1A38BDF8).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(14)
            }
        }

        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        GhostState.entries.forEachIndexed { idx, st ->
            val chip = TextView(this).apply {
                text = st.label
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(13), dp(7), dp(13), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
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
        root.addView(heroCard)

        // ── v0.2 Quick Controls: Scan Phone + Hide Ghost ───────────────────
        val quickBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val scanBtn = TextView(this).apply {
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
            }
        }
        val hideGhostBtn = TextView(this).apply {
            text = "Hide Ghost"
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
        root.addView(quickBar)

        // ── Step 1: Permissions Card ───────────────────────────────────────
        root.addView(UiKit.sectionTitle(this, "1. Device Permissions").apply {
            setPadding(dp(4), dp(22), 0, dp(8))
        })

        val permCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }

        val (rowOverlay, btnOverlay) = buildPermissionRow(
            title = "Floating Ghost Overlay",
            desc = "Lets Ghost float cleanly above your apps",
            onClick = {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        )
        overlayActionBtn = btnOverlay

        val divider = View(this).apply {
            setBackgroundColor(UiKit.BORDER_SUBTLE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }

        val (rowAccess, btnAccess) = buildPermissionRow(
            title = "Accessibility Engine",
            desc = "Reads UI safely & executes permission-gated taps",
            onClick = {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        )
        accessActionBtn = btnAccess

        permCard.addView(rowOverlay)
        permCard.addView(divider)
        permCard.addView(rowAccess)
        root.addView(permCard)

        // ── Step 2: Universal AI Brain (BYOM) Card ─────────────────────────
        root.addView(UiKit.sectionTitle(this, "2. Universal AI Brain (Any Model)").apply {
            setPadding(dp(4), dp(22), 0, dp(8))
        })

        val aiCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.cardBg(this@MainActivity)
            setPadding(dp(16), dp(16), dp(16), dp(18))
        }

        val provHint = TextView(this).apply {
            text = "Choose AI Provider"
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(8))
        }
        aiCard.addView(provHint)

        val provScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val provRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val modelInput = UiKit.styledInput(
            this,
            "Model ID (e.g. gemini-3.5-flash-lite, gpt-4o)",
            mono = true
        ).apply {
            setText(prefs.getString("ai_model", selectedProvider.defaultModel))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val baseUrlInput = UiKit.styledInput(
            this,
            "Custom API Base URL",
            mono = true
        ).apply {
            setText(prefs.getString("ai_base_url", selectedProvider.defaultBaseUrl))
            visibility = if (selectedProvider == AiProvider.CUSTOM) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(4)
            }
        }

        AiProvider.entries.forEach { prov ->
            val shortName = when (prov) {
                AiProvider.GEMINI -> "Gemini"
                AiProvider.OPENAI -> "ChatGPT"
                AiProvider.GROQ -> "Groq"
                AiProvider.OPENROUTER -> "OpenRouter"
                AiProvider.CLAUDE -> "Claude"
                AiProvider.CUSTOM -> "Custom / Local"
            }
            val chip = TextView(this).apply {
                text = shortName
                textSize = 12.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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

        // Model Name label + input
        aiCard.addView(TextView(this).apply {
            text = "Model Name (Free to Flagship)"
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(6))
        })
        aiCard.addView(modelInput)

        // API Key row with Show/Hide toggle
        aiCard.addView(TextView(this).apply {
            text = "API Key (Stored Locally on Phone)"
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(6))
        })

        val keyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        var keyVisible = false
        val keyInput = UiKit.styledInput(this, "Paste your API key...", mono = true).apply {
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

        // Adaptive Performance Scaling (2 Sleek Selectable Cards)
        aiCard.addView(TextView(this).apply {
            text = "Performance Scaling"
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(8))
        })

        val perfRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        PerfMode.entries.forEachIndexed { idx, mode ->
            val titleTxt = if (mode == PerfMode.ECO_COMPACT) "Eco Fast" else "Flagship Pro"
            val subTxt = if (mode == PerfMode.ECO_COMPACT) "Optimized for free/lite models" else "Deep context & max accuracy"

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx == 0) rightMargin = dp(8)
                }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    selectedPerf = mode
                    refreshPerfCards()
                }
            }
            card.addView(TextView(this).apply {
                text = titleTxt
                textSize = 13.5f
                setTextColor(UiKit.TEXT_PRIMARY)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = subTxt
                textSize = 11f
                setTextColor(UiKit.TEXT_SECONDARY)
                setPadding(0, dp(3), 0, 0)
            })
            perfCards.add(mode to card)
            perfRow.addView(card)
        }
        refreshPerfCards()
        aiCard.addView(perfRow)

        // Collapsible Advanced Endpoint Toggle
        val advToggle = TextView(this).apply {
            text = if (baseUrlInput.visibility == View.VISIBLE) "Hide API Endpoint ▴" else "Custom API Endpoint ▾"
            textSize = 12f
            setTextColor(UiKit.TEXT_MUTED)
            setPadding(0, dp(4), 0, 0)
            setOnClickListener {
                val show = baseUrlInput.visibility != View.VISIBLE
                baseUrlInput.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "Hide API Endpoint ▴" else "Custom API Endpoint ▾"
            }
        }
        aiCard.addView(advToggle)
        aiCard.addView(baseUrlInput)
        root.addView(aiCard)

        // ── Primary Hero CTA Button ────────────────────────────────────────
        val saveBtn = TextView(this).apply {
            text = "Save & Summon Floating Ghost"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.gradientPill(this@MainActivity)
            setPadding(dp(20), dp(16), dp(20), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(20)
                bottomMargin = dp(14)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                prefs.edit()
                    .putString("ai_provider", selectedProvider.name)
                    .putString("ai_model", modelInput.text.toString().trim().ifEmpty { selectedProvider.defaultModel })
                    .putString("ai_base_url", baseUrlInput.text.toString().trim().ifEmpty { selectedProvider.defaultBaseUrl })
                    .putString("ai_perf_mode", selectedPerf.name)
                    .putString("ai_api_key", keyInput.text.toString().trim())
                    .apply()
                GhostAccessibilityService.instance?.ensureOverlayAttached()
                Toast.makeText(
                    this@MainActivity,
                    "GhostTap Ready (${selectedProvider.displayName})",
                    Toast.LENGTH_SHORT
                ).show()
                refreshStatus()
            }
        }
        root.addView(saveBtn)

        // ── Gesture Footer Strip ───────────────────────────────────────────
        val footer = TextView(this).apply {
            text = "1-Tap Ghost: Command   •   2-Tap Ghost: Instant STOP   •   Drag: Move"
            textSize = 11.5f
            setTextColor(UiKit.TEXT_MUTED)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(footer)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun buildPermissionRow(
        title: String,
        desc: String,
        onClick: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(12)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 14.5f
            setTextColor(UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        textCol.addView(TextView(this).apply {
            text = desc
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            setPadding(0, dp(2), 0, 0)
        })

        val actionBtn = TextView(this).apply {
            text = "ENABLE"
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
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
            chip.background = if (isSel) {
                UiKit.solidPill(this, fill = UiKit.CYAN)
            } else {
                UiKit.solidPill(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE)
            }
        }
    }

    private fun refreshProviderChips() {
        providerChips.forEach { (prov, chip) ->
            val isSel = prov == selectedProvider
            chip.setTextColor(if (isSel) Color.WHITE else UiKit.TEXT_SECONDARY)
            chip.background = if (isSel) {
                UiKit.solidPill(this, fill = 0x3338BDF8, stroke = UiKit.CYAN, radiusDp = 12)
            } else {
                UiKit.solidPill(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 12)
            }
        }
    }

    private fun refreshPerfCards() {
        perfCards.forEach { (mode, card) ->
            val isSel = mode == selectedPerf
            card.background = if (isSel) {
                UiKit.cardBg(this, fill = 0x2038BDF8, stroke = UiKit.CYAN, radiusDp = 14)
            } else {
                UiKit.cardBg(this, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 14)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasService = GhostAccessibilityService.instance != null

        overlayActionBtn.text = if (hasOverlay) "ACTIVE" else "GRANT"
        overlayActionBtn.setTextColor(if (hasOverlay) UiKit.EMERALD else UiKit.BG_VOID)
        overlayActionBtn.background = if (hasOverlay) {
            UiKit.solidPill(this, fill = 0x2210B981, stroke = 0x6610B981)
        } else {
            UiKit.solidPill(this, fill = UiKit.CYAN)
        }

        accessActionBtn.text = if (hasService) "ACTIVE" else "ENABLE"
        accessActionBtn.setTextColor(if (hasService) UiKit.EMERALD else UiKit.BG_VOID)
        accessActionBtn.background = if (hasService) {
            UiKit.solidPill(this, fill = 0x2210B981, stroke = 0x6610B981)
        } else {
            UiKit.solidPill(this, fill = UiKit.CYAN)
        }

        val ready = hasOverlay && hasService
        livePill.text = if (ready) "● ONLINE" else "SETUP"
        livePill.setTextColor(if (ready) UiKit.EMERALD else UiKit.AMBER)
        livePill.background = if (ready) {
            UiKit.solidPill(this, fill = 0x2210B981, stroke = 0x6610B981)
        } else {
            UiKit.solidPill(this, fill = 0x22F59E0B, stroke = 0x66F59E0B)
        }
    }
}
