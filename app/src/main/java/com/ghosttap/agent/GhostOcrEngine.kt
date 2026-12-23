package com.ghosttap.agent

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

    /** Runs offline dual-script OCR (Latin + Devanagari/Marathi/Hindi) on a base64 JPEG screenshot. */
    fun extractBlocksFromBase64(
        b64: String?,
        screenW: Int,
        screenH: Int,
        startId: Int = 50,
        maxBlocks: Int = 32
    ): Pair<String, Map<Int, Rect>> {
        if (b64.isNullOrBlank() || screenW <= 0 || screenH <= 0) return "" to emptyMap()
        return runCatching {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return "" to emptyMap()
            val sx = screenW.toFloat() / bmp.width.coerceAtLeast(1).toFloat()
            val sy = screenH.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
            val input = InputImage.fromBitmap(bmp, 0)

            val sb = StringBuilder()
            val bounds = LinkedHashMap<Int, Rect>()
            val seenCells = HashSet<String>()
            var nextId = startId

            fun harvest(recognizer: com.google.mlkit.vision.text.TextRecognizer) {
                val result = runCatching {
                    Tasks.await(recognizer.process(input), 1100L, TimeUnit.MILLISECONDS)
                }.getOrNull() ?: return
                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        if (bounds.size >= maxBlocks) return
                        val txt = line.text.trim().replace("\n", " ").take(48)
                        val box = line.boundingBox ?: continue
                        if (txt.isBlank() || box.width() < 8 || box.height() < 8) continue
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
                }
            }

            harvest(latinRecognizer)
            if (bounds.size < maxBlocks) harvest(devanagariRecognizer)
            bmp.recycle()
            sb.toString() to bounds
        }.getOrElse { "" to emptyMap() }
    }

    /** Fast deterministic Pre-Done Critic: catches premature 'done' on multi-step goals. */
    fun isMultiStepGoal(goal: String): Boolean {
        val g = goal.lowercase()
        return listOf(" and ", " then ", " after ", " आणि ", " मग ", " त्यानंतर ", "->", ",").any { g.contains(it) }
    }
}
