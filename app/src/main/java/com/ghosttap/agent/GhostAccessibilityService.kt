package com.ghosttap.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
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
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.ghosttap.agent.UiKit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

class GhostAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: GhostAccessibilityService? = null
    }

    private lateinit var wm: WindowManager
    private lateinit var memoryDb: SkillMemoryDb
    private var mascotView: GhostMascotView? = null
    private var mascotParams: WindowManager.LayoutParams? = null
    private var cursorView: CursorOverlayView? = null
    private var bubbleView: TextView? = null
    private var popupView: View? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var activeJob: Job? = null
    private var bubbleHideRunnable: Runnable? = null

    @Volatile
    private var isRunningTask = false
    @Volatile
    private var currentPkg = ""
    private var pendingApproval: CompletableDeferred<Boolean>? = null

    private var lastTapTime = 0L
    private var singleTapRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        memoryDb = SkillMemoryDb(this)
        if (Settings.canDrawOverlays(this)) {
            mainHandler.post { attachOverlays() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        currentPkg = pkg
        if (TrustZones.classifyPackage(pkg) == TrustLevel.RED) {
            if (isRunningTask) {
                emergencyKill("Privacy Lock: Banking/UPI app")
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
        emergencyKill("Service stopped")
        scope.cancel()
        detachOverlays()
    }

    fun isOverlayVisible(): Boolean = mascotView != null

    fun ensureOverlayAttached() {
        if (Settings.canDrawOverlays(this) && mascotView == null) {
            mainHandler.post { attachOverlays() }
        }
    }

    fun hideOverlay() {
        emergencyKill("Ghost hidden")
        detachOverlays()
    }

    fun scanPhoneNow(): String {
        val msg = PhoneScanner.scanAndSave(this)
        showBubble(msg, 3500L)
        return msg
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

        val size = dp(74)
        val mascot = GhostMascotView(this)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(260)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0

        mascot.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startX = params.x
                    startY = params.y
                    mascot.pressScale = 0.90f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt()
                    val dy = (ev.rawY - downY).toInt()
                    params.x = startX + dx
                    params.y = startY + dy
                    mascot.lookX = (dx / 120f).coerceIn(-1f, 1f)
                    mascot.lookY = (dy / 120f).coerceIn(-1f, 1f)
                    runCatching { wm.updateViewLayout(mascot, params) }
                    updateBubblePosition()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mascot.pressScale = 1f
                    mascot.lookX = 0f
                    mascot.lookY = 0f
                    val moved = abs(ev.rawX - downX) > 16 || abs(ev.rawY - downY) > 16
                    if (!moved) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 300L) {
                            singleTapRunnable?.let { mainHandler.removeCallbacks(it) }
                            lastTapTime = 0L
                            emergencyKill("Stopped!")
                        } else {
                            lastTapTime = now
                            val r = Runnable {
                                if (isRunningTask) {
                                    emergencyKill("Stopped by tap!")
                                } else {
                                    showCommandPopup()
                                }
                            }
                            singleTapRunnable = r
                            mainHandler.postDelayed(r, 310L)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(mascot, params)
        mascotView = mascot
        mascotParams = params
        showBubble("Ready! 1-Tap Ask • 2-Tap Stop", 2600L)
    }

    private fun detachOverlays() {
        mainHandler.post {
            dismissBubble()
            popupView?.let { runCatching { wm.removeView(it) } }
            mascotView?.let { runCatching { wm.removeView(it) } }
            cursorView?.let { runCatching { wm.removeView(it) } }
            popupView = null
            mascotView = null
            mascotParams = null
            cursorView = null
        }
    }

    fun setMascotState(state: GhostState) {
        mainHandler.post { mascotView?.ghostState = state }
    }

    fun showBubble(text: String, durationMs: Long = 3500L) {
        val clean = text.trim().lines().take(2).joinToString("\n").take(110)
        if (clean.isEmpty()) return
        mainHandler.post {
            val mp = mascotParams ?: return@post
            dismissBubble()
            val tv = TextView(this).apply {
                this.text = clean
                textSize = 12f
                setTextColor(UiKit.TEXT_PRIMARY)
                maxLines = 2
                background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xEE0B1120.toInt(), stroke = UiKit.CYAN, radiusDp = 14)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            val bp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = mp.x + dp(78)
                y = mp.y + dp(12)
            }
            runCatching {
                wm.addView(tv, bp)
                bubbleView = tv
            }
            val r = Runnable { dismissBubble() }
            bubbleHideRunnable = r
            mainHandler.postDelayed(r, durationMs)
        }
    }

    private fun updateBubblePosition() {
        val bv = bubbleView ?: return
        val mp = mascotParams ?: return
        val lp = bv.layoutParams as? WindowManager.LayoutParams ?: return
        lp.x = mp.x + dp(78)
        lp.y = mp.y + dp(12)
        runCatching { wm.updateViewLayout(bv, lp) }
    }

    private fun dismissBubble() {
        bubbleHideRunnable?.let { mainHandler.removeCallbacks(it) }
        bubbleHideRunnable = null
        bubbleView?.let { runCatching { wm.removeView(it) } }
        bubbleView = null
    }

    fun emergencyKill(reason: String) {
        isRunningTask = false
        activeJob?.cancel()
        activeJob = null
        UniversalAgentEngine.cancelActiveCall()
        pendingApproval?.complete(false)
        pendingApproval = null
        mainHandler.post {
            cursorView?.hideCursor()
            dismissPopup()
            mascotView?.ghostState = GhostState.KILLED
            showBubble("Stopped: $reason", 2000L)
            mainHandler.postDelayed({
                if (!isRunningTask && mascotView?.ghostState == GhostState.KILLED) {
                    mascotView?.ghostState = GhostState.IDLE
                }
            }, 650L)
        }
    }

    private fun dismissPopup() {
        popupView?.let { runCatching { wm.removeView(it) } }
        popupView = null
    }

    private fun showCommandPopup() {
        dismissPopup()
        dismissBubble()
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
            text = "GhostTap"
            setTextColor(UiKit.TEXT_PRIMARY)
            textSize = 16.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val hideBtn = TextView(this).apply {
            text = "Hide Ghost"
            textSize = 11f
            setTextColor(UiKit.ROSE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0x22F43F5E, stroke = 0x66F43F5E)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener { hideOverlay() }
        }
        topRow.addView(title)
        topRow.addView(hideBtn)

        val input = UiKit.styledInput(this, "Command (Scan phone, Open YouTube...)").apply {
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
        listOf("Scan Phone", "Open YouTube", "Open Chrome").forEach { preset ->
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
                text = "Action: ${step.action.uppercase()} (${step.targetLabel})\n${step.reason}"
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

    private fun launchAppPackage(pkgOrName: String): Boolean {
        val cleaned = pkgOrName.trim()
        val directIntent = packageManager.getLaunchIntentForPackage(cleaned)
        if (directIntent != null) {
            directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(directIntent)
            return true
        }
        if (memoryDb.getAppCount() == 0) {
            PhoneScanner.scanAndSave(this)
        }
        val match = memoryDb.findPackageByQuery(cleaned) ?: return false
        val intent = packageManager.getLaunchIntentForPackage(match.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return true
    }

    fun startAgentGoal(goal: String) {
        val low = goal.lowercase().trim()

        // Zero-latency local fast commands (work even without API call!)
        if (low == "stop" || low == "band kar" || low == "थांब") {
            emergencyKill("Stopped!")
            return
        }
        if (low == "hide" || low == "hide ghost" || low == "gayab ho") {
            hideOverlay()
            return
        }
        if (low.contains("scan phone") || low.contains("स्कॅन")) {
            val res = PhoneScanner.scanAndSave(this)
            showBubble(res, 4000L)
            return
        }
        if ((low.startsWith("open ") || low.contains("open youtube") || low.contains("open chrome")) && !low.contains("search") && !low.contains("like") && !low.contains("comment")) {
            val appName = low.replace("open ", "").replace("app", "").trim()
            if (launchAppPackage(appName)) {
                showBubble("Opened $appName!", 2600L)
                setMascotState(GhostState.IDLE)
                return
            }
        }

        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val provider = AiProvider.fromName(prefs.getString("ai_provider", AiProvider.GEMINI.name))
        val apiKey = prefs.getString("ai_api_key", "")?.trim() ?: ""
        val model = prefs.getString("ai_model", provider.defaultModel)?.trim().orEmpty().ifEmpty { provider.defaultModel }
        val baseUrl = prefs.getString("ai_base_url", provider.defaultBaseUrl)?.trim().orEmpty().ifEmpty { provider.defaultBaseUrl }
        val perfMode = PerfMode.fromName(prefs.getString("ai_perf_mode", PerfMode.ECO_COMPACT.name))

        if (apiKey.isEmpty() && provider != AiProvider.CUSTOM) {
            showBubble("Save API Key in GhostTap first!", 3500L)
            setMascotState(GhostState.IDLE)
            return
        }

        val config = AgentConfig(provider, apiKey, model, baseUrl, perfMode)
        if (isRunningTask) emergencyKill("New command")
        isRunningTask = true

        activeJob = scope.launch {
            val history = mutableListOf<String>()
            try {
                if (memoryDb.getAppCount() == 0) PhoneScanner.scanAndSave(this@GhostAccessibilityService)
                val appsIndex = memoryDb.getCompactAppsIndex()
                val skillHint = memoryDb.findRelevantSkill(goal)?.stepsCompact.orEmpty()

                for (stepNum in 1..14) {
                    if (!isActive || !isRunningTask) break
                    if (TrustZones.classifyPackage(currentPkg) == TrustLevel.RED) {
                        emergencyKill("Blocked on Red Privacy App")
                        break
                    }

                    setMascotState(GhostState.THINKING)
                    showBubble("Step $stepNum: thinking...", 1800L)
                    val tree = dumpScreenTree()
                    val step = UniversalAgentEngine.decideNextStep(
                        config, goal, currentPkg, tree, history, appsIndex, skillHint
                    )
                    if (!isActive || !isRunningTask) break

                    when (step.action) {
                        "done" -> {
                            showBubble(step.reason.ifBlank { "Done!" }, 3500L)
                            break
                        }
                        "reply" -> {
                            showBubble(step.text.ifBlank { step.reason }, 6000L)
                            break
                        }
                        "scan_phone" -> {
                            val res = PhoneScanner.scanAndSave(this@GhostAccessibilityService)
                            showBubble(res, 3800L)
                            history.add("scan_phone(done)")
                            break
                        }
                    }

                    val risky = step.requiresPermission || TrustZones.isRiskyAction(currentPkg, step.targetLabel, step.action)
                    if (risky) {
                        val allowed = askUserPermission(step)
                        if (!allowed || !isActive || !isRunningTask) {
                            emergencyKill("Denied")
                            break
                        }
                    }

                    executeStep(step)
                    history.add("${step.action}(${step.appPackage.ifBlank { step.targetLabel.ifBlank { step.text } }})")
                    if (step.reason.isNotBlank()) showBubble(step.reason, 2200L)
                    delay(1200L)
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Silent instant cancellation
            } catch (e: Exception) {
                showBubble("Err: ${e.message?.take(60)}", 3500L)
            } finally {
                isRunningTask = false
                mainHandler.post { cursorView?.hideCursor() }
                if (mascotView?.ghostState != GhostState.PRIVACY_LOCK && mascotView?.ghostState != GhostState.KILLED) {
                    setMascotState(GhostState.IDLE)
                }
            }
        }
    }

    private fun executeStep(step: AgentStep) {
        when (step.action) {
            "open_app" -> {
                setMascotState(GhostState.TAPPING)
                val ok = launchAppPackage(step.appPackage.ifBlank { step.targetLabel })
                if (!ok) showBubble("App not found: ${step.appPackage}", 2600L)
            }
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
            if (node == null || depth > 14 || arr.length() >= 75) return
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
