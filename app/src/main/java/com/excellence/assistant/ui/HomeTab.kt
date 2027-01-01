package com.excellence.assistant.ui

import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.excellence.assistant.R
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.tools.AppLauncher
import com.excellence.assistant.tools.CalendarHelper
import com.excellence.assistant.tools.DeviceInfo
import com.excellence.assistant.util.CrashLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Home tab: greeting + status cards (Bubble, API Key, Model, Battery, Calendar Today) + quick actions. */
class HomeTab(
    private val activity: AppCompatActivity,
    private val host: TabHost
) {

    private val settings by lazy { SettingsStore(activity) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private var root: View? = null
    private var tvBubble: TextView? = null
    private var tvApiKey: TextView? = null
    private var tvModel: TextView? = null
    private var tvBattery: TextView? = null
    private var tvCalendar: TextView? = null

    fun view(container: FrameLayout): View {
        root?.let { return it }
        val inflated = LayoutInflater.from(activity).inflate(R.layout.tab_home, container, false)
        root = inflated
        tvBubble = inflated.findViewById(R.id.tvHomeBubble)
        tvApiKey = inflated.findViewById(R.id.tvHomeApiKey)
        tvModel = inflated.findViewById(R.id.tvHomeModel)
        tvBattery = inflated.findViewById(R.id.tvHomeBattery)
        tvCalendar = inflated.findViewById(R.id.tvHomeCalendar)

        inflated.findViewById<Button>(R.id.btnHomeChat).setOnClickListener { host.switchTo("chat") }
        inflated.findViewById<Button>(R.id.btnHomeLook).setOnClickListener { host.openChatLook() }
        inflated.findViewById<Button>(R.id.btnHomeClipboard).setOnClickListener { host.openToolsClipboard() }
        inflated.findViewById<Button>(R.id.btnHomeDailyPlan).setOnClickListener { host.openChatSend("daily plan") }
        inflated.findViewById<Button>(R.id.btnHomeWhatsApp).setOnClickListener {
            try {
                val msg = AppLauncher.openAppByName(activity, "WhatsApp")
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                CrashLog.log(e)
                Toast.makeText(activity, "Couldn't open WhatsApp.", Toast.LENGTH_SHORT).show()
            }
        }
        (inflated as? ViewGroup)?.let { /* container added by host */ }
        return inflated
    }

    fun onShown() {
        refresh()
    }

    fun refresh() {
        if (root == null) return
        try {
            val bubbleOn = Settings.canDrawOverlays(activity) && settings.watching
            tvBubble?.text = when {
                bubbleOn -> "On — tap the bubble anywhere"
                !Settings.canDrawOverlays(activity) -> "Off — needs overlay (Settings)"
                else -> "Off"
            }
            tvBubble?.setTextColor(
                ContextCompat.getColor(activity, if (bubbleOn) R.color.ok else R.color.warn)
            )

            val keyOn = settings.hasApiKey
            tvApiKey?.text = if (keyOn) "Connected" else "Not connected — add key in Settings"
            tvApiKey?.setTextColor(
                ContextCompat.getColor(activity, if (keyOn) R.color.ok else R.color.warn)
            )

            val last = settings.lastModelUsed
            tvModel?.text = if (last.isNotBlank() && last != settings.model) {
                "${settings.model} (last answered via $last)"
            } else {
                settings.model
            }

            tvBattery?.text = DeviceInfo.batteryText(activity).removePrefix("Battery: ")

            scope.launch {
                val count = withContext(Dispatchers.IO) { CalendarHelper.todayCount(activity) }
                val first = withContext(Dispatchers.IO) { CalendarHelper.firstTodayTitle(activity) }
                withContext(Dispatchers.Main) {
                    tvCalendar?.text = when {
                        count < 0 -> "Grant Calendar in Settings"
                        count == 0 -> "Nothing scheduled today"
                        first.isNullOrBlank() -> "$count event(s) today"
                        else -> "$count today • $first"
                    }
                }
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }
}
