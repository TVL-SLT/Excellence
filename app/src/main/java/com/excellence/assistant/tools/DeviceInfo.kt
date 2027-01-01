package com.excellence.assistant.tools

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.excellence.assistant.settings.SettingsStore
import java.util.Locale

/** Real phone context: battery, storage, Android version. No fake numbers. */
object DeviceInfo {

    fun batteryPercent(context: Context): Int {
        return try {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        } catch (e: Exception) {
            -1
        }
    }

    fun isCharging(context: Context): Boolean {
        return try {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        } catch (e: Exception) {
            false
        }
    }

    fun batteryText(context: Context): String {
        val pct = batteryPercent(context)
        if (pct < 0) return "Battery: unknown"
        return if (isCharging(context)) "Battery: $pct% (charging)" else "Battery: $pct%"
    }

    data class StorageInfo(val freeGb: Double, val totalGb: Double)

    fun storageInfo(): StorageInfo? {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes.toDouble()
            val free = stat.availableBytes.toDouble()
            if (total <= 0) null else StorageInfo(free / 1_073_741_824.0, total / 1_073_741_824.0)
        } catch (e: Exception) {
            null
        }
    }

    fun storageText(): String {
        val s = storageInfo() ?: return "Storage: unknown"
        return "Storage: %.1f GB free of %.0f GB".format(Locale.US, s.freeGb, s.totalGb)
    }

    fun androidText(): String = "Android ${Build.VERSION.RELEASE ?: "?"} (API ${Build.VERSION.SDK_INT})"

    fun phoneSummary(context: Context, settings: SettingsStore): String {
        val sb = StringBuilder()
        sb.append(batteryText(context)).append('\n')
        sb.append(storageText()).append('\n')
        sb.append(androidText()).append('\n')
        sb.append("Current model: ").append(settings.model)
        val last = settings.lastModelUsed
        if (last.isNotBlank() && last != settings.model) {
            sb.append(" (last answer via ").append(last).append(")")
        }
        return sb.toString()
    }
}
