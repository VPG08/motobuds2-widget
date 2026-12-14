package com.motobuds.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

class MotoBudsWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_SET_MODE = "com.motobuds.widget.ACTION_SET_MODE"
        const val ACTION_REFRESH = "com.motobuds.widget.ACTION_REFRESH"
        const val ACTION_OPEN_APP = "com.motobuds.widget.ACTION_OPEN_APP"
        const val EXTRA_MODE = "extra_mode"
        private const val PREFS_NAME = "motobuds_widget_state"

        fun saveState(
            context: Context,
            name: String,
            battText: String,
            mode: NoiseMode?,
            battery: BudsBattery? = null
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            prefs.putString("name", name)
            prefs.putString("batt", battText)

            val fallback = battery?.fallbackCombined
                ?: Regex("(\\d+)%").find(battText)?.groupValues?.getOrNull(1)?.toIntOrNull()

            val leftStr = battery?.left?.let { "L $it%" } ?: fallback?.let { "L $it%" } ?: "L --%"
            val caseStr = battery?.caseLevel?.let { "Case $it%" } ?: "Case --%"
            val rightStr = battery?.right?.let { "R $it%" } ?: fallback?.let { "R $it%" } ?: "R --%"

            prefs.putString("batt_left", leftStr)
            prefs.putString("batt_case", caseStr)
            prefs.putString("batt_right", rightStr)

            if (mode != null) prefs.putString("mode", mode.name)
            prefs.apply()
        }

        fun saveState(
            context: Context,
            deviceName: String,
            batteryText: String,
            activeMode: NoiseMode?,
            battLeft: Int?,
            battCase: Int?,
            battRight: Int?
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            prefs.putString("name", deviceName)
            prefs.putString("batt", batteryText)
            val fallback = Regex("(\\d+)%").find(batteryText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            prefs.putString("batt_left", battLeft?.let { "L $it%" } ?: fallback?.let { "L $it%" } ?: "L --%")
            prefs.putString("batt_case", battCase?.let { "Case $it%" } ?: "Case --%")
            prefs.putString("batt_right", battRight?.let { "R $it%" } ?: fallback?.let { "R $it%" } ?: "R --%")
            if (activeMode != null) prefs.putString("mode", activeMode.name)
            prefs.apply()
        }

        fun updateAllWidgets(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, MotoBudsWidgetProvider::class.java))
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val name = prefs.getString("name", "moto buds 2") ?: "moto buds 2"
            val battLeft = prefs.getString("batt_left", "L --%") ?: "L --%"
            val battCase = prefs.getString("batt_case", "Case --%") ?: "Case --%"
            val battRight = prefs.getString("batt_right", "R --%") ?: "R --%"
            val modeName = prefs.getString("mode", null)

            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_motobuds)
                views.setTextViewText(R.id.txt_device_name, name)
                views.setTextViewText(R.id.txt_batt_left, battLeft)
                views.setTextViewText(R.id.txt_batt_case, battCase)
                views.setTextViewText(R.id.txt_batt_right, battRight)

                applyModeStyle(views, R.id.btn_anc, R.id.icon_anc, R.id.label_anc, modeName == NoiseMode.ANC.name)
                applyModeStyle(views, R.id.btn_adaptive, R.id.icon_adaptive, R.id.label_adaptive, modeName == NoiseMode.ADAPTIVE.name)
                applyModeStyle(views, R.id.btn_transparency, R.id.icon_transparency, R.id.label_transparency, modeName == NoiseMode.TRANSPARENCY.name)
                applyModeStyle(views, R.id.btn_off, R.id.icon_off, R.id.label_off, modeName == NoiseMode.OFF.name)

                views.setOnClickPendingIntent(R.id.txt_device_name, buildOpenAppIntent(context))
                views.setOnClickPendingIntent(R.id.btn_refresh, buildBroadcastIntent(context, ACTION_REFRESH, 11))
                views.setOnClickPendingIntent(R.id.btn_anc, buildModeIntent(context, NoiseMode.ANC, 21))
                views.setOnClickPendingIntent(R.id.btn_adaptive, buildModeIntent(context, NoiseMode.ADAPTIVE, 22))
                views.setOnClickPendingIntent(R.id.btn_transparency, buildModeIntent(context, NoiseMode.TRANSPARENCY, 23))
                views.setOnClickPendingIntent(R.id.btn_off, buildModeIntent(context, NoiseMode.OFF, 24))

                mgr.updateAppWidget(id, views)
            }
        }

        private fun applyModeStyle(
            views: RemoteViews,
            containerId: Int,
            iconId: Int,
            labelId: Int,
            active: Boolean
        ) {
            views.setInt(
                containerId,
                "setBackgroundResource",
                if (active) R.drawable.pill_active else R.drawable.pill_inactive
            )
            val fgColor = if (active) Color.parseColor("#14171F") else Color.parseColor("#E6FFFFFF")
            views.setTextColor(labelId, fgColor)
            views.setInt(iconId, "setColorFilter", fgColor)
            views.setInt(iconId, "setImageAlpha", if (active) 255 else 230)
        }

        private fun buildOpenAppIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
            return PendingIntent.getActivity(
                context,
                10,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildBroadcastIntent(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, MotoBudsWidgetProvider::class.java).apply { this.action = action }
            return PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildModeIntent(context: Context, mode: NoiseMode, reqCode: Int): PendingIntent {
            val intent = Intent(context, MotoBudsWidgetProvider::class.java).apply {
                action = ACTION_SET_MODE
                putExtra(EXTRA_MODE, mode.name)
            }
            return PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAllWidgets(context)
        startMonitorAction(context, MotoBudsMonitorService.ACTION_REFRESH)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_OPEN_APP -> {
                val launch = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(launch)
            }
            ACTION_SET_MODE -> {
                val modeStr = intent.getStringExtra(EXTRA_MODE) ?: return
                val mode = runCatching { NoiseMode.valueOf(modeStr) }.getOrNull() ?: return
                saveState(
                    context = context,
                    name = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .getString("name", "moto buds 2") ?: "moto buds 2",
                    battText = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .getString("batt", "--%") ?: "--%",
                    mode = mode
                )
                updateAllWidgets(context)

                val svcIntent = Intent(context, MotoBudsMonitorService::class.java).apply {
                    action = MotoBudsMonitorService.ACTION_SEND_MODE
                    putExtra(MotoBudsMonitorService.EXTRA_MODE, mode.name)
                }
                ContextCompat.startForegroundService(context, svcIntent)
            }
            ACTION_REFRESH,
            "android.bluetooth.device.action.ACL_CONNECTED" -> {
                startMonitorAction(context, MotoBudsMonitorService.ACTION_REFRESH)
            }
            "android.bluetooth.device.action.ACL_DISCONNECTED" -> {
                val stopIntent = Intent(context, MotoBudsMonitorService::class.java).apply {
                    action = MotoBudsMonitorService.ACTION_STOP
                }
                context.startService(stopIntent)
            }
        }
    }

    private fun startMonitorAction(context: Context, svcAction: String) {
        val svcIntent = Intent(context, MotoBudsMonitorService::class.java).apply {
            action = svcAction
        }
        ContextCompat.startForegroundService(context, svcIntent)
    }
}
// end
