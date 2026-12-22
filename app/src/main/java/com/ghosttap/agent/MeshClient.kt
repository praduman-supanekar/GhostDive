package com.ghosttap.agent

import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object MeshClient {

    private fun normalizeBase(host: String): String {
        val h = host.trim().removeSuffix("/")
        return if (h.startsWith("http://") || h.startsWith("https://")) h else "http://$h"
    }

    private fun request(
        host: String,
        token: String,
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        timeoutMs: Int = 4500
    ): Pair<JSONObject?, String?> {
        if (host.isBlank()) return Pair(null, "Laptop LAN IP not set in Mesh tab")
        return runCatching {
            val conn = (URL(normalizeBase(host) + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json")
                if (token.isNotBlank()) setRequestProperty("X-GhostDive-Token", token.trim())
                if (body != null) doOutput = true
            }
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (code in 200..299) {
                Pair(if (text.isNotBlank()) JSONObject(text) else JSONObject(), null)
            } else {
                Pair(null, "HTTP $code: ${text.take(80)}")
            }
        }.getOrElse {
            Pair(null, it.message?.take(80) ?: "LAN unreachable")
        }
    }

    fun pingStatus(host: String, token: String): Pair<String?, String?> {
        val (json, err) = request(host, token, "/status", "GET")
        if (json == null) return Pair(null, err)
        val osName = json.optString("os", "Desktop")
        val hostName = json.optString("host", "Node")
        val st = json.optString("status", "IDLE")
        return Pair("$hostName ($osName) • $st", null)
    }

    fun sendLaptopGoal(host: String, token: String, goal: String): Pair<Boolean, String> {
        val (_, err) = request(host, token, "/run", "POST", JSONObject().put("goal", goal))
        return if (err == null) Pair(true, "Sent to Laptop") else Pair(false, err)
    }

    fun teleportOtp(host: String, token: String, otp: String): Pair<Boolean, String> {
        val (_, err) = request(host, token, "/otp", "POST", JSONObject().put("otp", otp))
        return if (err == null) Pair(true, "OTP teleported") else Pair(false, err)
    }

    fun pushClipboard(host: String, token: String, text: String): Pair<Boolean, String> {
        val (_, err) = request(host, token, "/clipboard", "POST", JSONObject().put("text", text))
        return if (err == null) Pair(true, "Clipboard pushed to Laptop") else Pair(false, err)
    }

    fun controlLaptop(host: String, token: String, action: String): Pair<Boolean, String> {
        val (_, err) = request(host, token, "/$action", "POST", JSONObject())
        return if (err == null) Pair(true, "Laptop: $action") else Pair(false, err)
    }
}
