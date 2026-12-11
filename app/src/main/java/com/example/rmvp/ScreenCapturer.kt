package com.example.rmvp

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import org.webrtc.*

class ScreenCapturer(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val eglCtx: EglBase.Context,
    private val w: Int,
    private val h: Int,
) : VideoCapturer {
    private var helper: SurfaceTextureHelper? = null
    private var display: VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun initialize(sh: SurfaceTextureHelper, context: Context, obs: CapturerObserver) {
        helper = sh
        obs.onCapturerStarted(true)
    }

    override fun startCapture(width: Int, height: Int, fps: Int) {
        display = projection.createVirtualDisplay(
            "screen", w, h, ctx.resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            helper?.surfaceTexture?.surface, null, handler
        )
    }

    override fun stopCapture() { display?.release(); display = null }
    override fun changeCaptureFormat(w: Int, h: Int, fps: Int) {}
    override fun dispose() { helper?.dispose() }
    override fun isScreencast() = true
}
