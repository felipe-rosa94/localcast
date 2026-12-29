package com.localcast.mobile

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.localcast.mobile.discovery.Tv
import com.localcast.mobile.discovery.TvDiscovery
import com.localcast.mobile.ui.LocalCastApp

class MainActivity : ComponentActivity() {

    private lateinit var discovery: TvDiscovery
    private var selected by mutableStateOf<Tv?>(null)
    private var pin by mutableStateOf("")
    private var quality by mutableIntStateOf(1080)
    private var notice by mutableStateOf<String?>(null)

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasAudioPermission()) requestConsent()
        else notice = "O Android exige a permissão de gravar áudio para enviar o som dos apps; o microfone não é usado."
    }

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val tv = selected ?: return@registerForActivityResult
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            CastService.start(this, CastRequest(tv.host, tv.port, tv.name, pin, quality), data)
            pin = ""
        } else {
            notice = "É preciso permitir a captura de tela para espelhar."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        discovery = TvDiscovery(this)
        val preferences = getSharedPreferences("localcast", Context.MODE_PRIVATE)
        quality = preferences.getInt("quality", 1080)

        setContent {
            val session by CastState.state.collectAsState()
            val tvs by discovery.tvs.collectAsState()
            LocalCastApp(
                session = session,
                tvs = tvs,
                selected = selected,
                pin = pin,
                quality = quality,
                notice = notice,
                onSelect = {
                    selected = it
                    pin = ""
                    clearMessages()
                },
                onBack = {
                    selected = null
                    clearMessages()
                },
                onPin = {
                    pin = it
                    clearMessages()
                },
                onQuality = {
                    quality = it
                    preferences.edit().putInt("quality", it).apply()
                },
                onMirror = ::mirror,
                onStop = { startService(CastService.stopIntent(this)) }
            )
        }
    }

    override fun onStart() {
        super.onStart()
        discovery.start()
    }

    override fun onStop() {
        discovery.stop()
        super.onStop()
    }

    private fun clearMessages() {
        notice = null
        if (CastState.state.value is SessionState.Idle) CastState.state.value = SessionState.Idle()
    }

    private fun hasAudioPermission() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun mirror() {
        clearMessages()
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isEmpty()) requestConsent() else permissions.launch(wanted.toTypedArray())
    }

    private fun requestConsent() {
        consent.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    }
}
