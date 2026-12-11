package com.example.rmvp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var ipText: TextView
    private lateinit var urlHint: TextView

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        launchProjection()
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK && res.data != null) {
            val hasMic = ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            ContextCompat.startForegroundService(
                this, StreamService.startIntent(this, res.resultCode, res.data!!, hasMic)
            )
            val ip = localIp()
            ipText.text = "IP: $ip"
            urlHint.text = "Откройте на ПК: http://$ip:8080/"
            status.text = if (hasMic) {
                "Сессия активна (экран + микрофон). Откройте http://$ip:8080 на ПК."
            } else {
                "Сессия активна (только экран, микрофон не разрешён). Откройте http://$ip:8080 на ПК."
            }
        } else {
            status.text = "Отказ от захвата экрана."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.status)
        ipText = findViewById(R.id.ipText)
        urlHint = findViewById(R.id.urlHint)

        val ip = localIp()
        ipText.text = "IP: $ip"
        urlHint.text = "Откройте на ПК: http://$ip:8080/"

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            val perms = mutableListOf<String>()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                perms += Manifest.permission.RECORD_AUDIO
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                perms += Manifest.permission.POST_NOTIFICATIONS
            }

            if (perms.isEmpty()) {
                launchProjection()
            } else {
                permissionLauncher.launch(perms.toTypedArray())
            }
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, StreamService::class.java))
            status.text = "Сессия остановлена."
        }
    }

    private fun launchProjection() {
        val mgr = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun localIp(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
            "не подключён к Wi-Fi"
        } catch (_: Exception) {
            "не подключён к Wi-Fi"
        }
    }
}
