package com.localcast.mobile.signaling

import org.java_websocket.client.WebSocketClient
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.handshake.ServerHandshake
import java.net.URI

class SignalingClient(
    host: String,
    port: Int,
    private val onOpened: () -> Unit,
    private val onMessageReceived: (ServerMessage) -> Unit,
    private val onClosed: () -> Unit
) : WebSocketClient(URI("ws", null, host, port, null, null, null), Draft_6455(), null, 5000) {

    init {
        connectionLostTimeout = 10
    }

    override fun onOpen(handshake: ServerHandshake?) = onOpened()

    override fun onMessage(message: String) {
        Protocol.parse(message)?.let(onMessageReceived)
    }

    override fun onClose(code: Int, reason: String?, remote: Boolean) = onClosed()

    override fun onError(ex: Exception?) {}

    fun sendSafely(text: String) {
        runCatching { if (isOpen) send(text) }
    }
}
