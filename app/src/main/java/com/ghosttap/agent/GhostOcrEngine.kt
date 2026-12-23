package com.ghosttap.agent

import android.graphics.BitmapFactory
import android.graphics.Rect
import android.util.Base64
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

object GhostOcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /** Runs offline on-device OCR (~40ms) on a base64 JPEG screenshot to rescue WebViews, Flutter canvas & Games. */
    fun extractBlocksFromBase64(
        b64: String?,
        screenW: Int,
        screenH: Int,
        startId: Int = 50,
        maxBlocks: Int = 28
    ): Pair<String, Map<Int, Rect>> {
        if (b64.isNullOrBlank() || screenW <= 0 || screenH <= 0) return "" to emptyMap()
        return runCatching {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return "" to emptyMap()
            val sx = screenW.toFloat() / bmp.width.coerceAtLeast(1).toFloat()
            val sy = screenH.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
            val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0)), 1200L, TimeUnit.MILLISECONDS)
            bmp.recycle()

            val sb = StringBuilder()
            val bounds = LinkedHashMap<Int, Rect>()
            var nextId = startId
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    if (bounds.size >= maxBlocks) break
                    val txt = line.text.trim().replace("\n", " ").take(48)
                    val box = line.boundingBox ?: continue
                    if (txt.isBlank() || box.width() < 8 || box.height() < 8) continue
                    val scaled = Rect(
                        (box.left * sx).toInt().coerceIn(0, screenW),
                        (box.top * sy).toInt().coerceIn(0, screenH),
                        (box.right * sx).toInt().coerceIn(0, screenW),
                        (box.bottom * sy).toInt().coerceIn(0, screenH)
                    )
                    bounds[nextId] = scaled
                    sb.append("#$nextId [OCR-TXT] \"$txt\" @(${scaled.centerX()},${scaled.centerY()})\n")
                    nextId++
                }
                if (bounds.size >= maxBlocks) break
            }
            sb.toString() to bounds
        }.getOrElse { "" to emptyMap() }
    }

    /** Fast deterministic Pre-Done Critic: catches premature 'done' on multi-step goals. */
    fun isMultiStepGoal(goal: String): Boolean {
        val g = goal.lowercase()
        return listOf(" and ", " then ", " after ", " आणि ", " मग ", " त्यानंतर ", "->", ",").any { g.contains(it) }
    }
}
