package com.ghosttap.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.util.Base64
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

object GhostOcrEngine {

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    /**
     * v5.6.0 Thermal-Safe Offline OCR:
     * - Downscales bitmap to <= 640px width before inference (~75% less CPU heat & RAM).
     * - Runs strictly ONE recognizer (Devanagari only if goal needs it, otherwise Latin).
     */
    fun extractBlocksFromBase64(
        b64: String?,
        screenW: Int,
        screenH: Int,
        startId: Int = 50,
        maxBlocks: Int = 24,
        preferDevanagari: Boolean = false
    ): Pair<String, Map<Int, Rect>> {
        if (b64.isNullOrBlank() || screenW <= 0 || screenH <= 0) return "" to emptyMap()
        return runCatching {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val rawBmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return "" to emptyMap()
            val bmp = if (rawBmp.width > 640) {
                val targetH = (rawBmp.height * (640f / rawBmp.width)).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(rawBmp, 640, targetH, true).also { rawBmp.recycle() }
            } else {
                rawBmp
            }
            val sx = screenW.toFloat() / bmp.width.coerceAtLeast(1).toFloat()
            val sy = screenH.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
            val input = InputImage.fromBitmap(bmp, 0)

            val recognizer = if (preferDevanagari) devanagariRecognizer else latinRecognizer
            val result = runCatching {
                Tasks.await(recognizer.process(input), 900L, TimeUnit.MILLISECONDS)
            }.getOrNull()
            bmp.recycle()
            if (result == null) return "" to emptyMap()

            val sb = StringBuilder()
            val bounds = LinkedHashMap<Int, Rect>()
            val seenCells = HashSet<String>()
            var nextId = startId

            for (block in result.textBlocks) {
                for (line in block.lines) {
                    if (bounds.size >= maxBlocks) break
                    val txt = line.text.trim().replace("\n", " ").take(48)
                    val box = line.boundingBox ?: continue
                    if (txt.isBlank() || box.width() < 6 || box.height() < 6) continue
                    val scaled = Rect(
                        (box.left * sx).toInt().coerceIn(0, screenW),
                        (box.top * sy).toInt().coerceIn(0, screenH),
                        (box.right * sx).toInt().coerceIn(0, screenW),
                        (box.bottom * sy).toInt().coerceIn(0, screenH)
                    )
                    val cellKey = "${scaled.centerX() / 28}:${scaled.centerY() / 28}"
                    if (!seenCells.add(cellKey)) continue
                    bounds[nextId] = scaled
                    sb.append("#$nextId [OCR-TXT] \"$txt\" @(${scaled.centerX()},${scaled.centerY()})\n")
                    nextId++
                }
                if (bounds.size >= maxBlocks) break
            }
            sb.toString() to bounds
        }.getOrElse { "" to emptyMap() }
    }

    fun isMultiStepGoal(goal: String): Boolean {
        val g = goal.lowercase()
        return listOf(" and ", " then ", " after ", " आणि ", " मग ", " त्यानंतर ", "->", ",").any { g.contains(it) }
    }
}
