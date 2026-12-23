package com.ghosttap.agent

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiVoiceEngine {
    @Volatile var hardMuted: Boolean = true

    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var mediaPlayer: MediaPlayer? = null
    private val vadHandler = Handler(Looper.getMainLooper())
    private var vadRunnable: Runnable? = null

    @Volatile
    var isRecording: Boolean = false
        private set

    fun startRecording(
        context: Context,
        closeVoiceOnly: Boolean = false,
        onSpeechState: ((String) -> Unit)? = null,
        onAutoSilenceDone: (() -> Unit)? = null,
        onSilentTimeout: (() -> Unit)? = null
    ): Boolean {
        cancelRecording()
        return runCatching {
            val out = File(context.cacheDir, "ghost_voice.m4a")
            if (out.exists()) out.delete()
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(24000)
            mr.setAudioSamplingRate(16000)
            mr.setOutputFile(out.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            recordFile = out
            isRecording = true

            // Adaptive Noise-Floor VAD:
            // Calibrates room ambient noise in first 540ms, then detects speech above 1.85x noise floor
            // and auto-submits 1.5s after user stops speaking (even with fan/room noise!).
            var noiseFloor = 900
            var calibSamples = 0
            var calibSum = 0L
            var heardSpeech = false
            var peakSpeechAmp = 0
            var speechMs = 0L
            var speechWallMs = 0L
            var silenceMs = 0L
            var totalMs = 0L

            val r = object : Runnable {
                override fun run() {
                    if (!isRecording || recorder == null) return
                    val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                    totalMs += 180L

                    if (calibSamples < 3) {
                        calibSum += amp
                        calibSamples++
                        if (calibSamples == 3) {
                            noiseFloor = (calibSum / 3L).toInt().coerceIn(350, 4000)
                        }
                        vadHandler.postDelayed(this, 180L)
                        return
                    }

                    val speechThreshold = if (closeVoiceOnly) {
                        maxOf(2400, (noiseFloor * 2.15).toInt())
                    } else {
                        maxOf(1650, (noiseFloor * 1.75).toInt())
                    }
                    val baseSilence = if (closeVoiceOnly) {
                        maxOf(1550, (noiseFloor * 1.40).toInt())
                    } else {
                        maxOf(1250, (noiseFloor * 1.30).toInt())
                    }
                    // Dynamic silence ceiling: dropping below 42% of peak speaking voice ALWAYS counts as pause!
                    val effectiveSilence = maxOf(baseSilence, (peakSpeechAmp * 0.42f).toInt())
                    val minSilenceDoneMs = if (closeVoiceOnly) 850L else 1000L

                    if (amp >= speechThreshold && (!heardSpeech || amp >= effectiveSilence)) {
                        if (!heardSpeech) {
                            heardSpeech = true
                            onSpeechState?.invoke(if (closeVoiceOnly) "Voice • ऐकतोय..." else "Mic ON • ऐकतोय...")
                        }
                        if (amp > peakSpeechAmp) peakSpeechAmp = amp
                        speechMs += 180L
                        speechWallMs += 180L
                        silenceMs = 0L
                        if (speechWallMs >= 9500L) {
                            onAutoSilenceDone?.invoke()
                            return
                        }
                    } else if (heardSpeech) {
                        speechWallMs += 180L
                        if (amp < effectiveSilence) {
                            silenceMs += 180L
                        } else {
                            // Even mid-level noise cannot block auto-stop forever
                            silenceMs += 90L
                        }
                        if ((silenceMs >= minSilenceDoneMs && speechMs >= 180L) || speechWallMs >= 9500L) {
                            onAutoSilenceDone?.invoke()
                            return
                        }
                    } else {
                        noiseFloor = ((noiseFloor * 3 + amp) / 4).coerceIn(350, 4000)
                        if (totalMs >= 16000L) {
                            cancelRecording()
                            onSilentTimeout?.invoke()
                            return
                        }
                    }
                    vadHandler.postDelayed(this, 180L)
                }
            }
            vadRunnable = r
            vadHandler.postDelayed(r, 200L)
            true
        }.getOrElse {
            cancelRecording()
            false
        }
    }

    fun cancelRecording() {
        isRecording = false
        vadRunnable?.let { vadHandler.removeCallbacks(it) }
        vadRunnable = null
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { recordFile?.delete() }
        recordFile = null
    }

    fun stopAndTranscribe(apiKey: String): Pair<String?, String?> {
        val f = recordFile
        isRecording = false
        vadRunnable?.let { vadHandler.removeCallbacks(it) }
        vadRunnable = null
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        if (f == null || !f.exists() || f.length() < 900) {
            runCatching { f?.delete() }
            recordFile = null
            return Pair("", null)
        }
        val b64 = runCatching { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) }.getOrNull()
        runCatching { f.delete() }
        recordFile = null
        if (b64.isNullOrBlank()) return Pair("", null)

        val parts = JSONArray().apply {
            put(JSONObject().put("text", "Transcribe this spoken phone command accurately in the exact language spoken (Marathi, Hindi, Hinglish, or English). If there is only silence or background noise with no clear speech, return EMPTY. Return ONLY the clean command text."))
            put(JSONObject().put("inline_data", JSONObject().apply {
                put("mime_type", "audio/mp4")
                put("data", b64)
            }))
        }
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            put("generationConfig", JSONObject().put("temperature", 0.0))
        }.toString()

        val models = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen")
        var lastErr = "Voice API failed"
        for (m in models) {
            val (body, err) = postGemini(m, apiKey, payload, 12000)
            if (body != null) {
                val txt = runCatching {
                    JSONObject(body).getJSONArray("candidates")
                        .getJSONObject(0).getJSONObject("content")
                        .getJSONArray("parts").getJSONObject(0).getString("text").trim()
                }.getOrDefault("")
                if (txt.equals("EMPTY", ignoreCase = true) || txt.length < 2) return Pair("", null)
                return Pair(txt, null)
            } else if (err != null) {
                lastErr = err
                if (err.startsWith("API 400") || err.startsWith("API 401") || err.startsWith("API 403")) break
                if (err.startsWith("API 429") || err.startsWith("API 503")) runCatching { Thread.sleep(1000L) }
            }
        }
        return Pair(null, lastErr)
    }

    fun speakNaturalGemini(context: Context, apiKey: String, text: String, voiceName: String = "Kore") {
        val clean = text.trim().take(180)
        if (apiKey.isBlank() || clean.isEmpty()) return
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", clean)))
            }))
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().put("AUDIO"))
                put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName))))
            })
        }.toString()

        val ttsModels = listOf("gemini-3.8-flash-lite-tts", "gemini-2.5-flash-preview-tts")
        for (m in ttsModels) {
            val (body, _) = postGemini(m, apiKey, payload, 12000)
            if (body != null) {
                val parsed = runCatching {
                    val part = JSONObject(body).getJSONArray("candidates")
                        .getJSONObject(0).getJSONObject("content")
                        .getJSONArray("parts").getJSONObject(0)
                    val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                    inline?.optString("data", "").orEmpty()
                }.getOrNull()
                if (!parsed.isNullOrBlank()) {
                    val rawBytes = runCatching { Base64.decode(parsed, Base64.DEFAULT) }.getOrNull() ?: continue
                    val wavBytes = if (rawBytes.size >= 4 && rawBytes[0] == 'R'.code.toByte() && rawBytes[1] == 'I'.code.toByte()) {
                        rawBytes
                    } else {
                        wrapPcmAsWav(rawBytes, 24000, 1, 16)
                    }
                    playWavBytes(context, wavBytes)
                    return
                }
            }
        }
    }

    fun stopSpeaking() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
    }

    private fun playWavBytes(context: Context, wavBytes: ByteArray) {
        stopSpeaking()
        runCatching {
            val f = File(context.cacheDir, "ghost_tts.wav")
            FileOutputStream(f).use { it.write(wavBytes) }
            val mp = MediaPlayer()
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener {
                runCatching { it.release() }
                if (mediaPlayer === it) mediaPlayer = null
            }
            mp.prepare()
            mp.start()
            mediaPlayer = mp
        }
    }

    private fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val dataSize = pcm.size
        val chunkSize = 36 + dataSize
        val out = ByteArrayOutputStream(44 + dataSize)
        fun writeStr(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        writeStr("RIFF"); writeIntLE(chunkSize); writeStr("WAVE")
        writeStr("fmt "); writeIntLE(16); writeShortLE(1); writeShortLE(channels)
        writeIntLE(sampleRate); writeIntLE(byteRate); writeShortLE(channels * bitsPerSample / 8); writeShortLE(bitsPerSample)
        writeStr("data"); writeIntLE(dataSize); out.write(pcm)
        return out.toByteArray()
    }

    private fun postGemini(model: String, apiKey: String, jsonBody: String, timeoutMs: Int): Pair<String?, String?> {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 7000
            readTimeout = timeoutMs
            doOutput = true
        }
        return try {
            OutputStreamWriter(conn.outputStream).use { it.write(jsonBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code in 200..299) Pair(text, null)
            else Pair(null, "API $code")
        } catch (e: Exception) {
            Pair(null, "Net error: ${e.javaClass.simpleName}")
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
