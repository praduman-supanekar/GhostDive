package com.ghosttap.agent

import android.util.Base64
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

data class DiscoveredNode(
    val name: String,
    val ip: String,
    val port: Int,
    val version: String
)

data class MeshStatus(
    val online: Boolean,
    val hostName: String = "",
    val osName: String = "",
    val state: String = "",
    val running: Boolean = false,
    val paused: Boolean = false,
    val eventId: Int = 0,
    val lastAlert: String = "",
    val pendingPhoneGoal: String = "",
    val error: String? = null
)

object MeshClient {
    private const val DISCOVERY_PORT = 8766

    private fun buildBaseUrl(host: String): String {
        val clean = host.trim().trimEnd('/')
        if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
        return "http://$clean"
    }

    private fun request(
        host: String,
        token: String,
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        timeoutMs: Int = 6000
    ): Pair<JSONObject?, String?> {
        if (host.isBlank()) return Pair(null, "No Mesh node configured")
        return try {
            val url = URL("${buildBaseUrl(host)}$path")
            val conn = (url.openConnection() as HttpURLConnection).apply {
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
                Pair(null, "HTTP $code: ${text.take(120)}")
            }
        } catch (e: Exception) {
            Pair(null, e.message ?: "Connection failed")
        }
    }

    /** Zero-Touch Local Wi-Fi Auto-Discovery via UDP Broadcast Beacon (No QR needed). */
    fun discoverNodes(timeoutMs: Int = 2200): List<DiscoveredNode> {
        val found = LinkedHashMap<String, DiscoveredNode>()
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket().apply {
                broadcast = true
                soTimeout = 450
            }
            val probe = "GHOSTDIVE_DISCOVER".toByteArray(Charsets.UTF_8)
            val targets = listOf("255.255.255.255")
            for (t in targets) {
                try {
                    val pkt = DatagramPacket(probe, probe.size, InetAddress.getByName(t), DISCOVERY_PORT)
                    sock.send(pkt)
                } catch (_: Exception) {}
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val resp = DatagramPacket(buf, buf.size)
                    sock.receive(resp)
                    val msg = String(resp.data, 0, resp.length, Charsets.UTF_8).trim()
                    if (msg.startsWith("{")) {
                        val js = JSONObject(msg)
                        if (js.optString("service") == "ghostdive") {
                            val ip = js.optString("ip").ifBlank { resp.address.hostAddress ?: "" }
                            val port = js.optInt("port", 8765)
                            val name = js.optString("name", "GhostDive PC")
                            val ver = js.optString("v", "3.4")
                            if (ip.isNotBlank()) {
                                found["$ip:$port"] = DiscoveredNode(name, ip, port, ver)
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Timeout slice, keep waiting until deadline
                }
            }
        } catch (_: Exception) {
        } finally {
            try { sock?.close() } catch (_: Exception) {}
        }
        return found.values.toList()
    }

    fun fetchStatus(host: String, token: String): MeshStatus {
        val (json, err) = request(host, token, "/status", "GET", timeoutMs = 4500)
        if (err != null || json == null) return MeshStatus(online = false, error = err ?: "Unreachable")
        return MeshStatus(
            online = true,
            hostName = json.optString("host", "Desktop"),
            osName = json.optString("os", "PC"),
            state = json.optString("status", "IDLE"),
            running = json.optBoolean("running", false),
            paused = json.optBoolean("paused", false),
            eventId = json.optInt("event_id", 0),
            lastAlert = json.optString("last_alert", ""),
            pendingPhoneGoal = json.optString("pending_phone_goal", "")
        )
    }

    fun pingStatus(host: String, token: String): Pair<String?, String?> {
        val st = fetchStatus(host, token)
        return if (!st.online) Pair(null, st.error)
        else Pair("Online • ${st.hostName} (${st.osName}) [${st.state}]", null)
    }

    fun sendLaptopGoal(host: String, token: String, goal: String, phoneFollowup: String = ""): Pair<Boolean, String> {
        val payload = JSONObject().put("goal", goal)
        if (phoneFollowup.isNotBlank()) payload.put("phone_followup", phoneFollowup)
        val (_, err) = request(host, token, "/run", "POST", payload)
        return if (err == null) Pair(true, "Dispatched to Laptop") else Pair(false, err)
    }

    fun teleportOtp(host: String, token: String, otp: String): Pair<Boolean, String> {
        val (_, err) = request(host, token, "/otp", "POST", JSONObject().put("otp", otp))
        return if (err == null) Pair(true, "OTP teleported") else Pair(false, err)
    }

    fun pushClipboard(host: String, token: String, text: String): Pair<Boolean, String> {
        val (_, err) = request(host, token, "/clipboard", "POST", JSONObject().put("text", text))
        return if (err == null) Pair(true, "Clipboard pushed to Laptop") else Pair(false, err)
    }

    fun pullClipboard(host: String, token: String): Pair<String?, String?> {
        val (json, err) = request(host, token, "/clipboard", "GET")
        if (err != null || json == null) return Pair(null, err ?: "Failed")
        return Pair(json.optString("text", ""), null)
    }

    fun dropFile(host: String, token: String, filename: String, bytes: ByteArray): Pair<Boolean, String> {
        if (bytes.size > 12 * 1024 * 1024) return Pair(false, "File too large (max 12 MB)")
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val body = JSONObject().put("filename", filename).put("data_b64", b64)
        val (json, err) = request(host, token, "/file", "POST", body, timeoutMs = 20000)
        if (err != null) return Pair(false, err)
        val saved = json?.optString("filename", filename) ?: filename
        return Pair(true, "GhostBeam delivered: $saved")
    }

    fun fetchScreenPeek(host: String, token: String): Pair<ByteArray?, String?> {
        val (json, err) = request(host, token, "/screenshot", "GET", timeoutMs = 8000)
        if (err != null || json == null) return Pair(null, err ?: "Peek unavailable")
        val b64 = json.optString("jpeg_b64", "")
        if (b64.isBlank()) return Pair(null, json.optString("error", "No screenshot"))
        return try {
            Pair(Base64.decode(b64, Base64.DEFAULT), null)
        } catch (e: Exception) {
            Pair(null, e.message ?: "Decode error")
        }
    }

    fun sendControl(host: String, token: String, action: String): Pair<Boolean, String> {
        val (_, err) = request(host, token, "/$action", "POST", JSONObject())
        return if (err == null) Pair(true, "Sent $action") else Pair(false, err)
    }
}
