package com.localcast.tv.webrtc

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.localcast.tv.BuildConfig
import org.webrtc.AudioTrack
import org.webrtc.audio.JavaAudioDeviceModule
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import org.webrtc.DataChannel

fun createPeerConnectionFactory(context: Context, eglBase: EglBase): PeerConnectionFactory {
    PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
            .setFieldTrials("WebRTC-ForcePlayoutDelay/min_ms:0,max_ms:40/")
            .createInitializationOptions()
    )
    val audioDeviceModule = JavaAudioDeviceModule.builder(context.applicationContext)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setUseStereoOutput(true)
        .setUseHardwareAcousticEchoCanceler(false)
        .setUseHardwareNoiseSuppressor(false)
        .createAudioDeviceModule()
    val decoderContext = if (BuildConfig.BYTE_BUFFER_DECODER) null else eglBase.eglBaseContext
    val factory = PeerConnectionFactory.builder()
        .setAudioDeviceModule(audioDeviceModule)
        .setVideoDecoderFactory(DefaultVideoDecoderFactory(decoderContext))
        .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
        .createPeerConnectionFactory()
    audioDeviceModule.release()
    return factory
}

private val opusRtpmap = Regex("""a=rtpmap:(\d+) opus/48000""", RegexOption.IGNORE_CASE)

internal fun enableOpusStereo(sdp: String): String {
    val pt = opusRtpmap.find(sdp)?.groupValues?.get(1) ?: return sdp
    return sdp.split("\r\n").joinToString("\r\n") { line ->
        if (line.startsWith("a=fmtp:$pt ") && !line.contains("stereo=1")) "$line;stereo=1;sprop-stereo=1" else line
    }
}

internal fun decoupleAvSync(sdp: String): String {
    var kind: String? = null
    val out = ArrayList<String>()
    for (line in sdp.split("\r\n")) {
        if (line.startsWith("m=")) {
            kind = line.substring(2).substringBefore(' ')
            out.add(line)
            if (kind == "audio" || kind == "video") out.add("a=msid:localcast-$kind localcast-$kind-track")
            continue
        }
        if (kind != null && (line.startsWith("a=msid:") || (line.startsWith("a=ssrc:") && line.contains(" msid:")))) continue
        out.add(line)
    }
    return out.joinToString("\r\n")
}

class WebRtcReceiver(
    factory: PeerConnectionFactory,
    private val renderer: SurfaceViewRenderer,
    private val onAnswer: (String) -> Unit,
    private val onLocalIceCandidate: (String, String?, Int) -> Unit,
    private val onStateChanged: (String) -> Unit = {}
) {
    private val tag = "WebRtcReceiver"
    private val lock = Any()
    private val pendingRemoteIce = ArrayList<IceCandidate>()
    private var remoteDescriptionSet = false
    private var videoTrack: VideoTrack? = null
    @Volatile private var closed = false

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            Log.i(tag, "ICE connection: $state")
            onStateChanged("ice:$state")
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            Log.i(tag, "Peer connection: $newState")
            onStateChanged("pc:$newState")
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}

        override fun onIceCandidate(candidate: IceCandidate) {
            onLocalIceCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex)
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track()
            if (track is VideoTrack) {
                Log.i(tag, "Video track received")
                synchronized(lock) {
                    if (closed) return
                    videoTrack = track
                    track.setEnabled(true)
                    track.addSink(renderer)
                }
            } else if (track is AudioTrack) {
                Log.i(tag, "Audio track received")
                track.setEnabled(true)
            }
        }
    }

    private val peerConnection: PeerConnection? = factory.createPeerConnection(
        PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        },
        observer
    )

    private val statsThread = if (BuildConfig.STATS_LOG) HandlerThread("LocalCast-Stats").apply { start() } else null
    private val statsHandler = statsThread?.let { Handler(it.looper) }
    private val lastVideoStats = HashMap<String, Double>()

    private val statsTask = object : Runnable {
        override fun run() {
            val pc = peerConnection ?: return
            if (closed) return
            pc.getStats { report ->
                for (s in report.statsMap.values) {
                    if (s.type != "inbound-rtp") continue
                    val m = s.members
                    if (m["kind"] == "video") logVideoStats(m) else logAudioStats(m)
                }
            }
            statsHandler?.postDelayed(this, 4000)
        }
    }

    private fun num(m: Map<String, Any>, key: String) = (m[key] as? Number)?.toDouble() ?: 0.0

    private fun delta(m: Map<String, Any>, key: String): Double {
        val now = num(m, key)
        val prev = lastVideoStats.put(key, now) ?: 0.0
        return now - prev
    }

    private fun logVideoStats(m: Map<String, Any>) {
        val decoded = delta(m, "framesDecoded")
        val emitted = delta(m, "jitterBufferEmittedCount")
        val jbMs = if (emitted > 0) delta(m, "jitterBufferDelay") / emitted * 1000 else 0.0
        val decMs = if (decoded > 0) delta(m, "totalDecodeTime") / decoded * 1000 else 0.0
        Log.i(
            tag,
            "video ${m["frameWidth"]}x${m["frameHeight"]} fps=${m["framesPerSecond"]} decoded=${decoded.toInt()} " +
                "dropped=${delta(m, "framesDropped").toInt()} lost=${delta(m, "packetsLost").toInt()} " +
                "jitterBuffer=${"%.0f".format(jbMs)}ms decode=${"%.1f".format(decMs)}ms " +
                "freezes=${m["freezeCount"]} decoder=${m["decoderImplementation"]}"
        )
    }

    private fun logAudioStats(m: Map<String, Any>) {
        val emitted = num(m, "jitterBufferEmittedCount")
        val jbMs = if (emitted > 0) num(m, "jitterBufferDelay") / emitted * 1000 else 0.0
        Log.i(tag, "audio jitterBuffer=${"%.0f".format(jbMs)}ms lost=${m["packetsLost"]} concealed=${m["concealedSamples"]}")
    }

    init {
        statsHandler?.postDelayed(statsTask, 4000)
    }

    fun handleOffer(sdp: String) {
        val pc = peerConnection ?: return
        if (BuildConfig.STATS_LOG) {
            Log.i(tag, "offer msid: " + sdp.lines().filter { it.startsWith("m=") || it.contains("msid") }.joinToString(" | "))
        }
        pc.setRemoteDescription(object : LoggingSdpObserver("setRemote") {
            override fun onSetSuccess() {
                synchronized(lock) {
                    remoteDescriptionSet = true
                    pendingRemoteIce.forEach { pc.addIceCandidate(it) }
                    pendingRemoteIce.clear()
                }
                pc.createAnswer(object : LoggingSdpObserver("createAnswer") {
                    override fun onCreateSuccess(description: SessionDescription?) {
                        if (description == null) return
                        val answer = SessionDescription(description.type, enableOpusStereo(description.description))
                        pc.setLocalDescription(object : LoggingSdpObserver("setLocal") {
                            override fun onSetSuccess() {
                                onAnswer(answer.description)
                            }
                        }, answer)
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, if (BuildConfig.DECOUPLE_AV_SYNC) decoupleAvSync(sdp) else sdp))
    }

    fun addRemoteIceCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int?) {
        val pc = peerConnection ?: return
        val ice = IceCandidate(sdpMid ?: "0", sdpMLineIndex ?: 0, candidate)
        synchronized(lock) {
            if (!remoteDescriptionSet) {
                pendingRemoteIce.add(ice)
                return
            }
        }
        pc.addIceCandidate(ice)
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            videoTrack?.removeSink(renderer)
            videoTrack = null
        }
        statsHandler?.removeCallbacksAndMessages(null)
        statsThread?.quitSafely()
        statsThread?.join(500)
        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (e: Exception) {
            Log.w(tag, "close failed: ${e.message}")
        }
    }

    private open class LoggingSdpObserver(private val label: String) : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {
            Log.e("WebRtcReceiver", "$label create failure: $error")
        }
        override fun onSetFailure(error: String?) {
            Log.e("WebRtcReceiver", "$label set failure: $error")
        }
    }
}
