package com.localcast.mobile

import android.content.Context
import android.media.projection.MediaProjection
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.localcast.mobile.signaling.Protocol
import com.localcast.mobile.signaling.ServerMessage
import com.localcast.mobile.signaling.SignalingClient
import com.localcast.mobile.webrtc.WebRtcSender

data class CastRequest(val host: String, val port: Int, val tvName: String, val pin: String, val quality: Int)

private const val TIMEOUT_MS = 15_000L

class CastSession(
    private val context: Context,
    private val request: CastRequest,
    createProjection: () -> MediaProjection,
    private val onEnded: () -> Unit
) : WebRtcSender.Listener {

    private val thread = HandlerThread("LocalCast-Session").apply { start() }
    private val handler = Handler(thread.looper)
    private val projection = createProjection()
    private var signaling: SignalingClient? = null
    private var sender: WebRtcSender? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tvName = request.tvName
    private var offerSent = false
    private val pendingLocal = ArrayList<String>()
    private var connected = false
    @Volatile private var ended = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() = end("O compartilhamento de tela foi encerrado pelo Android.")
    }

    private val timeout = Runnable {
        end(if (offerSent) "A TV não concluiu a conexão de vídeo em 15 s." else "A TV não respondeu em 15 s.")
    }

    init {
        projection.registerCallback(projectionCallback, handler)
        handler.post { guarded { connect() } }
    }

    private fun guarded(block: () -> Unit) {
        if (ended) return
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "session failure", e)
            end("Não foi possível iniciar o espelhamento.")
        }
    }

    private fun connect() {
        acquireLocks()
        handler.postDelayed(timeout, TIMEOUT_MS)
        signaling = SignalingClient(
            request.host,
            request.port,
            onOpened = { handler.post { guarded { signaling?.sendSafely(Protocol.auth(request.pin, clientName())) } } },
            onMessageReceived = { message -> handler.post { guarded { receive(message) } } },
            onClosed = {
                if (!ended) handler.post {
                    end(if (connected) "A conexão com a TV foi encerrada." else "Não foi possível conectar à TV em ${request.host}.")
                }
            }
        ).also { it.connect() }
    }

    private fun receive(message: ServerMessage) {
        when (message) {
            is ServerMessage.AuthOk -> {
                tvName = message.tvName.ifBlank { tvName }
                handler.removeCallbacks(timeout)
                handler.postDelayed(timeout, TIMEOUT_MS)
                sender = WebRtcSender(context, projection, request.quality, handler, this).also { it.start() }
            }
            is ServerMessage.Error -> end(
                message.message,
                retryPin = message.code == "INVALID_PIN" || message.code == "PIN_EXPIRED"
            )
            is ServerMessage.SdpAnswer -> sender?.setAnswer(message.sdp)
            is ServerMessage.Ice -> sender?.addRemoteCandidate(message.candidate, message.sdpMid, message.sdpMLineIndex)
            is ServerMessage.Disconnect -> end("A TV encerrou o espelhamento.")
        }
    }

    override fun onOffer(sdp: String) {
        signaling?.sendSafely(Protocol.sdpOffer(sdp))
        offerSent = true
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, TIMEOUT_MS)
        pendingLocal.forEach { signaling?.sendSafely(it) }
        pendingLocal.clear()
    }

    override fun onLocalCandidate(candidate: String, sdpMid: String, sdpMLineIndex: Int) {
        val message = Protocol.iceCandidate(candidate, sdpMid, sdpMLineIndex)
        if (offerSent) signaling?.sendSafely(message) else pendingLocal.add(message)
    }

    override fun onConnected() {
        if (ended || connected) return
        connected = true
        handler.removeCallbacks(timeout)
        CastState.state.value = SessionState.Mirroring(tvName, SystemClock.elapsedRealtime())
    }

    override fun onFailed(message: String) = end(message)

    fun stop() {
        if (!ended) handler.post { end(null) }
    }

    private fun end(error: String?, retryPin: Boolean = false) {
        if (ended) return
        ended = true
        Log.i(TAG, "session end: ${error ?: "stopped by user"}")
        handler.removeCallbacksAndMessages(null)
        signaling?.let {
            it.sendSafely(Protocol.disconnect("mobile_stopped"))
            runCatching { it.close() }
        }
        runCatching { sender?.close() }
        runCatching { projection.unregisterCallback(projectionCallback) }
        runCatching { projection.stop() }
        releaseLocks()
        CastState.state.value = SessionState.Idle(error, retryPin)
        onEnded()
        thread.quitSafely()
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        wifiLock = context.applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "LocalCast:wifi")
            .apply { acquire() }
        wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "LocalCast:screen")
            .apply { acquire() }
    }

    private fun releaseLocks() {
        wifiLock?.let { if (it.isHeld) it.release() }
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    private fun clientName() =
        Settings.Global.getString(context.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private companion object {
        const val TAG = "CastSession"
    }
}
