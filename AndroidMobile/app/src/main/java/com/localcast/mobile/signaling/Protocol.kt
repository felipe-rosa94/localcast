package com.localcast.mobile.signaling

import org.json.JSONObject

sealed class ServerMessage {
    data class AuthOk(val tvName: String) : ServerMessage()
    data class Error(val code: String, val message: String) : ServerMessage()
    data class SdpAnswer(val sdp: String) : ServerMessage()
    data class Ice(val candidate: String, val sdpMid: String, val sdpMLineIndex: Int) : ServerMessage()
    data class Disconnect(val reason: String) : ServerMessage()
}

data class Beacon(val name: String, val port: Int, val busy: Boolean)

object Protocol {
    fun parse(text: String): ServerMessage? = runCatching {
        val json = JSONObject(text)
        when (json.optString("type")) {
            "auth_ok" -> ServerMessage.AuthOk(json.optString("tvName"))
            "error" -> ServerMessage.Error(json.optString("code"), json.optString("message"))
            "sdp_answer" -> ServerMessage.SdpAnswer(json.getString("sdp"))
            "ice_candidate" -> ServerMessage.Ice(
                json.getString("candidate"), json.optString("sdpMid", "0"), json.optInt("sdpMLineIndex", 0)
            )
            "disconnect" -> ServerMessage.Disconnect(json.optString("reason"))
            else -> null
        }
    }.getOrNull()

    fun parseBeacon(text: String): Beacon? = runCatching {
        val json = JSONObject(text)
        val port = json.getInt("port")
        require(port in 1..65535)
        Beacon(json.getString("name"), port, json.optString("state") == "busy")
    }.getOrNull()

    fun auth(pin: String, clientName: String) = message("auth") {
        put("pin", pin)
        put("clientName", clientName)
        put("version", "1")
    }

    fun sdpOffer(sdp: String) = message("sdp_offer") { put("sdp", sdp) }

    fun iceCandidate(candidate: String, sdpMid: String, sdpMLineIndex: Int) = message("ice_candidate") {
        put("candidate", candidate)
        put("sdpMid", sdpMid)
        put("sdpMLineIndex", sdpMLineIndex)
    }

    fun disconnect(reason: String) = message("disconnect") { put("reason", reason) }

    private fun message(type: String, fill: JSONObject.() -> Unit) =
        JSONObject().put("type", type).apply(fill).toString()
}

fun withOpusBitrate(sdp: String, bitrate: Int): String {
    val payload = Regex("""a=rtpmap:(\d+) opus/48000""", RegexOption.IGNORE_CASE).find(sdp)?.groupValues?.get(1)
        ?: return sdp
    return sdp.split("\r\n").joinToString("\r\n") { line ->
        if (line.startsWith("a=fmtp:$payload ") && !line.contains("maxaveragebitrate")) "$line;maxaveragebitrate=$bitrate" else line
    }
}
