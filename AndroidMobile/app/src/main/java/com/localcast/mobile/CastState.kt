package com.localcast.mobile

import kotlinx.coroutines.flow.MutableStateFlow

sealed class SessionState {
    data class Idle(val error: String? = null, val retryPin: Boolean = false) : SessionState()
    data class Connecting(val tvName: String) : SessionState()
    data class Mirroring(val tvName: String, val since: Long) : SessionState()
}

object CastState {
    val state = MutableStateFlow<SessionState>(SessionState.Idle())
}
