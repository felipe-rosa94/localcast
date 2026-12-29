package com.localcast.mobile

import com.localcast.mobile.signaling.Beacon
import com.localcast.mobile.signaling.Protocol
import com.localcast.mobile.signaling.ServerMessage
import com.localcast.mobile.signaling.withOpusBitrate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProtocolTest {
    @Test
    fun parsesServerMessages() {
        assertEquals(ServerMessage.AuthOk("Sala"), Protocol.parse("""{"type":"auth_ok","sessionToken":"t","tvName":"Sala"}"""))
        assertEquals(
            ServerMessage.Error("INVALID_PIN", "PIN incorreto"),
            Protocol.parse("""{"type":"error","code":"INVALID_PIN","message":"PIN incorreto"}""")
        )
        assertEquals(ServerMessage.SdpAnswer("v=0"), Protocol.parse("""{"type":"sdp_answer","sdp":"v=0"}"""))
        assertEquals(
            ServerMessage.Ice("candidate:1", "1", 1),
            Protocol.parse("""{"type":"ice_candidate","candidate":"candidate:1","sdpMid":"1","sdpMLineIndex":1}""")
        )
        assertEquals(ServerMessage.Disconnect("tv_terminated"), Protocol.parse("""{"type":"disconnect","reason":"tv_terminated"}"""))
    }

    @Test
    fun ignoresInvalidMessages() {
        assertNull(Protocol.parse("nope"))
        assertNull(Protocol.parse("""{"type":"other"}"""))
        assertNull(Protocol.parse("""{"type":"sdp_answer"}"""))
    }

    @Test
    fun buildsAuth() {
        val json = JSONObject(Protocol.auth("1234", "Celular"))
        assertEquals("auth", json.getString("type"))
        assertEquals("1234", json.getString("pin"))
        assertEquals("Celular", json.getString("clientName"))
        assertEquals("1", json.getString("version"))
    }

    @Test
    fun parsesBeacons() {
        assertEquals(Beacon("Sala", 8765, true), Protocol.parseBeacon("""{"name":"Sala","port":8765,"state":"busy","ver":"1"}"""))
        assertNull(Protocol.parseBeacon("""{"name":"Sala","port":0}"""))
    }

    @Test
    fun raisesOpusBitrateOnce() {
        val sdp = "a=rtpmap:111 opus/48000/2\r\na=fmtp:111 minptime=10;stereo=1"
        val changed = withOpusBitrate(sdp, 128000)
        assertEquals("$sdp;maxaveragebitrate=128000", changed)
        assertEquals(changed, withOpusBitrate(changed, 128000))
    }
}
