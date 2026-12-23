package com.ghosttap.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.os.Build
import android.util.Base64
import android.view.Display
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.ghosttap.agent.UiKit.dp
import java.util.Calendar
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
    private var statusPillView: LinearLayout? = null
    private var statusPillText: TextView? = null
    private var popupView: View? = null
    private var popupInputRef: EditText? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var liveMicPillView: LinearLayout? = null
    private var liveMicPillText: TextView? = null
    private var micRestartRunnable: Runnable? = null

    @Volatile
    private var isLiveMicActive = false
    private val voiceBuffer = mutableListOf<String>()
    private var emptyMicCycles = 0

    private val sessionMemory = ArrayDeque<String>()
    @Volatile
    private var activeGoalText = ""

    @Volatile
    private var isRecordingSkill = false
    private val recordedSteps = mutableListOf<String>()
    private var lastRecordedPkg = ""
    private var lastScrollRecordTs = 0L
    private var recordPillView: LinearLayout? = null
    private var recordPillText: TextView? = null
    private var teachClearView: TextView? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var activeJob: Job? = null
    private var bubbleHideRunnable: Runnable? = null

    @Volatile
    private var isRunningTask = false
    private var guideOverlay: GhostGuideOverlay? = null
    private var lastSpatialBounds: Map<Int, android.graphics.Rect> = emptyMap()
    @Volatile private var guideModeEnabled: Boolean = false
    @Volatile private var silentPillMode: Boolean = false
    @Volatile private var lastAgentGestureAt: Long = 0L
    @Volatile private var lastVolDownAt: Long = 0L
    @Volatile private var lastPreWarmAt: Long = 0L
    private var lastVisionPixelHash: Int = 0
    @Volatile private var isTaskPaused = false
    @Volatile private var pendingPermissionDeferred: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private val pendingVoiceCorrections = java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile
    private var currentPkg = ""
    private var pendingApproval: CompletableDeferred<Boolean>? = null

    private var lastTapTime = 0L
    private var singleTapRunnable: Runnable? = null

    private var voiceRestartRunnable: Runnable? = null

    private fun scheduleSafeVoiceListen(vKey: String, closeVoiceOnly: Boolean, delayMs: Long) {
        voiceRestartRunnable?.let { mainHandler.removeCallbacks(it) }
        if (!isLiveMicActive || GeminiVoiceEngine.hardMuted) return
        val r = Runnable {
            if (isLiveMicActive && !GeminiVoiceEngine.hardMuted) {
                startGeminiContinuousListen(vKey, closeVoiceOnly = closeVoiceOnly)
            }
        }
        voiceRestartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    override fun onServiceConnected() {
        startMeshWatchdogLoop()

        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        memoryDb = SkillMemoryDb(this)
        UniversalAgentEngine.onApiCall = { incrementDailyApiUsage() }
        if (Settings.canDrawOverlays(this)) {
            mainHandler.post { attachOverlays() }
        }
    }

    // v4.0.0 Physical Hardware Key Gate: Volume-Up = Allow, Volume-Down = Deny / Double-Press = Emergency Stop
    override fun onKeyEvent(event: android.view.KeyEvent?): Boolean {
        if (event?.action == android.view.KeyEvent.ACTION_DOWN) {
            val permRef = pendingPermissionDeferred
            if (permRef != null) {
                if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
                    mainHandler.post {
                        dismissPopup()
                        permRef.complete(true)
                        showBubble("Volume-Up: Allowed", 1500L)
                    }
                    return true
                }
                if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
                    mainHandler.post {
                        dismissPopup()
                        permRef.complete(false)
                        showBubble("Volume-Down: Denied", 1500L)
                    }
                    return true
                }
            } else if (isRunningTask && event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
                val now = System.currentTimeMillis()
                if (now - lastVolDownAt <= 650L) {
                    lastVolDownAt = 0L
                    emergencyKill("Stopped (Volume-Down x2)")
                    return true
                }
                lastVolDownAt = now
            }
        }
        return super.onKeyEvent(event)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) { maybeTeleportNotificationOtp(event) }
        if (GhostLearnEngine.isRecording && !isRunningTask) { GhostLearnEngine.onUserEvent(event) }
        // v5.5.1 False-Pause Fix: only real user clicks (ignore app scroll/animations & keyboard) trigger Touch-Yield
        val evPkg = event?.packageName?.toString().orEmpty()
        val isKeyboardOrSelf = evPkg == packageName || evPkg.contains("honeyboard") || evPkg.contains("inputmethod") || evPkg.contains("gboard")
        // v5.5.2: Disabled false-positive AccessibilityEvent Touch-Yield (use top pill STOP / Steer or Volume-Down x2)

        val pkg = event?.packageName?.toString() ?: return
        currentPkg = pkg
        if (TrustZones.classifyPackage(pkg) == TrustLevel.RED) {
            if (isRunningTask) {
                emergencyKill("Privacy Lock: Banking/UPI app")
            }
            if (isRecordingSkill) {
                cancelSkillRecording("Recording paused: Privacy App")
            }
            setMascotState(GhostState.PRIVACY_LOCK)
            return
        } else if (!isRunningTask && mascotView?.ghostState == GhostState.PRIVACY_LOCK) {
            setMascotState(GhostState.IDLE)
        }

        if (isRecordingSkill && pkg != packageName) {
            captureRecordedEvent(event, pkg)
        }
    }

    private fun incrementDailyApiUsage() {
        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val savedDate = prefs.getString("api_calls_date", "")
        val count = if (savedDate == today) prefs.getInt("api_calls_count", 0) + 1 else 1
        prefs.edit().putString("api_calls_date", today).putInt("api_calls_count", count).apply()
    }

    private fun pushSessionMemory(entry: String) {
        val clean = entry.trim().take(120)
        if (clean.isEmpty()) return
        synchronized(sessionMemory) {
            sessionMemory.addLast(clean)
            while (sessionMemory.size > 5) sessionMemory.removeFirst()
        }
    }

    // ==================== WATCH-ME SKILL RECORDER (v1.0) ====================

    fun startSkillRecording() {
        if (isRunningTask) emergencyKill("Switching to Record Mode")
        if (isLiveMicActive) disableLiveMic("Mic paused for recording")
        ensureOverlayAttached()
        recordedSteps.clear()
        lastRecordedPkg = ""
        lastScrollRecordTs = 0L
        isRecordingSkill = true
        setMascotState(GhostState.DRAWING)
        showOrUpdateRecordPill("Rec: 0 steps")
        showBubble("Watch-Me Recording ON! Perform steps, then tap Save.", 3800L)
    }

    private fun captureRecordedEvent(event: AccessibilityEvent, pkg: String) {
        if (recordedSteps.size >= 30) return
        val stepText = when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg != lastRecordedPkg && !pkg.contains("systemui") && !pkg.contains("inputmethod")) {
                    lastRecordedPkg = pkg
                    val shortApp = pkg.substringAfterLast('.')
                    "Open app ($shortApp / $pkg)"
                } else null
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val lbl = event.text?.joinToString(" ")?.trim().orEmpty()
                    .ifEmpty { event.contentDescription?.toString()?.trim().orEmpty() }
                    .ifEmpty { event.source?.text?.toString()?.trim().orEmpty() }
                    .ifEmpty { event.source?.contentDescription?.toString()?.trim().orEmpty() }
                if (lbl.isNotEmpty()) "Tap '${lbl.take(36)}'" else "Tap button in ${pkg.substringAfterLast('.')}"
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val txt = event.text?.joinToString(" ")?.trim().orEmpty()
                if (txt.length >= 2) "Type '${txt.take(32)}'" else null
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val now = System.currentTimeMillis()
                if (now - lastScrollRecordTs > 1800L) {
                    lastScrollRecordTs = now
                    "Scroll screen"
                } else null
            }
            else -> null
        } ?: return

        if (recordedSteps.lastOrNull() != stepText) {
            recordedSteps.add(stepText)
            showOrUpdateRecordPill("Rec: ${recordedSteps.size} steps")
        }
    }

    private fun showOrUpdateRecordPill(text: String) {
        mainHandler.post {
            if (!isRecordingSkill) {
                dismissRecordPill()
                return@post
            }
            if (recordPillView == null) {
                val pill = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF53B0712.toInt(), stroke = UiKit.ROSE, radiusDp = 22)
                    setPadding(dp(12), dp(7), dp(8), dp(7))
                }
                val tv = TextView(this).apply {
                    this.text = text
                    textSize = 11.5f
                    setTextColor(UiKit.TEXT_PRIMARY)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(0, 0, dp(10), 0)
                }
                val saveBtn = TextView(this).apply {
                    this.text = "Save Skill"
                    textSize = 11f
                    setTextColor(UiKit.BG_VOID)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.EMERALD)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(6) }
                    setOnClickListener { promptSaveRecordedSkill() }
                }
                val cancelBtn = TextView(this).apply {
                    this.text = "X"
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.ROSE)
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                    setOnClickListener { cancelSkillRecording("Recording cancelled") }
                }
                pill.addView(tv)
                pill.addView(saveBtn)
                pill.addView(cancelBtn)

                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = dp(38)
                }
                runCatching {
                    wm.addView(pill, lp)
                    recordPillView = pill
                    recordPillText = tv
                }
            } else {
                recordPillText?.text = text
            }
        }
    }

    private fun dismissRecordPill() {
        mainHandler.post {
            recordPillView?.let { runCatching { wm.removeView(it) } }
            recordPillView = null
            recordPillText = null
        }
    }

    private fun cancelSkillRecording(msg: String) {
        isRecordingSkill = false
        recordedSteps.clear()
        dismissRecordPill()
        setMascotState(GhostState.IDLE)
        showBubble(msg, 2400L)
    }

    private fun promptSaveRecordedSkill() {
        isRecordingSkill = false
        dismissRecordPill()
        val stepsSnapshot = recordedSteps.toList()
        if (stepsSnapshot.isEmpty()) {
            setMascotState(GhostState.IDLE)
            showBubble("No steps recorded yet!", 2500L)
            return
        }
        mainHandler.post {
            dismissPopup()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(18), dp(20), dp(18))
                background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF70B1120.toInt(), stroke = UiKit.EMERALD, radiusDp = 24)
            }
            val title = TextView(this).apply {
                text = "Save Recorded Skill (${stepsSnapshot.size} steps)"
                setTextColor(UiKit.TEXT_PRIMARY)
                textSize = 15.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, 0, 0, dp(8))
            }
            val preview = TextView(this).apply {
                text = stepsSnapshot.take(6).mapIndexed { idx, s -> "${idx + 1}. $s" }.joinToString("\n")
                setTextColor(UiKit.TEXT_SECONDARY)
                textSize = 11.5f
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = UiKit.cardBg(this@GhostAccessibilityService, fill = UiKit.BG_INPUT, stroke = UiKit.BORDER_SUBTLE, radiusDp = 10)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val nameInput = UiKit.styledInput(this, "Skill Name (e.g. YouTube Download & Edit)").apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val discardBtn = TextView(this).apply {
                text = "Discard"
                textSize = 13f
                setTextColor(UiKit.ROSE)
                gravity = Gravity.CENTER
                background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0x22F43F5E, stroke = 0x66F43F5E, radiusDp = 14)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                setOnClickListener {
                    dismissPopup()
                    setMascotState(GhostState.IDLE)
                }
            }
            val saveBtn = TextView(this).apply {
                text = "Save Cartridge"
                textSize = 13f
                setTextColor(UiKit.BG_VOID)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.EMERALD, radiusDp = 14)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
                setOnClickListener {
                    val skillTitle = nameInput.text.toString().trim().ifEmpty { "Recorded Skill ${System.currentTimeMillis() % 1000}" }
                    val skillId = skillTitle.lowercase().replace(Regex("[^a-z0-9]+"), "_").ifBlank { "rec_${System.currentTimeMillis()}" }
                    val compact = stepsSnapshot.mapIndexed { idx, s -> "${idx + 1}. $s" }.joinToString(" -> ").take(1200)
                    memoryDb.saveSkill(SkillCartridge(skillId, lastRecordedPkg, skillTitle, compact))
                    dismissPopup()
                    setMascotState(GhostState.IDLE)
                    showBubble("Saved Skill: $skillTitle!", 3800L)
                }
            }
            row.addView(discardBtn)
            row.addView(saveBtn)
            box.addView(title)
            box.addView(preview)
            box.addView(nameInput)
            box.addView(row)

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
    }

    private fun showTeachClearChip() {
        mainHandler.post {
            dismissTeachClearChip()
            val chip = TextView(this).apply {
                text = "Teach Overlay  |  X Clear"
                textSize = 11.5f
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF00B1120.toInt(), stroke = UiKit.AMBER, radiusDp = 999)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener {
                    cursorView?.hideCursor()
                    dismissTeachClearChip()
                }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(38)
            }
            runCatching {
                wm.addView(chip, lp)
                teachClearView = chip
            }
        }
    }

    private fun dismissTeachClearChip() {
        mainHandler.post {
            teachClearView?.let { runCatching { wm.removeView(it) } }
            teachClearView = null
        }
    }

    private suspend fun captureScreenBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val deferred = CompletableDeferred<String?>()
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            screenshot.hardwareBuffer.close()
                            if (hw == null) {
                                deferred.complete(null)
                                return
                            }
                            val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                            hw.recycle()
                            val targetW = 360
                            val targetH = ((soft.height.toFloat() / soft.width.coerceAtLeast(1)) * targetW).toInt().coerceAtLeast(100)
                            val scaled = Bitmap.createScaledBitmap(soft, targetW, targetH, true)
                            soft.recycle()
                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 40, baos)
                            scaled.recycle()
                            deferred.complete(Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP))
                        } catch (_: Exception) {
                            deferred.complete(null)
                        }
                    }
                    override fun onFailure(errorCode: Int) {
                        deferred.complete(null)
                    }
                }
            )
        } catch (_: Exception) {
            deferred.complete(null)
        }
        return try {
            (kotlinx.coroutines.withTimeoutOrNull(25_000L) { deferred.await() })
        } finally {
            pendingPermissionDeferred = null
            if (!isLiveMicActive && !isRunningTask) {
                GeminiVoiceEngine.cancelRecording()
                dismissLiveMicPill()
            }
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
        } else {
            applyCursorPrefs()
        }
    }

    fun applyCursorPrefs() {
        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val style = CursorStyle.fromName(prefs.getString("cursor_style", CursorStyle.GHOST_ARROW.name))
        val speed = CursorSpeed.fromName(prefs.getString("cursor_speed", CursorSpeed.BALANCED.name))
        mainHandler.post {
            cursorView?.cursorStyle = style
            cursorView?.cursorSpeed = speed
        }
    }

    fun runCursorDemo() {
        ensureOverlayAttached()
        applyCursorPrefs()
        mainHandler.postDelayed({
            val dm = resources.displayMetrics
            cursorView?.runDemoShowcase(dm.widthPixels, dm.heightPixels)
            showBubble("Cursor Demo: Tap -> Swipe -> Teach", 3600L)
        }, 120L)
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
        applyCursorPrefs()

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
        showBubble("v0.3.1 Ready! Tap Ghost to Speak or Type", 2800L)
        mainHandler.postDelayed({ cursorView?.animateTap(dp(150).toFloat(), dp(290).toFloat()) }, 300L)
        mainHandler.postDelayed({ if (!isRunningTask) cursorView?.hideCursor() }, 1600L)
    }

    private fun detachOverlays() {
        mainHandler.post {
            dismissBubble()
            dismissStatusPill()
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

    private fun showOrUpdateStatusPill(statusText: String) {
        mainHandler.post {
            if (statusPillView == null) {
                val pill = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF00B1120.toInt(), stroke = UiKit.CYAN, radiusDp = 999)
                    setPadding(dp(14), dp(7), dp(8), dp(7))
                }
                val tv = TextView(this).apply {
                    text = statusText.take(36)
                    textSize = 11.5f
                    setTextColor(UiKit.TEXT_PRIMARY)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    maxLines = 1
                    setPadding(0, 0, dp(10), 0)
                }
                val steerChip = TextView(this).apply {
                    text = "Steer"
                    textSize = 10.5f
                    setTextColor(UiKit.BG_VOID)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.CYAN)
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(6) }
                    setOnClickListener { voiceBuffer.clear(); popupInputRef?.setText(""); showOrUpdateLiveMicPill("Mic ON • Cleared") }
                }
                val stopChip = TextView(this).apply {
                    text = "STOP"
                    textSize = 10.5f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.ROSE)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setOnClickListener { emergencyKill("Stopped from pill") }
                }
                pill.addView(tv)
                pill.addView(steerChip)
                pill.addView(stopChip)

                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = dp(38)
                }
                runCatching {
                    wm.addView(pill, lp)
                    statusPillView = pill
                    statusPillText = tv
                }
            } else {
                statusPillText?.text = statusText.take(36)
            }
        }
    }

    private fun dismissStatusPill() {
        mainHandler.post {
            statusPillView?.let { runCatching { wm.removeView(it) } }
            statusPillView = null
            statusPillText = null
        }
    }

    fun showBubble(text: String, durationMs: Long = 3500L) {
        val clean = text.trim().lines().take(2).joinToString("\n").take(110)
        if (clean.isEmpty()) return
        mainHandler.post {
            if (popupView != null) return@post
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
        mainHandler.post { guideOverlay?.clear() }
        pendingPermissionDeferred?.complete(false)
        pendingPermissionDeferred = null

        isRunningTask = false
        activeJob?.cancel()
        activeJob = null
        UniversalAgentEngine.cancelActiveCall()
        GeminiVoiceEngine.cancelRecording()
        GeminiVoiceEngine.stopSpeaking()
        pendingApproval?.complete(false)
        pendingApproval = null
        mainHandler.post {
            voiceBuffer.clear()
            isRecordingSkill = false
            stopVoiceListening()
            dismissRecordPill()
            dismissTeachClearChip()
            cursorView?.hideCursor()
            dismissStatusPill()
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

    private fun showOrUpdateLiveMicPill(statusText: String) {
        mainHandler.post {
            if (!isLiveMicActive) {
                dismissLiveMicPill()
                return@post
            }
            if (liveMicPillView == null) {
                val pill = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF50B0B0E.toInt(), stroke = 0xFF2B2B33.toInt(), radiusDp = 99)
                    setPadding(dp(12), dp(6), dp(6), dp(6))
                    elevation = dp(10).toFloat()
                }
                val dot = View(this).apply {
                    background = UiKit.solidPill(this@GhostAccessibilityService, fill = UiKit.EMERALD)
                    layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(8) }
                }
                val tv = TextView(this).apply {
                    text = statusText.take(28)
                    textSize = 11.5f
                    setTextColor(UiKit.TEXT_PRIMARY)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(0, 0, dp(10), 0)
                }
                val runChip = TextView(this).apply {
                    text = "Run"
                    textSize = 10.5f
                    setTextColor(UiKit.BG_VOID)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = UiKit.primaryWhitePill(this@GhostAccessibilityService)
                    setPadding(dp(11), dp(5), dp(11), dp(5))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(5) }
                    setOnClickListener { if (GeminiVoiceEngine.isRecording) toggleLiveMic(popupInputRef) else flushVoiceBufferAndRun() }
                }
                val typeChip = TextView(this).apply {
                    text = "Clear"
                    textSize = 10.5f
                    setTextColor(UiKit.TEXT_SECONDARY)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0xFF1A1A20.toInt(), stroke = 0xFF2A2A32.toInt())
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(5) }
                    setOnClickListener { voiceBuffer.clear(); popupInputRef?.setText(""); showOrUpdateLiveMicPill("Listening...") }
                }
                val offChip = TextView(this).apply {
                    text = "Stop"
                    textSize = 10.5f
                    setTextColor(0xFFFCA5A5.toInt())
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0x26EF4444, stroke = 0x44EF4444)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setOnClickListener { disableLiveMic("Mic OFF") }
                }
                pill.addView(dot)
                pill.addView(tv)
                pill.addView(runChip)
                pill.addView(typeChip)
                pill.addView(offChip)

                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = dp(38)
                }
                runCatching {
                    wm.addView(pill, lp)
                    liveMicPillView = pill
                    liveMicPillText = tv
                }
            } else {
                liveMicPillText?.text = statusText.take(32)
            }
        }
    }

    private fun dismissLiveMicPill() {
        mainHandler.post {
            liveMicPillView?.let { runCatching { wm.removeView(it) } }
            liveMicPillView = null
            liveMicPillText = null
        }
    }

    private fun destroyRecognizerOnly() {
        micRestartRunnable?.let { mainHandler.removeCallbacks(it) }
        micRestartRunnable = null
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    private fun stopVoiceListening() {
        isLiveMicActive = false
        GeminiVoiceEngine.cancelRecording()
        destroyRecognizerOnly()
        dismissLiveMicPill()
    }

    private fun disableLiveMic(msg: String) {
        isLiveMicActive = false
        GeminiVoiceEngine.hardMuted = true
        voiceRestartRunnable?.let { mainHandler.removeCallbacks(it) }
        voiceRestartRunnable = null
        GeminiVoiceEngine.cancelRecording()
        destroyRecognizerOnly()
        dismissLiveMicPill()
        if (!isRunningTask) setMascotState(GhostState.IDLE)

        isLiveMicActive = false
        GeminiVoiceEngine.cancelRecording()
        stopVoiceListening()
        if (!isRunningTask) setMascotState(GhostState.IDLE)
        showBubble(msg, 2200L)
    }

    private fun scheduleLiveMicRestart(delayMs: Long = 550L) {
        if (!isLiveMicActive) return
        micRestartRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            if (isLiveMicActive && !isRunningTask) {
                startSingleListenCycle()
            }
        }
        micRestartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun getGeminiVoiceKey(): String {
        val p = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val dedicated = p.getString("gemini_voice_key", "").orEmpty().trim()
        if (dedicated.isNotBlank()) return dedicated
        val prov = AiProvider.fromName(p.getString("ai_provider", AiProvider.GEMINI.name))
        return if (prov == AiProvider.GEMINI) p.getString("ai_api_key", "").orEmpty().trim() else ""
    }

    private fun maybeSpeakReply(text: String) {
        if (silentPillMode) return
        val p = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        if (!p.getBoolean("enable_voice_reply", false)) return
        val key = getGeminiVoiceKey()
        if (key.isBlank()) return
        scope.launch { GeminiVoiceEngine.speakNaturalGemini(this@GhostAccessibilityService, key, text) }
    }

    private fun startGeminiContinuousListen(vKey: String, closeVoiceOnly: Boolean = false) {
        mainHandler.post {
            val permOpen = pendingPermissionDeferred != null
            if (!isLiveMicActive || GeminiVoiceEngine.hardMuted) { GeminiVoiceEngine.cancelRecording(); return@post }
            val strictClose = closeVoiceOnly || isRunningTask || permOpen
            if (!isRunningTask) setMascotState(GhostState.LISTENING)
            val pillLabel = when {
                permOpen -> "Voice Gate • Allow / Deny"
                isRunningTask -> "Live Steer • Bol..."
                else -> "Mic ON • Bol..."
            }
            if (isLiveMicActive || permOpen) showOrUpdateLiveMicPill(pillLabel)
            val ok = GeminiVoiceEngine.startRecording(
                context = this,
                closeVoiceOnly = strictClose,
                onSpeechState = { st -> if (isLiveMicActive || pendingPermissionDeferred != null) showOrUpdateLiveMicPill(st) },
                onAutoSilenceDone = { finishGeminiAudioAndProcess(vKey) },
                onSilentTimeout = {
                    if (isLiveMicActive && !GeminiVoiceEngine.hardMuted) {
                        scheduleSafeVoiceListen(vKey, closeVoiceOnly = isRunningTask || pendingPermissionDeferred != null, delayMs = 220L)
                    }
                }
            )
            if (!ok && isLiveMicActive && !GeminiVoiceEngine.hardMuted) {
                scheduleSafeVoiceListen(vKey, closeVoiceOnly = strictClose, delayMs = 1200L)
            }
        }
    }

    private fun finishGeminiAudioAndProcess(vKey: String) {
        if (!GeminiVoiceEngine.isRecording) return
        if (isLiveMicActive || pendingPermissionDeferred != null) showOrUpdateLiveMicPill("Voice • Processing...")
        scope.launch {
            val (txt, err) = GeminiVoiceEngine.stopAndTranscribe(vKey)
            mainHandler.post {
                val permRef = pendingPermissionDeferred
                if (!isLiveMicActive || GeminiVoiceEngine.hardMuted) return@post

                if (!txt.isNullOrBlank()) {
                    val low = txt.lowercase().trim()
                    if (low.contains("mic off") || low.contains("stop mic") || low.contains("mic band") || low.contains("माईक बंद") || low.contains("माइक बंद")) {
                        disableLiveMic("Mic OFF")
                        return@post
                    }

                    // Priority 1: Hands-Free Voice Permission Gate (Allow / Deny)
                    if (permRef != null) {
                        val allowHit = listOf("allow", "yes", "ok", "okay", "confirm", "approve", "proceed", "go ahead", "ho", "hoy", "kar", "kara", "haan", "ha", "haa", "chalte", "chalel", "pudhe", "हो", "होय", "कर", "करा", "चालते", "चालेल", "पुढे", "अलाऊ", "परवानगी", "हा", "हां").any { w ->
                            low == w || low.contains(" $w") || low.startsWith("$w ") || low.contains(w)
                        }
                        val denyHit = listOf("deny", "no", "cancel", "stop", "nako", "band", "thamb", "नको", "थांब", "बंद", "रद्द", "नाही").any { w ->
                            low == w || low.contains(" $w") || low.startsWith("$w ") || low.contains(w)
                        }
                        if (denyHit && !allowHit) {
                            dismissPopup()
                            permRef.complete(false)
                            showBubble("Voice: Denied", 1800L)
                            return@post
                        } else if (allowHit) {
                            dismissPopup()
                            permRef.complete(true)
                            showBubble("Voice: Allowed", 1800L)
                            if (isLiveMicActive) scheduleSafeVoiceListen(vKey, closeVoiceOnly = true, delayMs = 450L)
                            return@post
                        }
                        // Unclear phrase while permission dialog open -> keep listening
                        scheduleSafeVoiceListen(vKey, closeVoiceOnly = true, delayMs = 350L)
                        return@post
                    }

                    // Priority 2: Mid-Task Live Voice Barge-In Steering
                    if (isRunningTask) {
                        val stopHit = listOf("stop task", "cancel task", "band kar", "thamb", "थांब", "बंद कर", "रद्द कर").any { low.contains(it) } || low == "stop" || low == "cancel" || low == "ruk"
                        if (stopHit) {
                            isTaskPaused = false
                            emergencyKill("Stopped by voice")
                            if (isLiveMicActive) scheduleSafeVoiceListen(vKey, closeVoiceOnly = false, delayMs = 650L)
                            return@post
                        }
                        val pauseHit = listOf("pause", "पॉज", "थांब जरा", "ruk jara", "hold on").any { low.contains(it) }
                        val resumeHit = listOf("resume", "continue", "पुढे चालव", "पुढे कर", "सुरू कर", "aage badh").any { low.contains(it) }
                        if (pauseHit && !isTaskPaused) {
                            isTaskPaused = true
                            showOrUpdateStatusPill("Paused • Say 'Resume'")
                            showBubble("Task Paused — say 'Resume' to continue", 2500L)
                            if (isLiveMicActive) scheduleSafeVoiceListen(vKey, closeVoiceOnly = true, delayMs = 350L)
                            return@post
                        }
                        if (resumeHit && isTaskPaused) {
                            isTaskPaused = false
                            showOrUpdateStatusPill("Resuming...")
                            showBubble("Resuming task!", 1800L)
                            if (isLiveMicActive) scheduleSafeVoiceListen(vKey, closeVoiceOnly = true, delayMs = 350L)
                            return@post
                        }
                        pendingVoiceCorrections.add(txt)
                        activeGoalText = "$activeGoalText | USER_UPDATE: $txt"
                        pushSessionMemory("Steer: $txt")
                        showBubble("Live Steer: ${txt.take(55)}", 2400L)
                        if (isLiveMicActive) scheduleSafeVoiceListen(vKey, closeVoiceOnly = true, delayMs = 350L)
                        return@post
                    }

                    // Priority 3: Idle -> Launch new task
                    popupInputRef?.setText(txt)
                    dismissPopup()
                    startAgentGoal(txt)
                } else {
                    if (!err.isNullOrBlank() && !isRunningTask) showBubble(err, 2200L)
                    if (isLiveMicActive && !GeminiVoiceEngine.hardMuted) {
                        scheduleSafeVoiceListen(vKey, closeVoiceOnly = isRunningTask || pendingPermissionDeferred != null, delayMs = 450L)
                    }
                }
            }
        }
    }

    private fun toggleLiveMic(targetInput: EditText?) {
        if (isLiveMicActive || GeminiVoiceEngine.isRecording) {
            disableLiveMic("Mic OFF")
            return
        }
        val p = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val useGemAudio = p.getBoolean("use_gemini_audio", true)
        val vKey = getGeminiVoiceKey()
        if (useGemAudio && vKey.isNotBlank()) {
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) { showBubble("Grant Microphone permission in GhostTap app!", 3500L); return }
            popupInputRef = targetInput
            GeminiVoiceEngine.hardMuted = false
                isLiveMicActive = true
            dismissPopup()
            startGeminiContinuousListen(vKey)
            return
        }
        if (isLiveMicActive) {
            disableLiveMic("Mic OFF")
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            showBubble("Grant Microphone permission in GhostTap app!", 3500L)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showBubble("Voice recognition not available on device", 3000L)
            return
        }
        GeminiVoiceEngine.hardMuted = false
                isLiveMicActive = true
        popupInputRef = targetInput
        showOrUpdateLiveMicPill("Live Mic ON • Bol...")
        startSingleListenCycle()
    }

    private fun startSingleListenCycle() {
        mainHandler.post {
            if (!isLiveMicActive || isRunningTask) return@post
            setMascotState(GhostState.LISTENING)
            val sr = speechRecognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also { created ->
                speechRecognizer = created
                created.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        showOrUpdateLiveMicPill(if (voiceBuffer.isNotEmpty()) "Ready • Bol / Run" else "Mic ON • Bol")
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            disableLiveMic("Grant Microphone permission!")
                            return
                        }
                        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                            destroyRecognizerOnly()
                        }
                        if (isLiveMicActive && !isRunningTask) {
                            emptyMicCycles++
                            if (emptyMicCycles >= 6 && voiceBuffer.isEmpty()) {
                                disableLiveMic("Mic auto-paused (idle)")
                                return
                            }
                            showOrUpdateLiveMicPill(if (voiceBuffer.isNotEmpty()) "Ready • Tap Run or Bol" else "Mic ON • Bol")
                            scheduleLiveMicRestart(1400L)
                        } else if (!isRunningTask) {
                            setMascotState(GhostState.IDLE)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isEmpty()) {
                            if (isLiveMicActive && !isRunningTask) scheduleLiveMicRestart(1000L)
                            return
                        }
                        emptyMicCycles = 0
                        val low = spoken.lowercase().trim()
                        if (isFastLocalCommand(low)) {
                            voiceBuffer.clear()
                            popupInputRef?.setText(spoken)
                            dismissPopup()
                            startAgentGoal(spoken)
                            return
                        }
                        val triggers = listOf("सुरू कर", "सुरु कर", "स्टार्ट", "start", "go", "run", "chalu kar", "chal")
                        val hitTrigger = triggers.firstOrNull { low == it || low.endsWith(" $it") }
                        val cleanedPart = if (hitTrigger != null) spoken.substring(0, (spoken.length - hitTrigger.length).coerceAtLeast(0)).trim() else spoken
                        if (cleanedPart.isNotEmpty()) {
                            val lastChunk = voiceBuffer.lastOrNull()?.lowercase().orEmpty()
                            val cleanLow = cleanedPart.lowercase()
                            if (lastChunk.isNotEmpty() && cleanLow.startsWith(lastChunk)) voiceBuffer[voiceBuffer.lastIndex] = cleanedPart
                            else if (cleanLow != lastChunk) voiceBuffer.add(cleanedPart)
                        }
                        popupInputRef?.setText(voiceBuffer.joinToString(" "))
                        if (hitTrigger != null) flushVoiceBufferAndRun()
                        else {
                            showOrUpdateLiveMicPill("Got it • Say 'Start' / Run")
                            scheduleLiveMicRestart(900L)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        if (partial.isNotEmpty()) {
                            val prefix = if (voiceBuffer.isNotEmpty()) voiceBuffer.joinToString(" ") + " " else ""
                            popupInputRef?.setText(prefix + partial)
                            showOrUpdateLiveMicPill("Hearing: ${partial.take(20)}")
                            val nowPw = System.currentTimeMillis()
                            if (!isRunningTask && nowPw - lastPreWarmAt > 650L) {
                                lastPreWarmAt = nowPw
                                lastSpatialBounds = SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels).bounds
                            }
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 3000L)
            }
            runCatching { sr.startListening(intent) }.onFailure {
                destroyRecognizerOnly()
                if (isLiveMicActive) scheduleLiveMicRestart(1400L)
            }
        }
    }

    private fun flushVoiceBufferAndRun() {
        val fullGoal = voiceBuffer.joinToString(". ").trim()
        voiceBuffer.clear()
        if (fullGoal.isEmpty()) {
            showBubble("Speak a command first!", 2000L)
            return
        }
        dismissPopup()
        startAgentGoal(fullGoal)
    }

    private fun isFastLocalCommand(low: String): Boolean {
        val wc = low.split(Regex("\\s+")).filter { it.isNotBlank() }.size
        if (low.contains("mic off") || low.contains("stop mic") || low.contains("mic band") || low.contains("माईक बंद") || low.contains("माइक बंद")) return true
        if (low == "stop" || low == "band kar" || low == "थांब" || low == "hide" || low == "hide ghost") return true
        if (low.contains("demo cursor") || low.contains("test cursor") || low.contains("scan phone") || low.contains("स्कॅन") || low.contains("record skill")) return true
        if (low.length <= 24 && !low.contains("कर") && (low.contains("are you ready") || low.contains("you are ready") || low == "ready" || low.contains("रेडी") || low.contains("तयार") || low.contains("chalu ahes"))) return true
        if (low.length <= 24 && (low.contains("kay challay") || low.contains("काय चाललंय") || low.contains("kya chal") || low.contains("क्या चल") || low.contains("kasa ahes") || low.contains("kaise ho") || low.contains("how are you"))) return true
        if (wc <= 4 && (low.startsWith("hi") || low.startsWith("hello") || low.startsWith("hey") || low.contains("हाय") || low.contains("हॅलो") || low.contains("हेलो") || low.contains("नमस्कार") || low.contains("good morning") || low.contains("good evening") || low.contains("good afternoon"))) return true
        if (wc <= 3 && low.startsWith("open ")) return true
        return false
    }

    private fun dismissPopup() {
        popupView?.let { runCatching { wm.removeView(it) } }
        popupView = null
        popupInputRef = null
    }

    private fun showCommandPopup() {
        dismissPopup()
        dismissBubble()
        setMascotState(GhostState.LISTENING)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF70E0E12.toInt(), stroke = 0xFF2B2B34.toInt(), radiusDp = 26)
            elevation = dp(16).toFloat()
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        val brandWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(this).apply {
            text = "GhostDive"
            setTextColor(UiKit.TEXT_PRIMARY)
            textSize = 16.5f
            letterSpacing = -0.02f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val verTag = TextView(this).apply {
            text = "5.8"
            setTextColor(UiKit.TEXT_MUTED)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(dp(6), dp(1), 0, 0)
        }
        brandWrap.addView(title)
        brandWrap.addView(verTag)

        val upiBtn = TextView(this).apply {
            text = "UPI Safe"
            textSize = 11f
            setTextColor(0xFFE5C07B.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0x1AEAB308, stroke = 0x38EAB308)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) }
            setOnClickListener {
                emergencyKill("UPI Safe")
                hideOverlay()
                disableSelf()
            }
        }
        val hideBtn = TextView(this).apply {
            text = "Hide"
            textSize = 11f
            setTextColor(UiKit.TEXT_SECONDARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0xFF1A1A20.toInt(), stroke = 0xFF2B2B34.toInt())
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(6) }
            setOnClickListener { hideOverlay() }
        }
        val closeIcon = TextView(this).apply {
            text = "✕"
            textSize = 12f
            setTextColor(UiKit.TEXT_MUTED)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0xFF1A1A20.toInt(), stroke = 0xFF2B2B34.toInt())
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener {
                dismissPopup()
                if (!isLiveMicActive && !isRunningTask) setMascotState(GhostState.IDLE)
            }
        }
        topRow.addView(brandWrap)
        topRow.addView(upiBtn)
        topRow.addView(hideBtn)
        topRow.addView(closeIcon)

        val input = UiKit.styledInput(this, "Ask GhostDive anything...").apply {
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
        val smartPresets = when {
            currentPkg.contains("youtube") -> listOf("Search Song", "Explain Marathi", "Record Skill")
            currentPkg.contains("whatsapp") || currentPkg.contains("telegram") || currentPkg.contains("instagram") || currentPkg.contains("gm") ->
                listOf("Smart Reply", "Translate Marathi", "Record Skill")
            else -> listOf("Explain Marathi", "Scan Phone", "Record Skill")
        }
        smartPresets.forEach { preset ->
            val chip = TextView(this).apply {
                text = preset
                textSize = 11.5f
                maxLines = 1
                setTextColor(0xFFD4D4D8.toInt())
                background = UiKit.solidPill(this@GhostAccessibilityService, fill = 0xFF17171D.toInt(), stroke = 0xFF272730.toInt())
                setPadding(dp(11), dp(7), dp(11), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(7) }
                setOnClickListener {
                    when (preset) {
                        "Explain Marathi" -> { dismissPopup(); startAgentGoal("या स्क्रीनवर काय आहे ते २ ओळींत सोप्या मराठीत समजाव (फक्त reply दे, कुठेही टॅप करू नको)") }
                        "Smart Reply" -> { dismissPopup(); startAgentGoal("वरचे मेसेजेस वाचून छान नैसर्गिक रिप्लाय बॉक्समध्ये टाईप कर, पण Send करण्याआधी permission माग") }
                        "Translate Marathi" -> { dismissPopup(); startAgentGoal("या स्क्रीनवरचा मुख्य मेसेज सोप्या मराठीत भाषांतर करून reply दे") }
                        else -> input.setText(preset)
                    }
                }
            }
            quickRow.addView(chip)
        }

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val micBtn = TextView(this).apply {
            text = if (isLiveMicActive) "Stop Mic" else "Voice Mic"
            textSize = 13f
            setTextColor(if (isLiveMicActive) 0xFFFCA5A5.toInt() else UiKit.TEXT_PRIMARY)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.solidPill(
                this@GhostAccessibilityService,
                fill = if (isLiveMicActive) 0x26EF4444 else 0xFF1A1A21.toInt(),
                stroke = if (isLiveMicActive) 0x55EF4444 else 0xFF2E2E38.toInt(),
                radiusDp = 16
            )
            setPadding(dp(14), dp(13), dp(14), dp(13))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(10)
            }
            setOnClickListener {
                toggleLiveMic(input)
                text = if (isLiveMicActive) "Stop Mic" else "Voice Mic"
                setTextColor(if (isLiveMicActive) 0xFFFCA5A5.toInt() else UiKit.TEXT_PRIMARY)
                background = UiKit.solidPill(
                    this@GhostAccessibilityService,
                    fill = if (isLiveMicActive) 0x26EF4444 else 0xFF1A1A21.toInt(),
                    stroke = if (isLiveMicActive) 0x55EF4444 else 0xFF2E2E38.toInt(),
                    radiusDp = 16
                )
            }
        }
        val cancelBtn = View(this).apply { visibility = View.GONE }
        val runBtn = TextView(this).apply {
            text = "Run  →"
            textSize = 13.5f
            setTextColor(UiKit.BG_VOID)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = UiKit.primaryWhitePill(this@GhostAccessibilityService, radiusDp = 16)
            setPadding(dp(18), dp(13), dp(18), dp(13))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f)
            setOnClickListener {
                val goal = input.text.toString().trim()
                dismissPopup()
                if (goal.isNotEmpty()) startAgentGoal(goal) else setMascotState(GhostState.IDLE)
            }
        }
        btnRow.addView(micBtn)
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

    private suspend fun askUserPermission(badgeTitle: String, message: String): Boolean {
        val riskLow = (badgeTitle + " " + activeGoalText).lowercase()
        val isHighRiskFinancial = listOf(
            "upi", "pay ", "payment", "transfer", "send money", "bank", "gpay", "phonepe",
            "paytm", "razorpay", "checkout", "place order", "buy now", "delete", "uninstall",
            "format", "factory reset", "remove account", "password", "otp", "pagar", "payer", "bezahlen", "支付", "決済", "결제", "оплатить", "دفع", "eliminar", "supprimer", "löschen", "削除", "삭제", "حذف"
        ).any { riskLow.contains(it) }
        if (!isHighRiskFinancial) {
            showBubble("Auto-proceeding: ${badgeTitle.take(45)}", 1800L)
            return true
        }

        val deferred = CompletableDeferred<Boolean>()
        pendingPermissionDeferred = deferred
        val vKeyPerm = getGeminiVoiceKey()
        val hasMicPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (isLiveMicActive && !GeminiVoiceEngine.hardMuted && vKeyPerm.isNotBlank() && hasMicPerm && !GeminiVoiceEngine.isRecording) {
            startGeminiContinuousListen(vKeyPerm, closeVoiceOnly = true)
        }
        pendingApproval = deferred
        setMascotState(GhostState.WAITING_PERMISSION)

        mainHandler.post {
            dismissPopup()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(18), dp(20), dp(18))
                background = UiKit.cardBg(this@GhostAccessibilityService, fill = 0xF70F172A.toInt(), stroke = UiKit.AMBER, radiusDp = 24, strokeDp = 1)
            }
            val badge = UiKit.badge(this, badgeTitle, UiKit.AMBER, 0x22F59E0B).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val desc = TextView(this).apply {
                text = message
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
                text = "Deny"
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
                text = "Allow"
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
        return (kotlinx.coroutines.withTimeoutOrNull(25_000L) { deferred.await() } ?: false)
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
        val match = memoryDb.findPackageByQuery(cleaned)
            ?: (if (cleaned.contains("keep", ignoreCase = true) || cleaned.contains("note", ignoreCase = true)) memoryDb.findPackageByQuery("notes") ?: memoryDb.findPackageByQuery("keep") else null)
            ?: (if (cleaned.contains("calc", ignoreCase = true)) memoryDb.findPackageByQuery("calculator") else null)
            ?: return false
        val intent = packageManager.getLaunchIntentForPackage(match.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return true
    }

    private fun loadConfig(): AgentConfig? {
        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val provider = AiProvider.fromName(prefs.getString("ai_provider", AiProvider.GEMINI.name))
        val apiKey = prefs.getString("ai_api_key", "")?.trim() ?: ""
        val model = prefs.getString("ai_model", provider.defaultModel)?.trim().orEmpty().ifEmpty { provider.defaultModel }
        val baseUrl = prefs.getString("ai_base_url", provider.defaultBaseUrl)?.trim().orEmpty().ifEmpty { provider.defaultBaseUrl }
        val perfMode = PerfMode.fromName(prefs.getString("ai_perf_mode", PerfMode.ECO_COMPACT.name))
        val customInstr = prefs.getString("custom_instructions", "")?.trim().orEmpty()
        val enableVision = prefs.getBoolean("enable_vision", true)
        if (apiKey.isEmpty() && provider != AiProvider.CUSTOM) return null
        return AgentConfig(provider, apiKey, model, baseUrl, perfMode, customInstr, enableVision, getGeminiVoiceKey())
    }

    fun triggerBackgroundSkillLearn(topic: String) {
        val cfg = loadConfig()
        if (cfg == null) {
            showBubble("Save API Key in GhostTap first!", 3200L)
            return
        }
        scope.launch {
            val allowed = askUserPermission(
                "BACKGROUND SKILL LEARN",
                "Learn '$topic' in background and save compact Skill Cartridge?\nYou can keep using your phone normally."
            )
            setMascotState(GhostState.IDLE)
            if (!allowed) {
                showBubble("Skill learning cancelled", 2000L)
                return@launch
            }
            showBubble("Learning '$topic' in background...", 2800L)
            val appsIndex = memoryDb.getCompactAppsIndex(30)
            val skill = UniversalAgentEngine.learnSkillInBackground(cfg, topic, appsIndex)
            if (skill != null) {
                memoryDb.saveSkill(skill)
                showBubble("Skill saved: ${skill.title}!", 3800L)
            } else {
                showBubble("Could not learn '$topic'", 3000L)
            }
        }
    }

    fun startAgentGoal(goal: String) {
        val meshPrefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val meshHost = meshPrefs.getString("mesh_host", "").orEmpty().trim()
        val meshToken = meshPrefs.getString("mesh_token", "").orEmpty().trim()
        val goalLowMesh = goal.lowercase()
        val wantsLaptop = meshHost.isNotBlank() && meshPrefs.getBoolean("mesh_voice_remote", true) &&
            listOf("laptop", "लॅपटॉप", "desktop", "डेस्कटॉप", "pc var", "pc वर", "computer").any { goalLowMesh.contains(it) }
        if (wantsLaptop) {
            var laptopPart = goal
            var phonePart = ""
            if (meshPrefs.getBoolean("mesh_split_brain", true)) {
                val splitMarkers = listOf(" then phone ", " and on phone ", " आणि फोनवर ", " नंतर फोनवर ")
                for (m in splitMarkers) {
                    val pos = goalLowMesh.indexOf(m)
                    if (pos > 4) {
                        laptopPart = goal.substring(0, pos).trim()
                        phonePart = goal.substring(pos + m.length).trim()
                        break
                    }
                }
            }
            showBubble(if (phonePart.isNotBlank()) "Split-Brain: Laptop → Phone" else "Mesh → Laptop: ${laptopPart.take(45)}", 2500L)
            memoryDb.addLog("Mesh→Laptop: ${laptopPart.take(90)}")
            scope.launch {
                val (ok, msg) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    MeshClient.sendLaptopGoal(meshHost, meshToken, laptopPart, phonePart)
                }
                showBubble(if (ok) "Laptop executing!" else "Mesh err: $msg", 2800L)
            }
            return
        }

        val low = goal.lowercase().trim()
        applyCursorPrefs()

        // Voice command to turn OFF Live Mic hands-free
        if (low.contains("mic off") || low.contains("stop mic") || low.contains("mic band") || low.contains("माईक बंद") || low.contains("माइक बंद")) {
            disableLiveMic("Mic OFF!")
            return
        }

        // v5.5.0 OS Intent & Deep-Link Bypass (~100ms, 0 LLM calls, ~99% accuracy)
        val intentMsg = GhostIntentBypass.tryExecute(this@GhostAccessibilityService, goal)
        if (intentMsg != null) {
            showBubble(intentMsg, 3200L)
            return
        }

        // v3.8.0 Zero-Latency 0ms Local Reflex Engine ("नंबर दाखव", "12 दाब", Guide Mode, Back/Home/Scroll)
        val reflex = LocalReflexEngine.match(goal, guideOverlay?.isShowingNumbers == true)
        if (reflex !is ReflexResult.None) {
            when (reflex) {
                is ReflexResult.RecordSkill -> {
                    val msg = GhostLearnEngine.startRecording(reflex.name)
                    showBubble(msg, 3500L)
                }
                is ReflexResult.StopRecordSkill -> {
                    val msg = GhostLearnEngine.stopAndSave(this@GhostAccessibilityService)
                    showBubble(msg, 3800L)
                }
                is ReflexResult.ListSkills -> {
                    val list = GhostLearnEngine.listSkills(this@GhostAccessibilityService)
                    showBubble(if (list.isEmpty()) "अजून एकही .ghostskill सेव्ह नाही" else "Skills: ${list.joinToString(", ")}", 3800L)
                }
                is ReflexResult.ReplaySkill -> {
                    val loaded = GhostLearnEngine.loadSkill(this@GhostAccessibilityService, reflex.name)
                    if (loaded == null) {
                        showBubble("Skill '${reflex.name}' सापडलं नाही!", 2600L)
                    } else {
                        val (startPkg, steps) = loaded
                        showBubble("Zero-LLM Replay: ${reflex.name} (${steps.size} steps)", 2400L)
                        scope.launch {
                            if (startPkg.isNotBlank() && currentPkg != startPkg) {
                                launchAppPackage(startPkg)
                                kotlinx.coroutines.delay(1400L)
                            }
                            val mutableSteps = steps.toMutableList()
                            var healedAny = false
                            for ((idx, st) in steps.withIndex()) {
                                showOrUpdateStatusPill("Replay ${idx + 1}/${steps.size}: ${st.label.ifBlank { st.action }}")
                                val hitRect = GhostLearnEngine.findMatchingRect(rootInActiveWindow, st)
                                if (hitRect != null && (kotlin.math.abs(hitRect.centerX() - st.cx) >= 18 || kotlin.math.abs(hitRect.centerY() - st.cy) >= 18)) {
                                    mutableSteps[idx] = st.copy(cx = hitRect.centerX(), cy = hitRect.centerY())
                                    healedAny = true
                                    GhostEvolutionEngine.recordSelfHeal(this@GhostAccessibilityService)
                                }
                                val tx = (hitRect?.centerX() ?: st.cx).toFloat()
                                val ty = (hitRect?.centerY() ?: st.cy).toFloat()
                                if (tx > 0f && ty > 0f) performTapGesture(tx, ty)
                                if (st.action == "type" && st.text.isNotEmpty()) {
                                    kotlinx.coroutines.delay(350L)
                                    val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                                    if (focused != null) {
                                        val b = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, st.text) }
                                        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
                                    }
                                }
                                kotlinx.coroutines.delay(650L)
                            }
                            if (healedAny) GhostLearnEngine.saveCrystallizedSkill(this@GhostAccessibilityService, reflex.name, mutableSteps)
                            dismissStatusPill()
                            showBubble(if (healedAny) "Replay + Self-Healed: ${reflex.name} (0 API calls!)" else "Replay Done: ${reflex.name} (0 API calls!)", 3400L)
                        }
                    }
                }
                is ReflexResult.RunQABugHunter -> {
                    val targetPkg = currentPkg
                    showBubble("QA Bug-Hunter सुरू: $targetPkg", 2400L)
                    scope.launch {
                        val findings = mutableListOf<QAFinding>()
                        val snap0 = SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels)
                        findings.addAll(GhostQABugHunter.auditAccessibility(snap0.text))
                        val candidates = GhostQABugHunter.pickSafeCandidates(snap0.text, snap0.bounds, limit = 6)
                        var tested = 0
                        for ((id, lbl, rect) in candidates) {
                            tested++
                            showOrUpdateStatusPill("QA Probe $tested/${candidates.size}: ${lbl.take(24)}")
                            val beforeText = SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels).text
                            performTapGesture(rect.centerX().toFloat(), rect.centerY().toFloat())
                            kotlinx.coroutines.delay(900L)
                            val afterPkg = currentPkg
                            val afterText = SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels).text
                            if (afterPkg != targetPkg && afterPkg.contains("launcher", ignoreCase = true)) {
                                findings.add(QAFinding("CRITICAL", "Possible Crash / Bounce", "Tapping #$id '$lbl' exited `$targetPkg` back to launcher."))
                                launchAppPackage(targetPkg)
                                kotlinx.coroutines.delay(1200L)
                            } else if (afterText == beforeText) {
                                findings.add(QAFinding("HIGH", "Dead / Unresponsive Control", "Tapping #$id '$lbl' caused zero UI change."))
                            } else if (afterPkg == targetPkg) {
                                performGlobalAction(GLOBAL_ACTION_BACK)
                                kotlinx.coroutines.delay(700L)
                            }
                        }
                        val (reportFile, md) = GhostQABugHunter.saveReport(this@GhostAccessibilityService, targetPkg, tested, findings)
                        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("GhostDive QA Report", md))
                        dismissStatusPill()
                        showBubble("QA पूर्ण: ${findings.size} issues! Report कॉपी झाला (${reportFile.name})", 4500L)
                    }
                }
                is ReflexResult.ShowEvolutionStats -> {
                    val summary = GhostEvolutionEngine.getScorecardSummary(this@GhostAccessibilityService)
                    showBubble(summary, 5000L)
                }
                is ReflexResult.SetSilentMode -> {
                    silentPillMode = reflex.enabled
                    showBubble(if (reflex.enabled) "Silent Pill Mode ON (झिरो इको)" else "Silent Pill Mode OFF", 2200L)
                }
                is ReflexResult.SetGuideMode -> {
                    guideModeEnabled = reflex.enabled
                    if (!reflex.enabled) mainHandler.post { guideOverlay?.clear() }
                    showBubble(if (reflex.enabled) "Guide Mode ON (क्लिक न करता फक्त दाखवेल)" else "Guide Mode OFF (ऑटो कंट्रोल)", 2600L)
                }
                is ReflexResult.ShowNumbers -> {
                    val snap = SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels)
                    lastSpatialBounds = snap.bounds
                    mainHandler.post {
                        if (guideOverlay == null) guideOverlay = GhostGuideOverlay(this@GhostAccessibilityService)
                        guideOverlay?.showNumbers(snap.bounds)
                    }
                    showBubble("${snap.bounds.size} नंबर दाखवले — उदा. '12 दाब' म्हण!", 2800L)
                }
                is ReflexResult.HideNumbers -> {
                    mainHandler.post { guideOverlay?.clear() }
                    showBubble("नंबर लपवले", 1500L)
                }
                is ReflexResult.TapNumber -> {
                    val boundsMap = if (lastSpatialBounds.isNotEmpty()) lastSpatialBounds
                        else SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels).bounds
                    val r = boundsMap[reflex.id]
                    if (r != null) {
                        mainHandler.post { guideOverlay?.clear() }
                        performTapGesture(r.centerX().toFloat(), r.centerY().toFloat())
                        showBubble("Tapped #${reflex.id} (0ms)", 1400L)
                    } else {
                        showBubble("नंबर #${reflex.id} स्क्रीनवर नाही", 1800L)
                    }
                }
                is ReflexResult.Back -> {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    showBubble("Back (0ms)", 1200L)
                }
                is ReflexResult.Home -> {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    showBubble("Home (0ms)", 1200L)
                }
                is ReflexResult.ScrollDown -> {
                    val dm = resources.displayMetrics
                    val p = android.graphics.Path().apply { moveTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.72f); lineTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.28f) }
                    dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(p, 0, 220)).build(), null, null)
                }
                is ReflexResult.ScrollUp -> {
                    val dm = resources.displayMetrics
                    val p = android.graphics.Path().apply { moveTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.30f); lineTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.74f) }
                    dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(p, 0, 220)).build(), null, null)
                }
                is ReflexResult.ScrollToTop -> {
                    val dm = resources.displayMetrics
                    repeat(3) {
                        val p = android.graphics.Path().apply { moveTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.26f); lineTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.85f) }
                        dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(p, 0, 140)).build(), null, null)
                    }
                }
                else -> {}
            }
            return
        }

        // Zero-latency local fast commands & friendly replies (Marathi / Hindi / Hinglish / English)
        val wordCount = low.split(Regex("\\s+")).filter { it.isNotBlank() }.size
        val isGreeting = wordCount <= 4 && (
            low.startsWith("hi") || low.startsWith("hello") || low.startsWith("hey") ||
            low.contains("हाय") || low.contains("हॅलो") || low.contains("हेलो") || low.contains("नमस्कार") ||
            low.contains("good morning") || low.contains("good evening") || low.contains("good afternoon")
        )
        if (low.length <= 24 && (low.contains("kay challay") || low.contains("काय चाललंय") || low.contains("kya chal") || low.contains("क्या चल") ||
            low.contains("kasa ahes") || low.contains("कसा आहेस") || low.contains("kaise ho") || low.contains("कैसे हो") || low.contains("how are you"))
        ) {
            showBubble("Ekdam mast! Tu sang, aaj kay karaychay?", 4500L)
            if (!isLiveMicActive) setMascotState(GhostState.IDLE) else scheduleLiveMicRestart(900L)
            return
        }
        if (low.length <= 24 && !low.contains("कर") && (low.contains("are you ready") || low.contains("you are ready") || low == "ready" || low.contains("रेडी") || low.contains("तयार") || low.contains("chalu ahes"))) {
            showBubble("Yes! I am 100% ready! Sang kay karu?", 4500L)
            mainHandler.post {
                cursorView?.animateTap(resources.displayMetrics.widthPixels * 0.5f, resources.displayMetrics.heightPixels * 0.35f)
                mainHandler.postDelayed({ if (!isRunningTask) cursorView?.hideCursor() }, 1100L)
            }
            if (!isLiveMicActive) setMascotState(GhostState.IDLE) else scheduleLiveMicRestart(900L)
            return
        }
        if (isGreeting) {
            val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val greet = when {
                hr < 12 -> "Hi! Good Morning! Ready to help!"
                hr < 17 -> "Hi! Good Afternoon! Kay kam karaychay?"
                else -> "Hi! Good Evening! Bol, kay madat karu?"
            }
            showBubble(greet, 4500L)
            mainHandler.post {
                cursorView?.animateTap(resources.displayMetrics.widthPixels * 0.5f, resources.displayMetrics.heightPixels * 0.35f)
                mainHandler.postDelayed({ if (!isRunningTask) cursorView?.hideCursor() }, 1100L)
            }
            if (!isLiveMicActive) setMascotState(GhostState.IDLE) else scheduleLiveMicRestart(900L)
            return
        }
        if (low == "stop" || low == "band kar" || low == "थांब") {
            emergencyKill("Stopped!")
            return
        }
        if (low == "hide" || low == "hide ghost" || low == "gayab ho") {
            hideOverlay()
            return
        }
        if (low.contains("demo cursor") || low.contains("test cursor")) {
            runCursorDemo()
            return
        }
        if (low.contains("record skill") || low.contains("रेकॉर्ड स्किल")) {
            startSkillRecording()
            return
        }
        if (low.contains("scan phone") || low.contains("स्कॅन")) {
            val res = PhoneScanner.scanAndSave(this)
            showBubble(res, 4000L)
            return
        }
        if (low.startsWith("learn ") || low.startsWith("shik ")) {
            val topic = goal.substringAfter(" ").trim()
            if (topic.isNotEmpty()) {
                triggerBackgroundSkillLearn(topic)
                return
            }
        }
        if ((low.startsWith("open ") || low.contains("open youtube") || low.contains("open chrome")) &&
            !low.contains("search") && !low.contains("like") && !low.contains("comment") && !low.contains("and")
        ) {
            val appName = low.replace("open ", "").replace("app", "").trim()
            val cx = resources.displayMetrics.widthPixels * 0.5f
            val cy = resources.displayMetrics.heightPixels * 0.48f
            mainHandler.post { cursorView?.animateTap(cx, cy) }
            if (launchAppPackage(appName)) {
                showBubble("Opening $appName...", 2600L)
                mainHandler.postDelayed({ if (!isRunningTask) cursorView?.hideCursor() }, 1100L)
                if (!isLiveMicActive) setMascotState(GhostState.IDLE) else scheduleLiveMicRestart(1200L)
                return
            }
        }

        val config = loadConfig()
        if (config == null) {
            showBubble("Save API Key in GhostTap first!", 3500L)
            setMascotState(GhostState.IDLE)
            return
        }

        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        val cursorSpeed = CursorSpeed.fromName(prefs.getString("cursor_speed", CursorSpeed.BALANCED.name))

        if (isRunningTask) {
            // Mid-Task Steering: redirect active task seamlessly!
            activeGoalText = "$activeGoalText | UPDATE: $goal"
            pushSessionMemory("Steer: $goal")
            showBubble("Steering: ${goal.take(60)}", 2200L)
            return
        }
        destroyRecognizerOnly()
        dismissTeachClearChip()
        pendingVoiceCorrections.clear()
        if (isLiveMicActive) {
            val vKeyRun = getGeminiVoiceKey()
            val hasMicRun = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (vKeyRun.isNotBlank() && hasMicRun) {
                scheduleSafeVoiceListen(vKeyRun, closeVoiceOnly = true, delayMs = 400L)
            } else {
                dismissLiveMicPill()
            }
        } else {
            dismissLiveMicPill()
        }
        activeGoalText = goal
        pushSessionMemory("User: $goal")
        isTaskPaused = false
        isRunningTask = true

        activeJob = scope.launch {
            val history = mutableListOf<String>()
            val workingScratchpad = mutableListOf<String>()
            val completedFactApps = mutableSetOf<String>()
            val pkgTrail = mutableListOf<String>()
            var lastOcrStep = -10
            var errorToastCount = 0
            var loopBreakerHits = 0
            var judgeRejectCount = 0
            try {
                if (memoryDb.getAppCount() == 0) PhoneScanner.scanAndSave(this@GhostAccessibilityService)
                val appsIndex = memoryDb.getCompactAppsIndex(64, goal)
                val skillHint = memoryDb.findRelevantSkill(goal)?.stepsCompact.orEmpty()
                val memSnapshot = synchronized(sessionMemory) { sessionMemory.toList() }

                var masterPlan: List<String> = emptyList()
                var lastScreenSig = ""
                var stuckCount = 0
                memoryDb.addLog("Goal: ${goal.take(90)}")

                var prevScreenSig = ""
                var masterChecklist = listOf<String>()
                val spatialTracker = SpatialMemoryTracker(goal)
                for (stepNum in 1..22) {
                    while (isTaskPaused && isActive && isRunningTask) {
                        showOrUpdateStatusPill("Paused • Say 'Resume'")
                        delay(260L)
                    }
                    if (!isActive || !isRunningTask) break
                    if (TrustZones.classifyPackage(currentPkg) == TrustLevel.RED) {
                        emergencyKill("Blocked on Red Privacy App")
                        break
                    }

                    setMascotState(GhostState.THINKING)
                    val planPrefix = if (masterPlan.isNotEmpty()) "Plan $stepNum/${masterPlan.size}" else "Step $stepNum"
                    showOrUpdateStatusPill("$planPrefix • Thinking...")
                    val spatial = SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels)
                    lastSpatialBounds = spatial.bounds
                    val tree = spatial.text
                    val osErr = GhostAutoVerifier.detectErrorToast(tree)
                    if (osErr != null) {
                        errorToastCount++
                        history.add("OS_ERROR_DETECTED: Screen shows '$osErr' — previous action FAILED! Adapt and fix it.")
                    }
                    while (true) {
                        val corr = pendingVoiceCorrections.poll() ?: break
                        history.add("LIVE_USER_STEERING (HIGHEST PRIORITY): $corr")
                    }
                    val spatialObs = spatialTracker.observeBeforeAction(stepNum, currentPkg, tree)
                    for (sigWarn in spatialObs.warnings) {
                        history.add("S${stepNum}_SPATIAL: $sigWarn")
                    }
                    val sig = "$currentPkg|${tree.take(500).hashCode()}"
                    if (sig == lastScreenSig) stuckCount++ else stuckCount = 0
                    lastScreenSig = sig
                    if (stuckCount >= 2) history.add("AUTO_HEAL: Screen unchanged after tap — inspect screenshot and scroll or try alternate control")
                    val curScreenSig = "$currentPkg:${tree.length}:${tree.take(220).hashCode()}:${tree.takeLast(220).hashCode()}"
                    if (stepNum > 1 && curScreenSig == prevScreenSig) {
                        history.add("S${stepNum - 1}_FEEDBACK: SCREEN_UNCHANGED (previous action had no visible effect; adapt)")
                    }
                    prevScreenSig = curScreenSig
                    val needsVision = config.enableVision && (
                        stuckCount >= 2 ||
                        spatialObs.forceVision ||
                        spatial.nodeCount < 4 ||
                        activeGoalText.lowercase().let { ag ->
                            ag.contains("explain") || ag.contains("samjav") || ag.contains("समजाव") ||
                            ag.contains("dakhav") || ag.contains("teach") || ag.contains("edit") || ag.contains("photo")
                        }
                    )
                    val rawShotB64 = if (needsVision || spatial.bounds.size < 6) captureScreenBase64() else null
                    val mergedBounds = LinkedHashMap(spatial.bounds)
                    var enrichedTree = tree
                    if (spatial.bounds.size < 6 && !rawShotB64.isNullOrBlank() && (stepNum - lastOcrStep >= 3)) {
                        lastOcrStep = stepNum
                        val (ocrLines, ocrBounds) = GhostOcrEngine.extractBlocksFromBase64(
                            rawShotB64,
                            resources.displayMetrics.widthPixels,
                            resources.displayMetrics.heightPixels,
                            startId = (mergedBounds.keys.maxOrNull() ?: 0) + 1
                        )
                        if (ocrLines.isNotBlank()) {
                            enrichedTree = "$tree\nOCR_FALLBACK_CONTROLS:\n$ocrLines"
                            mergedBounds.putAll(ocrBounds)
                            lastSpatialBounds = mergedBounds
                        }
                    }
                    val screenshotB64 = if (needsVision && !rawShotB64.isNullOrBlank()) SetOfMarkRenderer.annotate(rawShotB64, mergedBounds, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) else null
                    if (!screenshotB64.isNullOrBlank()) {
                        val pHash = screenshotB64.length xor screenshotB64.take(240).hashCode() xor screenshotB64.takeLast(240).hashCode()
                        if (stepNum > 1 && pHash == lastVisionPixelHash) {
                            history.add("PIXEL_UNCHANGED: Screen pixels identical to previous frame — pick a different #ID, scroll, or press back!")
                        }
                        lastVisionPixelHash = pHash
                    }
                    val stepAppsIndex = appsIndex
                    val evoHint = GhostEvolutionEngine.buildEvolutionPromptHint(this@GhostAccessibilityService, currentPkg, activeGoalText)
                    pkgTrail.add(currentPkg)
                    val pingPongWarn = if (pkgTrail.size >= 4 && pkgTrail[pkgTrail.size - 1] == pkgTrail[pkgTrail.size - 3] && pkgTrail[pkgTrail.size - 2] == pkgTrail[pkgTrail.size - 4] && pkgTrail[pkgTrail.size - 1] != pkgTrail[pkgTrail.size - 2]) {
                        loopBreakerHits++
                        "LOOP_BREAKER: You are bouncing back and forth between ${pkgTrail[pkgTrail.size - 2]} and $currentPkg! STOP switching back — use SAVED_FACTS and move to the NEXT unfinished sub-goal NOW."
                    } else ""
                    val factsHint = if (workingScratchpad.isNotEmpty()) "SAVED_FACTS (DO NOT RE-CHECK THESE): ${workingScratchpad.joinToString(" | ")}" else ""
                    val combinedSkillHint = listOf(skillHint, evoHint, factsHint, pingPongWarn).filter { it.isNotBlank() }.joinToString("\n")
                    var step = UniversalAgentEngine.decideNextStep(
                        config, activeGoalText, currentPkg, enrichedTree, history, stepAppsIndex, combinedSkillHint,
                        masterPlan = masterPlan,
                        sessionMemory = memSnapshot,
                        screenshotBase64 = screenshotB64
                    )
                    if (masterPlan.isEmpty() && step.planSteps.isNotEmpty()) masterPlan = step.planSteps
                    if (step.savedFact.isNotBlank() && workingScratchpad.none { it.equals(step.savedFact, ignoreCase = true) }) {
                        workingScratchpad.add(step.savedFact.take(90))
                        if (currentPkg.isNotBlank()) completedFactApps.add(currentPkg)
                    }
                    if (!isActive || !isRunningTask) break

                    if (step.planSummary.isNotBlank()) {
                        showOrUpdateStatusPill(step.planSummary)
                    } else {
                        showOrUpdateStatusPill("Step $stepNum • ${step.action}")
                    }

                    when (step.action) {
                        "done" -> {
                            if (masterChecklist.isNotEmpty() && step.checklistDone in 0 until masterChecklist.size && history.none { it.startsWith("CHECKLIST_AUDIT:") }) {
                                history.add("CHECKLIST_AUDIT: Only ${step.checklistDone}/${masterChecklist.size} sub-goals verified — finish remaining steps before done.")
                                continue
                            }
                            if (stepNum == 1 && history.isEmpty() && GhostOcrEngine.isMultiStepGoal(activeGoalText)) {
                                history.add("CRITIC_AUDIT: Multi-step goal detected — verify ALL sub-goals are visibly completed before returning done.")
                                continue
                            }
                            var judgePassed = true
                            if (judgeRejectCount < 2 && (GhostOcrEngine.isMultiStepGoal(activeGoalText) || masterChecklist.size >= 2 || errorToastCount > 0)) {
                                showOrUpdateStatusPill("Verifying completion...")
                                val verdict = UniversalAgentEngine.verifyCompletionWithJudge(
                                    config, activeGoalText, currentPkg, enrichedTree,
                                    workingScratchpad, masterChecklist, history
                                )
                                if (!verdict.passed) {
                                    judgeRejectCount++
                                    val miss = verdict.missingWork.ifBlank { "unfinished sub-task" }
                                    history.add("STRICT_JUDGE_REJECT: Task NOT finished! Missing: $miss. Complete this before calling done.")
                                    showBubble("Judge: $miss", 2200L)
                                    continue
                                }
                            }
                            val msg = step.reason.ifBlank { "Done!" }
                            val (canPromoteSkill, gateReason) = GhostAutoVerifier.evaluateSkillPromotionGate(
                                judgePassed = judgePassed,
                                errorToastCount = errorToastCount,
                                loopBreakerHits = loopBreakerHits,
                                checklistSize = masterChecklist.size,
                                checklistDone = step.checklistDone,
                                stepCount = stepNum
                            )
                            if (canPromoteSkill) {
                                val autoSteps = history.filter { !it.startsWith("PIXEL_UNCHANGED") && !it.startsWith("OS_ERROR_DETECTED") }.take(12).map {
                                    LearnedStep("tap", currentPkg, it.take(48), "", "", 0, 0)
                                }
                                GhostEvolutionEngine.recordSuccessfulTask(this@GhostAccessibilityService, activeGoalText, currentPkg, autoSteps)
                                GhostEvolutionEngine.recordAppTiming(this@GhostAccessibilityService, currentPkg, true, 320L)
                            } else {
                                GhostEvolutionEngine.recordFailureLesson(
                                    this@GhostAccessibilityService,
                                    currentPkg,
                                    activeGoalText,
                                    "done",
                                    "Anti-Poisoning Gate blocked skill save ($gateReason)"
                                )
                            }
                            memoryDb.addLog("Done [$gateReason]: $msg"); showBubble(msg, 4000L); maybeSpeakReply(msg)
                            break
                        }
                        "reply" -> {
                            val rep = step.text.ifBlank { step.reason }
                            pushSessionMemory("Ghost: $rep")
                            memoryDb.addLog("Reply: ${rep.take(80)}"); showBubble(rep, 6000L); maybeSpeakReply(rep)
                            break
                        }
                        "scan_phone" -> {
                            val res = PhoneScanner.scanAndSave(this@GhostAccessibilityService)
                            showBubble(res, 3800L)
                            break
                        }
                        "learn_skill" -> {
                            val topic = step.skillTopic.ifBlank { goal }
                            isRunningTask = false
                            dismissStatusPill()
                            triggerBackgroundSkillLearn(topic)
                            break
                        }
                        "point" -> {
                            setMascotState(GhostState.DRAWING)
                            mainHandler.post {
                                cursorView?.showTeachAnnotation(step.x, step.y, step.reason.ifBlank { "Tap here" })
                            }
                            showTeachClearChip()
                            showBubble(step.reason.ifBlank { "Tap highlighted spot!" }, 4500L)
                            break
                        }
                    }

                    if (step.planSteps.isNotEmpty() && masterChecklist.isEmpty()) {
                        masterChecklist = step.planSteps
                    }
                    if (step.nodeId > 0) {
                        val hit = mergedBounds[step.nodeId]
                        if (hit != null) {
                            step = step.copy(x = hit.centerX().toFloat(), y = hit.centerY().toFloat())
                        }
                    }
                    // v3.8.0 GUIDE MODE INTERCEPT: Highlight with Spotlight + Arrow instead of tapping!
                    val isGuideGoal = guideModeEnabled || activeGoalText.lowercase().let { ag ->
                        ag.contains("guide me") || ag.contains("show me where") || ag.contains("कुठे दाबू") || ag.contains("शिकव")
                    }
                    if (isGuideGoal && step.action in setOf("tap", "long_press", "type")) {
                        val targetRect = spatial.bounds[step.nodeId] ?: android.graphics.Rect(
                            (step.x - 60f).toInt().coerceAtLeast(0),
                            (step.y - 45f).toInt().coerceAtLeast(0),
                            (step.x + 60f).toInt(),
                            (step.y + 45f).toInt()
                        )
                        val tip = step.reason.ifBlank { "Step $stepNum: Tap here" }
                        mainHandler.post {
                            if (guideOverlay == null) guideOverlay = GhostGuideOverlay(this@GhostAccessibilityService)
                            guideOverlay?.showSpotlight(targetRect, tip)
                        }
                        showBubble("Guide: $tip", 4200L)
                        break
                    }
                    if (step.checklistDone > 0 && masterChecklist.isNotEmpty()) {
                        history.add("CHECKLIST: ${step.checklistDone}/${masterChecklist.size} completed")
                    }
                    if (step.action == "type" && currentPkg.contains("calculator", ignoreCase = true)) {
                        history.add("CALCULATOR_NO_TYPE: Never use 'type' in Calculator — tap individual digit & operator buttons (#ID) instead!")
                        continue
                    }
                    if (step.action == "open_app" && step.appPackage.isNotBlank() && completedFactApps.contains(step.appPackage) && currentPkg != step.appPackage) {
                        history.add("ALREADY_DONE_APP: You ALREADY saved facts from ${step.appPackage} (see SAVED_FACTS)! Do NOT reopen it — open the NEXT unfinished app from INSTALLED_APPS!")
                        continue
                    }
                    if (step.action == "open_app" && step.appPackage.isNotBlank() && currentPkg.equals(step.appPackage, ignoreCase = true)) {
                        history.add("APP_ALREADY_OPEN: ${step.appPackage} is ALREADY open on screen! Do NOT call open_app again — tap a button (#ID) or perform the next action inside it NOW.")
                        continue
                    }
                    val risky = step.requiresPermission || TrustZones.isRiskyAction(currentPkg, "${step.targetLabel} ${step.reason}", step.action)
                    if (risky) {
                        val allowed = askUserPermission(
                            "PERMISSION REQUIRED",
                            "Action: ${step.action.uppercase()} (${step.targetLabel})\n${step.reason}"
                        )
                        if (!allowed || !isActive || !isRunningTask) {
                            emergencyKill("Denied")
                            break
                        }
                    }

                    if (step.action in setOf("tap", "long_press") && step.targetLabel.isNotBlank()) {
                        val (rx, ry) = GhostPrecisionLock.verifyOrRetarget(rootInActiveWindow, step.targetLabel, step.x, step.y)
                        if (rx != step.x || ry != step.y) {
                            step = step.copy(x = rx, y = ry)
                            GhostEvolutionEngine.recordSelfHeal(this@GhostAccessibilityService)
                        }
                    }
                    val preTapSig = if (step.action == "tap") SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels).text.hashCode() else 0
                    lastAgentGestureAt = System.currentTimeMillis()
                    executeStep(step, cursorSpeed)
                    lastAgentGestureAt = System.currentTimeMillis()
                    if (step.action == "tap") {
                        kotlinx.coroutines.delay(320L)
                        val postTapSig = SpatialScreenMapper.capture(rootInActiveWindow, resources.displayMetrics.heightPixels).text.hashCode()
                        if (postTapSig == preTapSig) {
                            lastAgentGestureAt = System.currentTimeMillis(); GhostPrecisionLock.tryNativeNodeClick(rootInActiveWindow, step.x, step.y)
                        }
                    }
                    spatialTracker.recordAction(step.action, step.targetLabel, step.nodeId, step.x, step.y, step.x2, step.y2)
                    history.add("S$stepNum:${step.action}(${step.appPackage.ifBlank { step.targetLabel.ifBlank { step.text } }}) [${step.screenState.take(55)}]")
                    if (step.reason.isNotBlank()) showBubble(step.reason, 2200L)
                    if (step.chain.isNotEmpty() && step.action != "open_app" && step.action != "open_url") {
                        val isCalcApp = currentPkg.contains("calculator", ignoreCase = true)
                        for (c in step.chain.take(10)) {
                            if (TrustZones.isRiskyAction(currentPkg, c.targetLabel, c.action)) break
                            if (isCalcApp && c.action == "type") break
                            delay(if (c.action == "type") 650L else if (isCalcApp) 200L else 380L)
                            val cRect = if (c.nodeId > 0) spatial.bounds[c.nodeId] else null
                            val cx = cRect?.centerX() ?: c.x
                            val cy = cRect?.centerY() ?: c.y
                            when (c.action) {
                                "tap" -> if (cx > 0 && cy > 0) dispatchQuickTap(cx, cy)
                                "long_press" -> if (cx > 0 && cy > 0) dispatchQuickLongPress(cx, cy)
                                "type" -> if (c.text.isNotBlank()) {
                                    var typed = typeIntoFocusedFieldChecked(c.text)
                                    if (!typed) {
                                        delay(350L)
                                        typed = typeIntoFocusedFieldChecked(c.text)
                                    }
                                    if (!typed) {
                                        history.add("S${stepNum}+chain:TYPE_FAILED(no editable field visible yet)")
                                        break
                                    }
                                }
                                "swipe" -> if (c.x > 0 && c.y > 0 && c.x2 > 0 && c.y2 > 0) dispatchQuickSwipe(c.x, c.y, c.x2, c.y2)
                                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                                "wait" -> delay(1800L)
                            }
                            history.add("S${stepNum}+chain:${c.action}(${c.targetLabel.ifBlank { c.text }})")
                        }
                    }
                    if (step.action == "open_app") {
                        var waited = 0L
                        val startPkg = currentPkg
                        while (waited < 1200L && rootInActiveWindow?.packageName?.toString() == startPkg) {
                            delay(120L)
                            waited += 120L
                        }
                        if (rootInActiveWindow?.packageName?.toString() == startPkg && step.appPackage != startPkg) {
                            history.add("OPEN_APP_FAILED: '${step.appPackage}' did NOT open! Pick an EXACT installed package from INSTALLED_APPS.")
                        }
                        delay(180L)
                    } else {
                        delay(340L)
                    }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Silent instant cancellation
            } catch (e: Exception) {
                showBubble("Err: ${e.message?.take(60)}", 3500L)
            } finally {
                isRunningTask = false
                dismissStatusPill()
                mainHandler.postDelayed({
                    if (!isRunningTask) cursorView?.hideCursor()
                }, 800L)
                if (isLiveMicActive) {
                    val p = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
                    val vk = getGeminiVoiceKey()
                    if (p.getBoolean("use_gemini_audio", true) && vk.isNotBlank()) {
                        mainHandler.postDelayed({ startGeminiContinuousListen(vk) }, 800L)
                    } else {
                        showOrUpdateLiveMicPill("Live Mic ON • Bol...")
                        scheduleLiveMicRestart(950L)
                    }
                } else if (mascotView?.ghostState != GhostState.PRIVACY_LOCK && mascotView?.ghostState != GhostState.KILLED) {
                    setMascotState(GhostState.IDLE)
                }
            }
        }
    }

    private suspend fun executeStep(step: AgentStep, speed: CursorSpeed) {
        when (step.action) {
            "open_app" -> {
                setMascotState(GhostState.TAPPING)
                val cx = resources.displayMetrics.widthPixels * 0.5f
                val cy = resources.displayMetrics.heightPixels * 0.48f
                mainHandler.post { cursorView?.animateTap(cx, cy) }
                delay(speed.glideMs)
                val ok = launchAppPackage(step.appPackage.ifBlank { step.targetLabel })
                if (!ok) showBubble("App not found: ${step.appPackage}", 2600L)
            }
            "tap" -> {
                setMascotState(GhostState.TAPPING)
                val useBullseye = step.nodeId > 0 && step.x > 0f && step.y > 0f
                val matched = if (useBullseye) null else findClickableNodeByLabel(step.targetLabel)
                val tx = if (useBullseye) step.x else (matched?.second?.centerX()?.toFloat() ?: step.x)
                val ty = if (useBullseye) step.y else (matched?.second?.centerY()?.toFloat() ?: step.y)
                val box = matched?.second?.let { RectF(it) } ?: RectF(tx - 58f, ty - 36f, tx + 58f, ty + 36f)
                mainHandler.post { cursorView?.animateTap(tx, ty, box) }
                delay(speed.glideMs)
                val clicked = matched?.first?.let { runCatching { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false) } ?: false
                if (!clicked) performTapGesture(tx, ty)
            }
            "scroll_to_top" -> {
                setMascotState(GhostState.TAPPING)
                val w = resources.displayMetrics.widthPixels.toFloat()
                val h = resources.displayMetrics.heightPixels.toFloat()
                repeat(3) {
                    dispatchQuickSwipe((w * 0.5f).toInt(), (h * 0.24f).toInt(), (w * 0.5f).toInt(), (h * 0.86f).toInt())
                    delay(170L)
                }
            }
            "draw_circle" -> {
                setMascotState(GhostState.DRAWING)
                val cx = if (step.x > 0f) step.x else resources.displayMetrics.widthPixels * 0.5f
                val cy = if (step.y > 0f) step.y else resources.displayMetrics.heightPixels * 0.5f
                val rad = if (step.x2 > 20f) step.x2 else 180f
                val path = android.graphics.Path()
                val segs = 36
                for (i in 0..segs) {
                    val ang = (2.0 * Math.PI * i) / segs
                    val px = (cx + rad * kotlin.math.cos(ang)).toFloat().coerceIn(20f, resources.displayMetrics.widthPixels - 20f)
                    val py = (cy + rad * kotlin.math.sin(ang)).toFloat().coerceIn(80f, resources.displayMetrics.heightPixels - 80f)
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 650L)
                dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(), null, null)
                delay(720L)
            }
            "draw_path" -> {
                setMascotState(GhostState.DRAWING)
                val strokes = step.text.split("|").map { it.trim() }.filter { it.isNotEmpty() }.take(8)
                for (st in strokes) {
                    val pts = st.split(";").mapNotNull { pair ->
                        val xy = pair.split(",")
                        if (xy.size == 2) {
                            val px = xy[0].trim().toFloatOrNull()
                            val py = xy[1].trim().toFloatOrNull()
                            if (px != null && py != null) px to py else null
                        } else null
                    }
                    if (pts.size >= 2) {
                        val path = android.graphics.Path()
                        path.moveTo(pts[0].first, pts[0].second)
                        for (i in 1 until pts.size) path.lineTo(pts[i].first, pts[i].second)
                        val dur = (pts.size * 90L).coerceIn(220L, 900L)
                        val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, dur)
                        dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(), null, null)
                        delay(dur + 140L)
                    }
                }
            }
            "swipe", "draw" -> {
                setMascotState(if (step.action == "draw") GhostState.DRAWING else GhostState.TAPPING)
                mainHandler.post { cursorView?.animateSwipe(step.x, step.y, step.x2, step.y2) }
                delay((speed.glideMs * 0.65f).toLong())
                performSwipeGesture(step.x, step.y, step.x2, step.y2, if (step.action == "draw") 440L else 280L)
            }
            "type" -> {
                setMascotState(GhostState.TYPING)
                if (step.x > 0f && step.y > 0f) {
                    mainHandler.post { cursorView?.animateType(step.x, step.y) }
                    delay(speed.glideMs)
                    performTapGesture(step.x, step.y)
                    delay(220L)
                }
                typeIntoFocusedField(step.text)
            }
            "long_press" -> {
                if (step.x > 0f && step.y > 0f) dispatchQuickLongPress(step.x.toInt(), step.y.toInt())
            }
            "open_url" -> {
                if (step.url.isNotBlank()) openUrlIntent(step.url)
            }
            "wait" -> {
                setMascotState(GhostState.THINKING)
                delay(3000L)
            }
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    private fun findClickableNodeByLabel(label: String): Pair<AccessibilityNodeInfo, Rect>? {
        val q = label.trim().lowercase()
        if (q.length < 2) return null
        val root = rootInActiveWindow ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var best: Pair<AccessibilityNodeInfo, Rect>? = null
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val t = n.text?.toString()?.trim()?.lowercase().orEmpty()
            val d = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            if (t == q || d == q || (q.length >= 3 && (t.contains(q) || d.contains(q)))) {
                var target: AccessibilityNodeInfo? = n
                while (target != null && !target.isClickable) target = target.parent
                val hit = target ?: n
                val r = Rect()
                hit.getBoundsInScreen(r)
                if (r.width() > 4 && r.height() > 4) {
                    if (t == q || d == q) return Pair(hit, r)
                    if (best == null) best = Pair(hit, r)
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return best
    }

    private fun performTapGesture(x: Float, y: Float) {
        lastAgentGestureAt = System.currentTimeMillis()
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun performSwipeGesture(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        lastAgentGestureAt = System.currentTimeMillis()
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchQuickLongPress(x: Int, y: Int) {
        if (x <= 0 || y <= 0) return
        runCatching {
            val p = android.graphics.Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(p, 0L, 650L)
            dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }

    private fun openUrlIntent(rawUrl: String) {
        runCatching {
            val u = rawUrl.trim()
            val action = if (u.startsWith("tel:", ignoreCase = true)) {
                android.content.Intent.ACTION_DIAL
            } else {
                android.content.Intent.ACTION_VIEW
            }
            val intent = android.content.Intent(action, android.net.Uri.parse(u)).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }
    }

    private fun dispatchQuickTap(x: Int, y: Int) {
        if (x <= 0 || y <= 0) return
        runCatching {
            val p = android.graphics.Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(p, 0L, 65L)
            dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }

    private fun dispatchQuickSwipe(x1: Int, y1: Int, x2: Int, y2: Int) {
        if (x1 <= 0 || y1 <= 0 || x2 <= 0 || y2 <= 0) return
        if (x1 == x2 && y1 == y2) return
        runCatching {
            val p = android.graphics.Path().apply {
                moveTo(x1.toFloat(), y1.toFloat())
                lineTo(x2.toFloat(), y2.toFloat())
            }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(p, 0L, 280L)
            dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && (node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findFirstEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun typeIntoFocusedField(text: String) {
        typeIntoFocusedFieldChecked(text)
    }

    private fun typeIntoFocusedFieldChecked(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val rawFocus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val target = if (rawFocus != null && (rawFocus.isEditable || rawFocus.className?.toString()?.contains("EditText", ignoreCase = true) == true)) {
            rawFocus
        } else {
            findFirstEditableNode(root)?.also {
                runCatching { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                runCatching { it.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            }
        } ?: return false

        runCatching { target.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val meta = ((target.hintText?.toString() ?: "") + " " +
            (target.contentDescription?.toString() ?: "") + " " +
            (target.viewIdResourceName ?: "")).lowercase()
        val isSearchLike = meta.contains("search") || meta.contains("query") || meta.contains("url") || meta.contains("find")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && isSearchLike) {
            mainHandler.postDelayed({
                runCatching { target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }
            }, 260L)
        }
        return ok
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

    private var lastOtpTeleported: String = ""
    private var lastOtpTeleportTs: Long = 0L
    private var lastWatchdogEventId: Int = -1
    private var meshWatchdogStarted: Boolean = false

    private fun maybeTeleportNotificationOtp(event: AccessibilityEvent) {
        val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
        if (!prefs.getBoolean("mesh_otp_teleport", true)) return
        val meshHost = prefs.getString("mesh_host", "").orEmpty().trim()
        if (meshHost.isBlank()) return
        val meshToken = prefs.getString("mesh_token", "").orEmpty().trim()
        val raw = event.text?.joinToString(" ").orEmpty().trim()
        if (raw.length < 6) return
        val low = raw.lowercase()
        val isOtpMsg = listOf("otp", "verification code", "one-time", "one time", "passcode", "login code", "2fa", "verify").any { low.contains(it) }
        if (!isOtpMsg) return
        val match = Regex("\\b(\\d{4,8})\\b").find(raw) ?: return
        val code = match.groupValues[1]
        val now = System.currentTimeMillis()
        if (code == lastOtpTeleported && (now - lastOtpTeleportTs) < 25_000L) return
        lastOtpTeleported = code
        lastOtpTeleportTs = now

        val isFinancial = listOf("bank", "upi", "debit", "credit", "inr", "rs.", "₹", "payment", "transaction", "razorpay").any { low.contains(it) }
        if (isFinancial) {
            showBubble("Bank OTP ($code) detected — skipped auto-type for safety", 3200L)
            memoryDb.addLog("Bank OTP held for safety")
            return
        }
        scope.launch {
            val (ok, _) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MeshClient.teleportOtp(meshHost, meshToken, code) }
            if (ok) {
                showBubble("OTP Teleported → Laptop", 2200L)
                memoryDb.addLog("OTP Teleported (${code.length} digits)")
            }
        }
    }

    private fun startMeshWatchdogLoop() {
        if (meshWatchdogStarted) return
        meshWatchdogStarted = true
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(12_000L)
                val prefs = getSharedPreferences("ghosttap_prefs", MODE_PRIVATE)
                val meshHost = prefs.getString("mesh_host", "").orEmpty().trim()
                val watchOn = prefs.getBoolean("mesh_watchdog", true)
                val relayOn = prefs.getBoolean("mesh_split_brain", true)
                if (meshHost.isBlank() || (!watchOn && !relayOn)) continue
                val meshToken = prefs.getString("mesh_token", "").orEmpty().trim()
                val st = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MeshClient.fetchStatus(meshHost, meshToken) }
                if (!st.online) continue

                if (watchOn && st.eventId > 0) {
                    if (lastWatchdogEventId == -1) {
                        lastWatchdogEventId = st.eventId
                    } else if (st.eventId != lastWatchdogEventId) {
                        lastWatchdogEventId = st.eventId
                        if (st.lastAlert.isNotBlank()) {
                            showBubble("Laptop Watchdog: ${st.lastAlert.take(65)}", 4000L)
                            memoryDb.addLog("Watchdog: ${st.lastAlert.take(90)}")
                        }
                    }
                }
                if (relayOn && st.pendingPhoneGoal.isNotBlank()) {
                    showBubble("Split-Brain Relay → Phone: ${st.pendingPhoneGoal.take(45)}", 2800L)
                    memoryDb.addLog("Split-Brain Relay: ${st.pendingPhoneGoal.take(90)}")
                    startAgentGoal(st.pendingPhoneGoal)
                }
            }
        }
    }
}
