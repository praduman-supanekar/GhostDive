package com.ghosttap.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import com.ghosttap.agent.UiKit.dp
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

class GhostAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: GhostAccessibilityService? = null
    }

    private lateinit var wm: WindowManager
    private var mascotView: GhostMascotView? = null
    private var cursorView: CursorOverlayView? = null
    private var popupView: View? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    private var isRunningTask = false
    @Volatile
    private var currentPkg = ""
    private var pendingApproval: CompletableDeferred<Boolean>? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        if (Settings.canDrawOverlays(this)) {
            mainHandler.post { attachOverlays() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        currentPkg = pkg
        if (TrustZones.classifyPackage(pkg) == TrustLevel.RED) {
            if (isRunningTask) {
                emergencyKill("Privacy Lock: Sensitive app detected")
            }
            setMascotState(GhostState.PRIVACY_LOCK)
        } else if (!isRunningTask && mascotView?.ghostState == GhostState.PRIVACY_LOCK) {
            setMascotState(GhostState.IDLE)
        }
    }

    override fun onInterrupt() {
        emergencyKill("Interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        scope.cancel()
        detachOverlays()
    }

    fun ensureOverlayAttached() {
        if (Settings.canDrawOverlays(this) && mascotView == null) {
            mainHandler.post { attachOverlays() }
        }
    }

    private fun attachOverlays() {
        if (mascotView != null) return

        val cursor = CursorOverlayView(this)
        val cursorParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(cursor, cursorParams)
        cursorView = cursor

        val mascot = GhostMascotView(this)
        val sizePx = (74 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 320
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var lastTapTime = 0L
        var singleTapRunnable: Runnable? = null

        mascot.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (ev.rawX - downX).toInt()
                    params.y = startY + (ev.rawY - downY).toInt()
                    wm.updateViewLayout(mascot, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(ev.rawX - downX) > 18 || abs(ev.rawY - downY) > 18
                    if (!moved) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 320L) {
                            singleTapRunnable?.let { mainHandler.removeCallbacks(it) }
                            lastTapTime = 0L
                            emergencyKill("Double-Tap Kill-Off!")
                        } else {
                            lastTapTime = now
                            val r = Runnable { showCommandPopup() }
                            singleTapRunnable = r
                            mainHandler.postDelayed(r, 330L)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(mascot, params)
        mascotView = mascot
    }

    private fun detachOverlays() {
        mainHandler.post {
            popupView?.let { runCatching { wm.removeView(it) } }
            mascotView?.let { runCatching { wm.removeView(it) } }
            cursorView?.let { runCatching { wm.removeView(it) } }
            popupView = null
            mascotView = null
            cursorView = null
        }
    }

    fun setMascotState(state: GhostState) {
        mainHandler.post { mascotView?.ghostState = state }
    }

    fun emergencyKill(reason: String) {
        isRunningTask = false
        pendingApproval?.complete(false)
        pendingApproval = null
        setMascotState(GhostState.KILLED)
        mainHandler.post {
            cursorView?.hideCursor()
            dismissPopup()
            Toast.makeText(this, "GhostTap STOP: $reason", Toast.LENGTH_SHORT).show()
            mainHandler.postDelayed({
                if (!isRunningTask) setMascotState(GhostState.IDLE)
            }, 1200L)
        }
    }

    private fun dismissPopup() {
        popupView?.let { runCatching { wm.removeView(it) } }
        popupView = null
    }

    private fun showCommandPopup() {
        dismissPopup()
        setMascotState(GhostState.LISTENING)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF50B1120.toInt(), stroke = UiKit.BORDER_ACCENT, radiusDp = 24)
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val title = TextView(this).apply {
            text = "Ask GhostTap"
            setTextColor(UiKit.TEXT_PRIMARY)
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val stopHint = UiKit.badge(this, "2-Tap = STOP", UiKit.CYAN, 0x1F38BDF8)
        topRow.addView(title)
        topRow.addView(stopHint)

        val input = UiKit.styledInput(this, "Command (Marathi / Hindi / English)...").apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        listOf("Open Chrome", "Open YouTube", "Scroll down").forEach { preset ->
            val chip = TextView(this).apply {
                text = preset
                textSize = 11f
                setTextColor(UiKit.TEXT_SECONDARY)
                background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.BG_CARD_ALT, stroke = UiKit.BORDER_SUBTLE)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
                setOnClickListener { input.setText(preset) }
            }
            quickRow.addView(chip)
        }

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cancelBtn = TextView(this).apply {
            text = "Close"
            textSize = 13.5f
            setTextColor(UiKit.TEXT_SECONDARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.BG_CARD_ALT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
            setOnClickListener {
                dismissPopup()
                setMascotState(GhostState.IDLE)
            }
        }
        val runBtn = TextView(this).apply {
            text = "Run Task"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.gradientPill(this@GhostAccessibilityService, radiusDp = 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f)
            setOnClickListener {
                val goal = input.text.toString().trim()
                dismissPopup()
                if (goal.isNotEmpty()) startAgentGoal(goal) else setMascotState(GhostState.IDLE)
            }
        }
        btnRow.addView(cancelBtn)
        btnRow.addView(runBtn)

        box.addView(topRow)
        box.addView(input)
        box.addView(quickRow)
        box.addView(btnRow)

        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.90).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.55f
        }
        wm.addView(box, params)
        popupView = box
    }

    private suspend fun askUserPermission(step: AgentStep): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingApproval = deferred
        setMascotState(GhostState.WAITING_PERMISSION)

        mainHandler.post {
            dismissPopup()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(18), dp(20), dp(18))
                background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF70F172A.toInt(), stroke = UiKit.AMBER, radiusDp = 24, strokeDp = 1)
            }
            val badge = UiKit.badge(this, "PERMISSION REQUIRED", UiKit.AMBER, 0x22F59E0B).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val desc = TextView(this).apply {
                text = "Action: ${step.action.uppercase()} (${step.targetLabel})\nReason: ${step.reason}"
                setTextColor(UiKit.TEXT_PRIMARY)
                textSize = 13.5f
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = UiKit.cardBg(this@GhostAccessibilityService, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(16) }
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val denyBtn = TextView(this).apply {
                text = "Deny & Stop"
                textSize = 13.5f
                setTextColor(UiKit.ROSE)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0x22F43F5E, stroke = 0x66F43F5E, radiusDp = 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(8)
                }
                setOnClickListener {
                    dismissPopup()
                    deferred.complete(false)
                }
            }
            val allowBtn = TextView(this).apply {
                text = "Allow Once"
                textSize = 13.5f
                setTextColor(UiKit.BG_VOID)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.EMERALD, radiusDp = 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    dismissPopup()
                    deferred.complete(true)
                }
            }
            row.addView(denyBtn)
            row.addView(allowBtn)
            box.addView(badge)
            box.addView(desc)
            box.addView(row)

            val params = WindowManager.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.88).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                dimAmount = 0.6f
            }
            wm.addView(box, params)
            popupView = box
        }
        return deferred.await()
    }

    fun startAgentGoal(goal: String) {
        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val provider = AiProvider.fromName(prefs.getString("ai_provider", AiProvider.GEMINI.name))
        val apiKey = prefs.getString("ai_api_key", "")?.trim() ?: ""
        val model = prefs.getString("ai_model", provider.defaultModel)?.trim().orEmpty().ifEmpty { provider.defaultModel }
        val baseUrl = prefs.getString("ai_base_url", provider.defaultBaseUrl)?.trim().orEmpty().ifEmpty { provider.defaultBaseUrl }
        val perfMode = PerfMode.fromName(prefs.getString("ai_perf_mode", PerfMode.ECO_COMPACT.name))
        if (apiKey.isEmpty() && provider != AiProvider.CUSTOM) {
            mainHandler.post {
                Toast.makeText(this, "Save API Key in GhostTap app first!", Toast.LENGTH_LONG).show()
            }
            setMascotState(GhostState.IDLE)
            return
        }
        val config = AgentConfig(provider, apiKey, model, baseUrl, perfMode)
        if (isRunningTask) return
        isRunningTask = true

        scope.launch {
            val history = mutableListOf<String>()
            try {
                for (stepNum in 1..12) {
                    if (!isRunningTask) break
                    if (TrustZones.classifyPackage(currentPkg) == TrustLevel.RED) {
                        emergencyKill("Blocked on Red Privacy App")
                        break
                    }

                    setMascotState(GhostState.THINKING)
                    val tree = dumpScreenTree()
                    val step = UniversalAgentEngine.decideNextStep(config, goal, currentPkg, tree, history)
                    if (!isRunningTask) break

                    if (step.action == "done") {
                        mainHandler.post {
                            Toast.makeText(this@GhostAccessibilityService, "Done: ${step.reason}", Toast.LENGTH_SHORT).show()
                        }
                        break
                    }

                    val risky = step.requiresPermission || TrustZones.isRiskyAction(currentPkg, step.targetLabel, step.action)
                    if (risky) {
                        val allowed = askUserPermission(step)
                        if (!allowed || !isRunningTask) {
                            emergencyKill("User denied action")
                            break
                        }
                    }

                    executeStep(step)
                    history.add("${step.action}(${step.targetLabel.ifBlank { step.text }})")
                    delay(1100L)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    Toast.makeText(this@GhostAccessibilityService, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            } finally {
                isRunningTask = false
                mainHandler.post { cursorView?.hideCursor() }
                if (mascotView?.ghostState != GhostState.PRIVACY_LOCK) {
                    setMascotState(GhostState.IDLE)
                }
            }
        }
    }

    private fun executeStep(step: AgentStep) {
        when (step.action) {
            "tap" -> {
                setMascotState(GhostState.TAPPING)
                mainHandler.post { cursorView?.showTap(step.x, step.y) }
                performTapGesture(step.x, step.y)
            }
            "swipe", "draw" -> {
                setMascotState(if (step.action == "draw") GhostState.DRAWING else GhostState.TAPPING)
                mainHandler.post {
                    cursorView?.showDrawTrail(listOf(PointF(step.x, step.y), PointF(step.x2, step.y2)))
                }
                performSwipeGesture(step.x, step.y, step.x2, step.y2, if (step.action == "draw") 450L else 280L)
            }
            "type" -> {
                setMascotState(GhostState.TYPING)
                if (step.x > 0f && step.y > 0f) performTapGesture(step.x, step.y)
                typeIntoFocusedField(step.text)
            }
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun performTapGesture(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun performSwipeGesture(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun typeIntoFocusedField(text: String) {
        val root = rootInActiveWindow ?: return
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
    }

    private fun dumpScreenTree(): String {
        val root = rootInActiveWindow ?: return "[]"
        val arr = JSONArray()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || arr.length() >= 70) return
            val label = node.text?.toString()?.trim().orEmpty()
                .ifEmpty { node.contentDescription?.toString()?.trim().orEmpty() }
            if (label.isNotEmpty() || node.isClickable || node.isEditable) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.width() > 4 && r.height() > 4) {
                    arr.put(JSONObject().apply {
                        put("label", label.take(60))
                        put("clickable", node.isClickable)
                        put("editable", node.isEditable)
                        put("x", r.centerX())
                        put("y", r.centerY())
                    })
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return arr.toString()
    }
}
