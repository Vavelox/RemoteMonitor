package com.example.rmvp

import android.content.Context
import android.media.projection.MediaProjection
import org.json.JSONObject
import org.webrtc.*
import java.util.concurrent.Executors

class WebRtcClient(private val ctx: Context) {

    private val egl = EglBase.create()
    private val executor = Executors.newSingleThreadExecutor()

    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var capturer: ScreenCapturer? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var send: ((JSONObject) -> Unit)? = null

    private var remoteReady = false
    private val pendingIce = mutableListOf<IceCandidate>()

    fun attachSignaler(s: (JSONObject) -> Unit) {
        send = s
    }

    fun start(projection: MediaProjection, enableMic: Boolean) {
        executor.execute {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(ctx)
                    .createInitializationOptions()
            )

            val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
            val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)

            factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(encoderFactory)
                .setVideoDecoderFactory(decoderFactory)
                .createPeerConnectionFactory()

            val dm = ctx.resources.displayMetrics
            val (capW, capH) = scaledDimensions(dm.widthPixels, dm.heightPixels, 1280)

            val vs = factory!!.createVideoSource(true)
            videoSource = vs

            val helper = SurfaceTextureHelper.create("cap", egl.eglBaseContext)
            surfaceHelper = helper

            val sc = ScreenCapturer(ctx, projection, capW, capH)
            capturer = sc
            // Исправленная строка инициализации (добавлен ctx)
            sc.initialize(helper, ctx, object : CapturerObserver {
                override fun onCapturerStarted(success: Boolean) {}
                override fun onCapturerStopped() {}
                override fun onFrameCaptured(frame: VideoFrame?) {
                    vs.capturerObserver.onFrameCaptured(frame)
                }
            })
            sc.startCapture(capW, capH, 30)

            videoTrack = factory!!.createVideoTrack("screen", vs)

            if (enableMic) {
                val asrc = factory!!.createAudioSource(MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                })
                audioSource = asrc
                audioTrack = factory!!.createAudioTrack("mic", asrc)
            }

            createPeerConnectionLocked()
        }
    }

    fun resetPeer() {
        executor.execute {
            createPeerConnectionLocked()
        }
    }

    private fun createPeerConnectionLocked() {
        remoteReady = false
        pendingIce.clear()
        pc?.close()
        pc = null

        val f = factory ?: return
        val ice = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
        )
        val cfg = PeerConnection.RTCConfiguration(ice).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val peer = f.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) {
                send?.invoke(
                    JSONObject().put("type", "ice")
                        .put(
                            "candidate",
                            JSONObject()
                                .put("candidate", c.sdp)
                                .put("sdpMid", c.sdpMid)
                                .put("sdpMLineIndex", c.sdpMLineIndex)
                        )
                )
            }

            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {
                if (s == PeerConnection.IceConnectionState.FAILED) {
                    executor.execute { pc?.restartIce() }
                }
            }

            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(p: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(d: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver?, m: Array<out MediaStream>?) {}
        }) ?: return

        videoTrack?.let { peer.addTrack(it, listOf("stream")) }
        audioTrack?.let { peer.addTrack(it, listOf("stream")) }
        pc = peer
    }

    fun onSignal(msg: JSONObject) {
        executor.execute {
            val peer = pc ?: return@execute
            when (msg.optString("type")) {
                "offer" -> {
                    val offer = SessionDescription(
                        SessionDescription.Type.OFFER,
                        msg.getString("sdp")
                    )
                    peer.setRemoteDescription(object : SimpleSdp() {
                        override fun onSetSuccess() {
                            executor.execute {
                                remoteReady = true
                                pendingIce.forEach { peer.addIceCandidate(it) }
                                pendingIce.clear()

                                peer.createAnswer(object : SimpleSdp() {
                                    override fun onCreateSuccess(sdp: SessionDescription?) {
                                        val answer = sdp ?: return
                                        peer.setLocalDescription(object : SimpleSdp() {
                                            override fun onSetSuccess() {
                                                send?.invoke(
                                                    JSONObject()
                                                        .put("type", "answer")
                                                        .put("sdp", answer.description)
                                                )
                                            }
                                        }, answer)
                                    }
                                }, MediaConstraints())
                            }
                        }
                    }, offer)
                }

                "ice" -> {
                    val c = msg.optJSONObject("candidate") ?: return@execute
                    val candidate = IceCandidate(
                        c.getString("sdpMid"),
                        c.getInt("sdpMLineIndex"),
                        c.getString("candidate")
                    )
                    if (remoteReady) {
                        peer.addIceCandidate(candidate)
                    } else {
                        pendingIce += candidate
                    }
                }
            }
        }
    }

    fun stop() {
        executor.execute {
            try { capturer?.stopCapture() } catch (_: Exception) {}
            try { capturer?.dispose() } catch (_: Exception) {}
            try { videoTrack?.dispose() } catch (_: Exception) {}
            try { videoSource?.dispose() } catch (_: Exception) {}
            try { audioTrack?.dispose() } catch (_: Exception) {}
            try { audioSource?.dispose() } catch (_: Exception) {}
            try { surfaceHelper?.dispose() } catch (_: Exception) {}
            try { pc?.close() } catch (_: Exception) {}
            try { factory?.dispose() } catch (_: Exception) {}
            try { egl.release() } catch (_: Exception) {}
        }
        executor.shutdown()
    }

    private fun scaledDimensions(srcW: Int, srcH: Int, maxDim: Int): Pair<Int, Int> {
        val longest = maxOf(srcW, srcH).coerceAtLeast(1)
        val scale = if (longest > maxDim) maxDim.toFloat() / longest else 1f
        val w = ((srcW * scale).toInt() / 2) * 2
        val h = ((srcH * scale).toInt() / 2) * 2
        return w.coerceAtLeast(2) to h.coerceAtLeast(2)
    }
}

open class SimpleSdp : SdpObserver {
    override fun onCreateSuccess(sdp: SessionDescription?) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) {}
    override fun onSetFailure(e: String?) {}
}
