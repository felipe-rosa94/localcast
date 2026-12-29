package com.localcast.mobile.webrtc

import android.content.Context
import android.media.projection.MediaProjection
import android.os.Handler
import android.util.Log
import com.localcast.mobile.capture.ScreenCapturer
import com.localcast.mobile.signaling.withOpusBitrate
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper

private const val AUDIO_BITRATE = 128_000

class WebRtcSender(
    context: Context,
    projection: MediaProjection,
    private val quality: Int,
    private val handler: Handler,
    private val listener: Listener
) {
    interface Listener {
        fun onOffer(sdp: String)
        fun onLocalCandidate(candidate: String, sdpMid: String, sdpMLineIndex: Int)
        fun onConnected()
        fun onFailed(message: String)
    }

    private val videoBitrate = if (quality >= 1080) 10_000_000 else 5_000_000
    private val eglBase: EglBase
    private val audio: PlaybackAudio
    private val factory: PeerConnectionFactory

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions()
        )
        eglBase = EglBase.create()
        audio = PlaybackAudio(context.applicationContext, projection) {
            handler.post { listener.onFailed("Não foi possível capturar o áudio do telefone.") }
        }
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audio.module)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        audio.module.release()
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            Log.i(TAG, "ICE connection: $state")
        }
        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            Log.i(TAG, "Peer connection: $newState")
            handler.post {
                if (closed) return@post
                when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> listener.onConnected()
                    PeerConnection.PeerConnectionState.FAILED -> listener.onFailed("A conexão com a TV foi perdida.")
                    else -> {}
                }
            }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(candidate: IceCandidate) {
            handler.post {
                if (!closed) listener.onLocalCandidate(candidate.sdp, candidate.sdpMid, candidate.sdpMLineIndex)
            }
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
    }

    private val peerConnection = factory.createPeerConnection(
        PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        },
        observer
    )!!

    private val videoSource = factory.createVideoSource(false)
    private val videoTrack = factory.createVideoTrack("localcast-video", videoSource)
    private val audioSource = factory.createAudioSource(MediaConstraints().apply {
        listOf("googEchoCancellation", "googAutoGainControl", "googNoiseSuppression", "googHighpassFilter")
            .forEach { mandatory.add(MediaConstraints.KeyValuePair(it, "false")) }
    })
    private val audioTrack = factory.createAudioTrack("localcast-audio", audioSource)
    private val helper = SurfaceTextureHelper.create("LocalCast-Capture", eglBase.eglBaseContext)
    val capturer = ScreenCapturer(context, projection, helper, videoSource.capturerObserver, quality, handler)

    private val videoTransceiver = addSendOnly(videoTrack)
    private val audioTransceiver = addSendOnly(audioTrack)
    private val pendingRemote = ArrayList<IceCandidate>()
    private var answerApplied = false
    private var closed = false

    private fun addSendOnly(track: MediaStreamTrack) = peerConnection.addTransceiver(
        track,
        RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("localcast"))
    )

    fun start() {
        val codecs = factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs
        videoTransceiver.setCodecPreferences(codecs.sortedBy { if (it.name.equals("H264", true)) 0 else 1 })
        capturer.start()
        peerConnection.createOffer(object : Observer("createOffer") {
            override fun onCreateSuccess(description: SessionDescription) {
                handler.post {
                    if (closed) return@post
                    peerConnection.setLocalDescription(object : Observer("setLocal") {
                        override fun onSetSuccess() {
                            handler.post { if (!closed) listener.onOffer(description.description) }
                        }
                    }, description)
                }
            }
        }, MediaConstraints())
    }

    fun setAnswer(sdp: String) {
        val answer = SessionDescription(SessionDescription.Type.ANSWER, withOpusBitrate(sdp, AUDIO_BITRATE))
        peerConnection.setRemoteDescription(object : Observer("setRemote") {
            override fun onSetSuccess() {
                handler.post {
                    if (closed) return@post
                    answerApplied = true
                    pendingRemote.forEach { peerConnection.addIceCandidate(it) }
                    pendingRemote.clear()
                    tune()
                }
            }
        }, answer)
    }

    private fun tune() {
        setParameters(videoTransceiver) {
            degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            encodings.forEach {
                it.maxBitrateBps = videoBitrate
                it.maxFramerate = 30
            }
        }
        setParameters(audioTransceiver) { encodings.forEach { it.maxBitrateBps = AUDIO_BITRATE } }
        peerConnection.setBitrate(1_000_000, videoBitrate * 6 / 10, videoBitrate + AUDIO_BITRATE * 2)
    }

    private fun setParameters(transceiver: RtpTransceiver, change: RtpParameters.() -> Unit) {
        val parameters = transceiver.sender.parameters
        parameters.change()
        if (!transceiver.sender.setParameters(parameters)) Log.w(TAG, "setParameters refused")
    }

    fun addRemoteCandidate(candidate: String, sdpMid: String, sdpMLineIndex: Int) {
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        if (answerApplied) peerConnection.addIceCandidate(ice) else pendingRemote.add(ice)
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { capturer.stop() }
        runCatching { peerConnection.dispose() }
        runCatching { videoTrack.dispose() }
        runCatching { audioTrack.dispose() }
        runCatching { videoSource.dispose() }
        runCatching { audioSource.dispose() }
        runCatching { helper.dispose() }
        runCatching { factory.dispose() }
        runCatching { eglBase.release() }
    }

    private open inner class Observer(private val label: String) : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) = failed(error)
        override fun onSetFailure(error: String?) = failed(error)

        private fun failed(error: String?) {
            Log.e(TAG, "$label failed: $error")
            handler.post { if (!closed) listener.onFailed("Falha ao negociar o vídeo com a TV.") }
        }
    }

    private companion object {
        const val TAG = "WebRtcSender"
    }
}
