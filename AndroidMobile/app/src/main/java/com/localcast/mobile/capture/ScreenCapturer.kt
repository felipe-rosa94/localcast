package com.localcast.mobile.capture

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame

class ScreenCapturer(
    context: Context,
    private val projection: MediaProjection,
    private val helper: SurfaceTextureHelper,
    private val observer: CapturerObserver,
    private val quality: Int,
    private val handler: Handler
) {
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private var virtualDisplay: VirtualDisplay? = null
    private var surface: Surface? = null
    @Volatile private var lastFrameNs = 0L
    private var stopped = false

    private val repeatFrame = object : Runnable {
        override fun run() {
            if (stopped) return
            if (System.nanoTime() - lastFrameNs > REPEAT_NS) helper.forceFrame()
            handler.postDelayed(this, REPEAT_NS / 1_000_000)
        }
    }

    private fun metrics() = DisplayMetrics().also {
        @Suppress("DEPRECATION")
        displayManager.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
    }

    fun start() {
        val metrics = metrics()
        val target = captureSize(quality)
        helper.setTextureSize(target.width, target.height)
        val output = Surface(helper.surfaceTexture)
        surface = output
        virtualDisplay = projection.createVirtualDisplay(
            "LocalCast", target.width, target.height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, output, null, handler
        )
        observer.onCapturerStarted(true)
        helper.startListening { frame ->
            val now = System.nanoTime()
            lastFrameNs = now
            observer.onFrameCaptured(VideoFrame(frame.buffer, frame.rotation, now))
        }
        handler.post(repeatFrame)
        Log.i(TAG, "capture ${target.width}x${target.height}")
    }

    fun stop() {
        if (stopped) return
        stopped = true
        handler.removeCallbacks(repeatFrame)
        virtualDisplay?.release()
        virtualDisplay = null
        helper.stopListening()
        surface?.release()
        observer.onCapturerStopped()
    }

    private companion object {
        const val TAG = "ScreenCapturer"
        const val REPEAT_NS = 500_000_000L
    }
}
