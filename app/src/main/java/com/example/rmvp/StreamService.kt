package com.example.rmvp

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat

class StreamService : Service() {

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var webrtc: WebRtcClient? = null
    private var server: SignalHttpServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    companion object {
        private const val CH = "session"
        private const val NID = 42
        private const val E_RES = "res"
        private const val E_DATA = "data"
        private const val E_MIC = "mic"

        fun startIntent(ctx: Context, resultCode: Int, data: Intent, hasMic: Boolean): Intent =
            Intent(ctx, StreamService::class.java).apply {
                putExtra(E_RES, resultCode)
                putExtra(E_DATA, data)
                putExtra(E_MIC, hasMic)
            }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH, "Remote Monitor Session", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rc = intent?.getIntExtra(E_RES, Activity.RESULT_CANCELED) ?: return START_NOT_STICKY
        val data = IntentCompat.getParcelableExtra(intent, E_DATA, Intent::class.java)
            ?: return START_NOT_STICKY
        val hasMic = intent.getBooleanExtra(E_MIC, false)

        cleanupResources()

        val notif = NotificationCompat.Builder(this, CH)
            .setContentTitle("Идёт удалённая сессия")
            .setContentText(if (hasMic) "Экран и микрофон передаются" else "Экран передаётся")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            val fgsType = if (hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NID, notif, fgsType)
        } else {
            startForeground(NID, notif)
        }

        acquireLocks()

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = mpm.getMediaProjection(rc, data)
        if (proj == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = proj

        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }
        projectionCallback = cb
        proj.registerCallback(cb, Handler(Looper.getMainLooper()))

        val w = WebRtcClient(this)
        webrtc = w

        val srv = SignalHttpServer(
            port = 8080,
            onClientConnected = { w.resetPeer() },
            onSignal = { w.onSignal(it) }
        )
        server = srv
        try {
            srv.start(5000, false)
        } catch (e: Exception) {
            e.printStackTrace()
            stopSelf()
            return START_NOT_STICKY
        }

        w.attachSignaler { msg -> srv.send(msg) }
        w.start(proj, hasMic)

        return START_NOT_STICKY
    }

    private fun acquireLocks() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rmvp:stream").apply {
            acquire(6 * 60 * 60 * 1000L)
        }
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "rmvp:wifi").apply {
            acquire()
        }
    }

    private fun cleanupResources() {
        try { webrtc?.stop() } catch (_: Exception) {}
        webrtc = null
        try {
            projectionCallback?.let { projection?.unregisterCallback(it) }
            projection?.stop()
        } catch (_: Exception) {}
        projectionCallback = null
        projection = null
        try { server?.stop() } catch (_: Exception) {}
        server = null
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        wifiLock = null
    }

    override fun onDestroy() {
        cleanupResources()
        super.onDestroy()
    }
}
