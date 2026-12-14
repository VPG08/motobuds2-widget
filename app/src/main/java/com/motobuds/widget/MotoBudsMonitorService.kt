package com.motobuds.widget

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.IOException
import java.util.concurrent.Executors

class MotoBudsMonitorService : Service() {

    companion object {
        const val CHANNEL_ID = "motobuds_monitor"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.motobuds.widget.monitor.START"
        const val ACTION_SEND_MODE = "com.motobuds.widget.monitor.SEND_MODE"
        const val ACTION_REFRESH = "com.motobuds.widget.monitor.REFRESH"
        const val ACTION_STOP = "com.motobuds.widget.monitor.STOP"
        const val EXTRA_MODE = "extra_mode"
    }

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val readerExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var running = false

    @Volatile
    private var currentDeviceName: String = "Moto Buds 2"

    @Volatile
    private var currentBattery: BudsBattery = BudsBattery()

    @Volatile
    private var currentMode: NoiseMode? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        val action = intent?.action ?: ACTION_START

        if (action == ACTION_STOP) {
            closeSocket()
            running = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        ioExecutor.execute {
            when (action) {
                ACTION_SEND_MODE -> {
                    val modeName = intent?.getStringExtra(EXTRA_MODE)
                    val mode = modeName?.let { runCatching { NoiseMode.valueOf(it) }.getOrNull() }
                    if (mode != null) {
                        handleSendMode(mode)
                    }
                }
                ACTION_REFRESH -> handleRefresh()
                else -> ensureConnected()
            }
        }

        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun ensureConnected(): BluetoothSocket? {
        val existing = socket
        if (existing != null && existing.isConnected) {
            return existing
        }
        closeSocket()

        val btManager = MotoBudsBluetoothManager(this)
        val device = btManager.findPairedMotoBuds() ?: return null
        currentDeviceName = device.name ?: "Moto Buds 2"

        val newSocket = btManager.openRfcommSocketPublic(device) ?: return null
        socket = newSocket
        running = true

        // Sync initial L/Case/R battery and ANC mode
        try {
            val out = newSocket.outputStream
            out.write(MotoBudsProtocol.buildBatteryQueryPacket())
            out.flush()
            out.write(MotoBudsProtocol.buildAncQueryPacket())
            out.flush()
        } catch (_: IOException) {
            closeSocket()
            return null
        }

        startReaderLoop(newSocket)
        return newSocket
    }

    private fun startReaderLoop(activeSocket: BluetoothSocket) {
        readerExecutor.execute {
            val buf = ByteArray(1024)
            try {
                val input = activeSocket.inputStream
                while (running && activeSocket.isConnected) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    val bytes = buf.copyOf(read)

                    val parsedAnc = MotoBudsProtocol.parseAncResponse(bytes)
                    val parsedBatt = MotoBudsProtocol.parseBatteryResponse(bytes)

                    if (parsedAnc != null || parsedBatt != null) {
                        if (parsedAnc != null) {
                            currentMode = parsedAnc
                        }
                        if (parsedBatt != null) {
                            currentBattery = parsedBatt
                        }
                        saveAndNotifyWidget()
                    }
                }
            } catch (_: IOException) {
                // Socket closed or earbuds disconnected
            } finally {
                if (socket == activeSocket) {
                    closeSocket()
                }
            }
        }
    }

    private fun handleSendMode(mode: NoiseMode) {
        val sock = ensureConnected()
        if (sock != null) {
            try {
                val out = sock.outputStream
                out.write(MotoBudsProtocol.buildNoiseControlPacket(mode))
                out.flush()
                currentMode = mode
                saveAndNotifyWidget()
                return
            } catch (_: IOException) {
                closeSocket()
            }
        }
        // Fallback if persistent socket failed
        val res = MotoBudsBluetoothManager(this).sendNoiseMode(mode)
        currentDeviceName = res.deviceName
        currentBattery = res.battery
        if (res.success) {
            currentMode = mode
        }
        saveAndNotifyWidget()
    }

    private fun handleRefresh() {
        val sock = ensureConnected()
        if (sock != null) {
            try {
                val out = sock.outputStream
                out.write(MotoBudsProtocol.buildBatteryQueryPacket())
                out.flush()
                out.write(MotoBudsProtocol.buildAncQueryPacket())
                out.flush()
                return
            } catch (_: IOException) {
                closeSocket()
            }
        }
        val res = MotoBudsBluetoothManager(this).refreshBattery()
        currentDeviceName = res.deviceName
        currentBattery = res.battery
        if (res.activeMode != null) {
            currentMode = res.activeMode
        }
        saveAndNotifyWidget()
    }

    private fun saveAndNotifyWidget() {
        MotoBudsWidgetProvider.saveState(
            context = this,
            deviceName = currentDeviceName,
            batteryText = currentBattery.formatShort(),
            activeMode = currentMode,
            battLeft = currentBattery.left,
            battCase = currentBattery.caseLevel,
            battRight = currentBattery.right
        )
        MotoBudsWidgetProvider.updateAllWidgets(this)
    }

    private fun closeSocket() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        socket = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Moto Buds Monitor",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Keeps widget synced with Moto Buds 2"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Moto Buds 2")
            .setContentText("Syncing ANC & battery")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        closeSocket()
        ioExecutor.shutdownNow()
        readerExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
