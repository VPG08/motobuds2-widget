package com.motobuds.widget

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var txtStatus: TextView
    private lateinit var txtBattery: TextView
    private lateinit var txtDebug: TextView

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        txtStatus.text = if (granted) "Status: Bluetooth ready. Add the widget from your home screen." else "Status: Bluetooth permission required."
        if (granted) runRefresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        txtStatus = findViewById(R.id.txt_status)
        txtBattery = findViewById(R.id.txt_battery_main)
        txtDebug = findViewById(R.id.txt_debug_log)

        findViewById<Button>(R.id.btn_main_anc).setOnClickListener { sendMode(NoiseMode.ANC) }
        findViewById<Button>(R.id.btn_main_adaptive).setOnClickListener { sendMode(NoiseMode.ADAPTIVE) }
        findViewById<Button>(R.id.btn_main_transp).setOnClickListener { sendMode(NoiseMode.TRANSPARENCY) }
        findViewById<Button>(R.id.btn_main_off).setOnClickListener { sendMode(NoiseMode.OFF) }
        findViewById<Button>(R.id.btn_main_refresh).setOnClickListener { runRefresh() }
        findViewById<Button>(R.id.btn_main_open_moto).setOnClickListener {
            val launch = packageManager.getLaunchIntentForPackage("com.motorola.motobuds")
            if (launch != null) startActivity(launch)
            else Toast.makeText(this, "Moto Buds app not installed", Toast.LENGTH_SHORT).show()
        }

        ensureBluetoothPermissions()
    }

    private fun ensureBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val needed = listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            ).filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

            if (needed.isNotEmpty()) {
                permissionLauncher.launch(needed.toTypedArray())
                return
            }
        }
        txtStatus.text = "Status: Bluetooth ready. Add the widget from your home screen."
        runRefresh()
    }

    private fun sendMode(mode: NoiseMode) {
        txtStatus.text = "Sending ${mode.label}..."
        executor.execute {
            val res = MotoBudsBluetoothManager(this).sendNoiseMode(mode)
            MotoBudsWidgetProvider.saveState(this, res.deviceName, res.battery.formatShort(), if (res.success) mode else null)
            MotoBudsWidgetProvider.updateAllWidgets(this)
            runOnUiThread {
                txtStatus.text = if (res.success) "Connected: ${res.deviceName} (${mode.label})" else "Could not reach ${res.deviceName}"
                txtBattery.text = "Battery: ${res.battery.formatShort()}"
                txtDebug.text = res.debugLog
            }
        }
    }

    private fun runRefresh() {
        txtStatus.text = "Reading Moto Buds battery..."
        executor.execute {
            val res = MotoBudsBluetoothManager(this).refreshBattery()
            MotoBudsWidgetProvider.saveState(this, res.deviceName, res.battery.formatShort(), null)
            MotoBudsWidgetProvider.updateAllWidgets(this)
            runOnUiThread {
                txtStatus.text = "Device: ${res.deviceName}"
                txtBattery.text = "Battery: ${res.battery.formatShort()}"
                txtDebug.text = res.debugLog
            }
        }
    }
}
