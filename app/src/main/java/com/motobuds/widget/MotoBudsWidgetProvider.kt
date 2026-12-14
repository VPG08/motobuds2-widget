package com.motobuds.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.util.concurrent.Executors

class MotoBudsWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_SET_MODE = "com.motobuds.widget.ACTION_SET_MODE"
        const val ACTION_REFRESH = "com.motobuds.widget.ACTION_REFRESH"
        const val ACTION_OPEN_APP = "com.motobuds.widget.ACTION_OPEN_APP"
        const val EXTRA_MODE = "extra_mode"
        private const val PREFS_NAME = "motobuds_widget_state"
        private val executor = Executors.newSingleThreadExecutor()

        fun saveState(context: Context, name: String, battText: String, mode: NoiseMode?) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            prefs.putString("name", name)
            prefs.putString("batt", battText)
            if (mode != null) prefs.putString("mode", mode.name)
            prefs.apply()
        }

        fun updateAllWidgets(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, MotoBudsWidgetProvider::class.java))
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val name = prefs.getString("name", "Moto Buds 2") ?: "Moto Buds 2"
            val batt = prefs.getString("batt", "--%") ?: "--%"
            val modeName = prefs.getString("mode", null)

            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_motobuds)
                views.setTextViewText(R.id.txt_device_name, name)
                views.setTextViewText(R.id.txt_battery, batt)

                views.setInt(R.id.btn_anc, "setBackgroundResource", if (modeName == NoiseMode.ANC.name) R.drawable.pill_active else R.drawable.pill_inactive)
                views.setInt(R.id.btn_adaptive, "setBackgroundResource", if (modeName == NoiseMode.ADAPTIVE.name) R.drawable.pill_active else R.drawable.pill_inactive)
                views.setInt(R.id.btn_transparency, "setBackgroundResource", if (modeName == NoiseMode.TRANSPARENCY.name) R.drawable.pill_active else R.drawable.pill_inactive)
                views.setInt(R.id.btn_off, "setBackgroundResource", if (modeName == NoiseMode.OFF.name) R.drawable.pill_active else R.drawable.pill_inactive)

                views.setOnClickPendingIntent(R.id.txt_device_name, buildBroadcastIntent(context, ACTION_OPEN_APP, 10))
                views.setOnClickPendingIntent(R.id.btn_refresh, buildBroadcastIntent(context, ACTION_REFRESH, 11))
                views.setOnClickPendingIntent(R.id.btn_anc, buildModeIntent(context, NoiseMode.ANC, 21))
                views.setOnClickPendingIntent(R.id.btn_adaptive, buildModeIntent(context, NoiseMode.ADAPTIVE, 22))
                views.setOnClickPendingIntent(R.id.btn_transparency, buildModeIntent(context, NoiseMode.TRANSPARENCY, 23))
                views.setOnClickPendingIntent(R.id.btn_off, buildModeIntent(context, NoiseMode.OFF, 24))

                mgr.updateAppWidget(id, views)
            }
        }

        private fun buildBroadcastIntent(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, MotoBudsWidgetProvider::class.java).apply { this.action = action }
            return PendingIntent.getBroadcast(context, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun buildModeIntent(context: Context, mode: NoiseMode, reqCode: Int): PendingIntent {
            val intent = Intent(context, MotoBudsWidgetProvider::class.java).apply {
                action = ACTION_SET_MODE
                putExtra(EXTRA_MODE, mode.name)
            }
            return PendingIntent.getBroadcast(context, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAllWidgets(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_OPEN_APP -> {
                val launch = context.packageManager.getLaunchIntentForPackage("com.motorola.motobuds")
                    ?: Intent(context, MainActivity::class.java)
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
            }
            ACTION_SET_MODE -> {
                val modeStr = intent.getStringExtra(EXTRA_MODE) ?: return
                val mode = runCatching { NoiseMode.valueOf(modeStr) }.getOrNull() ?: return
                val pending = goAsync()
                executor.execute {
                    try {
                        val res = MotoBudsBluetoothManager(context).sendNoiseMode(mode)
                        saveState(context, res.deviceName, res.battery.formatShort(), if (res.success) mode else null)
                        updateAllWidgets(context)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_REFRESH,
            "android.bluetooth.device.action.ACL_CONNECTED",
            "android.bluetooth.device.action.ACL_DISCONNECTED",
            "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" -> {
                val pending = goAsync()
                executor.execute {
                    try {
                        val res = MotoBudsBluetoothManager(context).refreshBattery()
                        saveState(context, res.deviceName, res.battery.formatShort(), null)
                        updateAllWidgets(context)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
