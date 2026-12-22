package com.ghosttap.agent

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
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

    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var mediaPlayer: MediaPlayer? = null

    @Volatile
    var isRecording: Boolean = false
        private set

    fun startRecording(context: Context): Boolean {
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
            mr.setAudioEncodingBitRate(32000)
            mr.setAudioSamplingRate(16000)
            mr.setOutputFile(out.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            recordFile = out
            isRecording = true
            true
        }.getOrElse {
            cancelRecording()
            false
        }
    }

    fun cancelRecording() {
        isRecording = false
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { recordFile?.delete() }
        recordFile = null
    }

    fun stopAndTranscribe(apiKey: String): Pair<String?, String?> {
        val f = recordFile
        isRecording = false
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        if (f == null || !f.exists() || f.length() < 400) {
            return Pair(null, "Audio too short — try speaking again")
        }
        val b64 = runCatching { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) }.getOrNull()
        runCatching { f.delete() }
        recordFile = null
        if (b64.isNullOrBlank()) return Pair(null, "Failed to read audio")

        val parts = JSONArray().apply {
            put(JSONObject().put("text", "Transcribe this spoken phone command accurately in the exact language spoken (Marathi, Hindi, Hinglish, or English). Ignore background noise. Return ONLY the clean command text, nothing else."))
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
                }.getOrNull()
                if (!txt.isNullOrBlank()) return Pair(txt, null)
            } else if (err != null) {
                lastErr = err
                if (err.startsWith("API 400") || err.startsWith("API 401") || err.startsWith("API 403")) break
            }
        }
        return Pair(null, lastErr)
    }

    fun speakNaturalGemini(context: Context, apiKey: String, text: String, voiceName: String = "Kore") {
        val clean = text.trim().take(240)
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
                    val mime = inline?.optString("mimeType", "").orEmpty().ifBlank { inline?.optString("mime_type", "").orEmpty() }
                    val data = inline?.optString("data", "").orEmpty()
                    Pair(mime, data)
                }.getOrNull()
                if (parsed != null && parsed.second.isNotBlank()) {
                    val rawBytes = runCatching { Base64.decode(parsed.second, Base64.DEFAULT) }.getOrNull() ?: continue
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
