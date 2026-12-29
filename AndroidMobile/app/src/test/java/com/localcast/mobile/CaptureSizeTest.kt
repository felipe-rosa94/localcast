package com.localcast.mobile

import com.localcast.mobile.capture.CaptureSize
import com.localcast.mobile.capture.captureSize
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureSizeTest {
    @Test
    fun usesWidescreenCanvasInMultiplesOfSixteen() {
        assertEquals(CaptureSize(1280, 720), captureSize(720))
        assertEquals(CaptureSize(1904, 1072), captureSize(1080))
    }
}
