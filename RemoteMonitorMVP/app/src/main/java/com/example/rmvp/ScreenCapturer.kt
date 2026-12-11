package com.example.rmvp

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer

class ScreenCapturer(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val w: Int,
    private val h: Int,
) : VideoCapturer {
    private var helper: SurfaceTextureHelper? = null
    private var observer: CapturerObserver? = null
    private var display: VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun initialize(
        sh: SurfaceTextureHelper,
        appContext: Context,
        obs: CapturerObserver
    ) {
        helper = sh
        observer = obs
    }

    override fun startCapture(width: Int, height: Int, fps: Int) {
        val sh = helper ?: return
        val capW = if (width > 0) width else w
        val capH = if (height > 0) height else h
        sh.setTextureSize(capW, capH)
        sh.startListening(observer)
        display = projection.createVirtualDisplay(
            "screen",
            capW,
            capH,
            ctx.resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            sh.surface,
            null,
            handler
        )
        observer?.onCapturerStarted(true)
    }

    override fun stopCapture() {
        helper?.stopListening()
        display?.release()
        display = null
        observer?.onCapturerStopped()
    }

    override fun changeCaptureFormat(width: Int, height: Int, fps: Int) {}

    override fun dispose() {
        stopCapture()
    }

    override fun isScreencast(): Boolean = true
}
