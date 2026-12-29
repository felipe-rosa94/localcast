package com.localcast.mobile.capture

data class CaptureSize(val width: Int, val height: Int)

fun captureSize(quality: Int): CaptureSize {
    val height = quality / 16 * 16
    return CaptureSize(height * 16 / 9 / 16 * 16, height)
}
