package com.excellence.assistant.ui

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.gallery.GalleryIndexService
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.overlay.BubbleService
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings tab: profile memory, API key + model dropdown (no manual typing),
 * permissions with honest explanations, bubble controls, Crash Log
 * (view/copy/share/clear), Upgrade Helper, and memory privacy controls.
 */
class SettingsTab(
    private val activity: AppCompatActivity,
    private val host: TabHost
) {

    private val settings by lazy { SettingsStore(activity) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private var root: View? = null
    private var profileLoaded = false
    private var binding = false

    private var etProfileName: EditText? = null
    private var etProfileWork: EditText? = null
    private var etProfileStyle: EditText? = null
    private var etProfilePrices: EditText? = null
    private var etProfileClients: EditText? = null
    private var tvKeyStatus: TextView? = null
    private var tvTestResult: TextView? = null
    private var spModel: Spinner? = null
    private var rgMode: RadioGroup? = null
    private var swPause: SwitchMaterial? = null
    private var swGroups: SwitchMaterial? = null
    private var tvBubbleStatus: TextView? = null
    private var tvCrashSummary: TextView? = null

    private var tvPermOverlay: TextView? = null
    private var tvPermA11y: TextView? = null
    private var tvPermNotif: TextView? = null
    private var tvPermPhotos: TextView? = null
    private var tvPermContacts: TextView? = null
    private var tvPermMic: TextView? = null
    private var tvPermCalendar: TextView? = null

    private var etFeature: EditText? = null
    private var tvFeatureOutput: TextView? = null

    fun view(container: FrameLayout): View {
        root?.let { return it }
        val inflated = LayoutInflater.from(activity).inflate(R.layout.tab_settings, container, false)
        root = inflated

        etProfileName = inflated.findViewById(R.id.etProfileName)
        etProfileWork = inflated.findViewById(R.id.etProfileWork)
        etProfileStyle = inflated.findViewById(R.id.etProfileStyle)
        etProfilePrices = inflated.findViewById(R.id.etProfilePrices)
        etProfileClients = inflated.findViewById(R.id.etProfileClients)
        tvKeyStatus = inflated.findViewById(R.id.tvSettingsKeyStatus)
        tvTestResult = inflated.findViewById(R.id.tvTestResult)
        spModel = inflated.findViewById(R.id.spModel)
        rgMode = inflated.findViewById(R.id.rgModeSettings)
        swPause = inflated.findViewById(R.id.swPauseSettings)
        swGroups = inflated.findViewById(R.id.swGroupsSettings)
        tvBubbleStatus = inflated.findViewById(R.id.tvBubbleStatusSettings)
        tvCrashSummary = inflated.findViewById(R.id.tvCrashSummary)
        tvPermOverlay = inflated.findViewById(R.id.tvPermOverlay)
        tvPermA11y = inflated.findViewById(R.id.tvPermA11y)
        tvPermNotif = inflated.findViewById(R.id.tvPermNotif)
        tvPermPhotos = inflated.findViewById(R.id.tvPermPhotos)
        tvPermContacts = inflated.findViewById(R.id.tvPermContacts)
        tvPermMic = inflated.findViewById(R.id.tvPermMic)
        tvPermCalendar = inflated.findViewById(R.id.tvPermCalendar)
        etFeature = inflated.findViewById(R.id.etFeatureRequest)
        tvFeatureOutput = inflated.findViewById(R.id.tvFeatureOutput)

        wireProfile(inflated)
        wireBrain(inflated)
        wireBubble(inflated)
        wirePermissions(inflated)
        wireCrashLog(inflated)
        wireFeature(inflated)
        wireMemory(inflated)

        loadProfileOnce()
        refreshAll()
        return inflated
    }

    fun onShown() {
        refreshAll()
    }

    fun refreshStatuses() {
        refreshAll()
    }

    // ---- profile ----

    private fun wireProfile(rootView: View) {
        rootView.findViewById<Button>(R.id.btnSaveProfile).setOnClickListener {
            settings.userName = etProfileName?.text?.toString().orEmpty()
            settings.workType = etProfileWork?.text?.toString().orEmpty()
            settings.style = etProfileStyle?.text?.toString().orEmpty()
            settings.priceList = etProfilePrices?.text?.toString().orEmpty()
            settings.clients = etProfileClients?.text?.toString().orEmpty()
            toast("Profile saved on this phone. EX will use it in replies.")
        }
    }

    private fun loadProfileOnce() {
        if (profileLoaded) return
        profileLoaded = true
        etProfileName?.setText(settings.userName)
        etProfileWork?.setText(settings.workType)
        etProfileStyle?.setText(settings.style)
        etProfilePrices?.setText(settings.priceList)
        etProfileClients?.setText(settings.clients)
    }

    // ---- brain: key + model dropdown ----

    private fun wireBrain(rootView: View) {
        val adapter = ArrayAdapter(
            activity,
            android.R.layout.simple_spinner_item,
            SettingsStore.MODELS
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spModel?.adapter = adapter
        val initialIndex = SettingsStore.MODELS.indexOf(settings.model).coerceAtLeast(0)
        spModel?.setSelection(initialIndex)
        spModel?.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = SettingsStore.MODELS.getOrNull(position) ?: SettingsStore.DEFAULT_MODEL
                if (settings.model != chosen) {
                    settings.model = chosen
                    toast("Model set: $chosen")
                    refreshKeyAndModel()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        rootView.findViewById<Button>(R.id.btnSetApiKey).setOnClickListener { showKeyDialog() }
        rootView.findViewById<Button>(R.id.btnTestApiKey).setOnClickListener {
            tvTestResult?.text = "Testing your key…"
            AiController(activity).testConnection { message ->
                tvTestResult?.text = message
                refreshKeyAndModel()
            }
        }

        rgMode?.setOnCheckedChangeListener { _, checkedId ->
            if (binding) return@setOnCheckedChangeListener
            settings.mode = when (checkedId) {
                R.id.rbSilentSettings -> SettingsStore.MODE_SILENT
                R.id.rbDoerSettings -> SettingsStore.MODE_DOER
                else -> SettingsStore.MODE_COACH
            }
        }
        swPause?.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.paused = checked
            toast(if (checked) "EX paused watching." else "EX resumed watching.")
        }
        swGroups?.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.replyToGroups = checked
        }
    }

    private fun showKeyDialog() {
        val input = EditText(activity).apply {
            hint = "Gemini API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        try {
            AlertDialog.Builder(activity)
                .setTitle("Gemini API key")
                .setMessage(
                    "Encrypted and stored only on this phone. Never in GitHub, never sent anywhere except Gemini. " +
                        "Leave empty and Save to remove the key."
                )
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    val value = input.text.toString().trim()
                    settings.apiKey = value
                    refreshKeyAndModel()
                    toast(if (value.isEmpty()) "API key removed." else "Key saved on this phone. Tap Test API Key.")
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    // ---- bubble ----

    private fun wireBubble(rootView: View) {
        rootView.findViewById<Button>(R.id.btnStartBubble).setOnClickListener {
            if (!Settings.canDrawOverlays(activity)) {
                openOverlaySettings()
                return@setOnClickListener
            }
            settings.watching = true
            BubbleService.start(activity)
            toast("EX bubble is live — tap it anywhere to open the small panel.")
            refreshAll()
        }
        rootView.findViewById<Button>(R.id.btnStopBubble).setOnClickListener {
            settings.watching = false
            BubbleService.stop(activity)
            try {
                activity.stopService(Intent(activity, GalleryIndexService::class.java))
            } catch (e: Exception) {
                CrashLog.log(e)
            }
            toast("EX bubble stopped.")
            refreshAll()
        }
    }

    private fun openOverlaySettings() {
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${activity.packageName}")
                )
            )
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("Couldn't open overlay settings on this phone.")
        }
    }

    // ---- permissions ----

    private fun wirePermissions(rootView: View) {
        rootView.findViewById<Button>(R.id.btnGrantOverlayP).setOnClickListener { openOverlaySettings() }
        rootView.findViewById<Button>(R.id.btnGrantA11yP).setOnClickListener {
            try {
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                CrashLog.log(e)
                toast("Couldn't open Accessibility settings.")
            }
        }
        rootView.findViewById<Button>(R.id.btnGrantNotifP).setOnClickListener {
            try {
                activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (e: Exception) {
                CrashLog.log(e)
                toast("Couldn't open Notification Access settings.")
            }
        }
        rootView.findViewById<Button>(R.id.btnGrantPhotosP).setOnClickListener {
            host.requestAppPermission(photosPermission(), MainActivity.REQ_PHOTOS)
        }
        rootView.findViewById<Button>(R.id.btnGrantContactsP).setOnClickListener {
            host.requestAppPermission(Manifest.permission.READ_CONTACTS, MainActivity.REQ_CONTACTS)
        }
        rootView.findViewById<Button>(R.id.btnGrantMicP).setOnClickListener {
            host.requestAppPermission(Manifest.permission.RECORD_AUDIO, MainActivity.REQ_MIC)
        }
        rootView.findViewById<Button>(R.id.btnGrantCalendarP).setOnClickListener {
            host.requestAppPermissions(
                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                MainActivity.REQ_CALENDAR
            )
        }
    }

    private fun photosPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    private fun setPermStatus(view: TextView?, label: String, on: Boolean, offHint: String = "off") {
        val text = "$label: ${if (on) "on" else offHint}"
        view?.text = text
        view?.setTextColor(
            ContextCompat.getColor(activity, if (on) R.color.ok else R.color.warn)
        )
    }

    // ---- crash log ----

    private fun wireCrashLog(rootView: View) {
        rootView.findViewById<Button>(R.id.btnViewCrashLog).setOnClickListener { showCrashLog() }
        rootView.findViewById<Button>(R.id.btnCopyCrashLog).setOnClickListener {
            val text = crashLogText()
            copyToClipboard("EX crash log", text)
            toast(if (CrashLog.read(activity).isBlank()) "No crashes recorded yet — copied that note." else "Crash log copied.")
        }
        rootView.findViewById<Button>(R.id.btnShareCrashLog).setOnClickListener {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, crashLogText())
            }
            try {
                activity.startActivity(Intent.createChooser(intent, "Share crash log"))
            } catch (e: Exception) {
                CrashLog.log(e)
                toast("Couldn't open the share sheet.")
            }
        }
        rootView.findViewById<Button>(R.id.btnClearCrashLog).setOnClickListener {
            CrashLog.clear(activity)
            toast("Crash log cleared.")
            refreshCrashSummary()
        }
    }

    private fun crashLogText(): String {
        val text = CrashLog.read(activity)
        return if (text.isBlank()) {
            "EX crash log: no crashes recorded yet.\n(${activity.packageName}, Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT})"
        } else text
    }

    private fun showCrashLog() {
        val textView = TextView(activity).apply {
            text = crashLogText()
            setTextIsSelectable(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            textSize = 12f
        }
        val scroll = ScrollView(activity).apply { addView(textView) }
        try {
            AlertDialog.Builder(activity)
                .setTitle("Crash Log")
                .setView(scroll)
                .setPositiveButton("Close", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun refreshCrashSummary() {
        val raw = CrashLog.read(activity)
        tvCrashSummary?.text = if (raw.isBlank()) {
            "No crashes recorded yet. EX saves the last crash automatically here."
        } else {
            "Last crash saved on this phone — tap View to read it or Copy to send it to support."
        }
    }

    // ---- upgrade helper ----

    private fun wireFeature(rootView: View) {
        rootView.findViewById<Button>(R.id.btnGenerateFeature).setOnClickListener { generateFeaturePrompt() }
        rootView.findViewById<Button>(R.id.btnCopyFeature).setOnClickListener {
            val text = tvFeatureOutput?.text?.toString().orEmpty()
            if (text.isBlank() || tvFeatureOutput?.visibility != View.VISIBLE) {
                toast("Write the prompt first, then copy it.")
                return@setOnClickListener
            }
            copyToClipboard("Arena prompt for EX", text)
            toast("Arena prompt copied.")
        }
        rootView.findViewById<Button>(R.id.btnOpenRepo).setOnClickListener {
            try {
                activity.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/TVL-SLT/Excellence"))
                )
            } catch (e: Exception) {
                CrashLog.log(e)
                toast("Couldn't open the repo.")
            }
        }
    }

    private fun generateFeaturePrompt() {
        val desc = etFeature?.text?.toString()?.trim().orEmpty()
        if (desc.isEmpty()) {
            toast("Describe the feature first.")
            return
        }
        val localTemplate = localFeatureTemplate(desc)
        tvFeatureOutput?.visibility = View.VISIBLE
        if (!settings.hasApiKey) {
            tvFeatureOutput?.text = localTemplate
            toast("Prompt ready (built on-device — add a Gemini key for an AI-polished version).")
            return
        }
        tvFeatureOutput?.text = "EX is writing your Arena prompt…"
        scope.launch {
            try {
                val result = AiController(activity).simpleAsk(
                    systemExtra = "You write clean, copy-ready upgrade prompts for Arena (an AI coding agent) to improve the EX Android app. " +
                        "Keep the user's existing EX app context that follows. Reply with the final prompt only, ready to paste into Arena. " +
                        "Include: keep same repo (TVL-SLT/Excellence), same main branch, same package com.excellence.assistant, " +
                        "versionCode +1 from current, minSdk 28, Gradle wrapper 8.7, AGP 8.2.2, Kotlin 1.9.22, JDK 17, compileSdk 34, " +
                        "GitHub Actions builds debug APK artifact EX-debug on push to main, NEVER hardcode any Gemini API key (key stays on phone, encrypted), " +
                        "honest about anything impossible on Android 9/11 (API 28+). End with: 'When pushed, reply with the commit message and a simple list of what changed.'",
                    userText = desc,
                    includeMemories = false
                )
                withContext(Dispatchers.Main) {
                    tvFeatureOutput?.text = if (!result.error.isNullOrBlank() || result.text.isNullOrBlank()) {
                        localTemplate
                    } else {
                        result.text
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                withContext(Dispatchers.Main) { tvFeatureOutput?.text = localTemplate }
            }
        }
    }

    private fun localFeatureTemplate(desc: String): String =
        """
MASTER UPDATE FOR EX (Excellence)

Update same GitHub repo (TVL-SLT/Excellence), same main branch, same package name com.excellence.assistant. Push when done, versionCode +1, minSdk 28 for Android 9/11. No new repo. GitHub Actions must build debug APK artifact named EX-debug on push. Never hardcode my Gemini API key in GitHub — key stored only on phone (encrypted).

Feature request:
$desc

Keep the friendly dark EX UI (Home / Chat / Skills / Tools / Settings), the crash-proof bubble panel (tap never screenshots), on-device-only storage for chats/memories/notifications/skills/crash log, and safe actions (dialer/WhatsApp prefilled — user presses call/send; nothing auto-sends).

If any part is impossible on Android 9/11 (API 28+), say which and why — do not fake it.

When pushed, reply with the commit message and a simple list of what changed.
""".trim()

    // ---- memory ----

    private fun wireMemory(rootView: View) {
        rootView.findViewById<Button>(R.id.btnOpenMemories).setOnClickListener { host.openMemories() }
        rootView.findViewById<Button>(R.id.btnClearMemories).setOnClickListener {
            try {
                AlertDialog.Builder(activity)
                    .setTitle("Clear all memories?")
                    .setMessage("This deletes the saved memory facts on this phone. Chats, skills and your Settings profile are kept.")
                    .setPositiveButton("Clear memories") { _, _ ->
                        scope.launch {
                            try {
                                MemoryRepository(ExDatabase.get(activity)).clearMemories()
                                withContext(Dispatchers.Main) { toast("Memories cleared.") }
                            } catch (e: Exception) {
                                CrashLog.log(e)
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }
    }

    // ---- refresh ----

    private fun refreshAll() {
        if (root == null) return
        try {
            refreshKeyAndModel()

            binding = true
            try {
                rgMode?.check(
                    when (settings.mode) {
                        SettingsStore.MODE_SILENT -> R.id.rbSilentSettings
                        SettingsStore.MODE_DOER -> R.id.rbDoerSettings
                        else -> R.id.rbCoachSettings
                    }
                )
                swPause?.isChecked = settings.paused
                swGroups?.isChecked = settings.replyToGroups
            } finally {
                binding = false
            }

            val bubbleOn = Settings.canDrawOverlays(activity) && settings.watching
            tvBubbleStatus?.text = when {
                bubbleOn -> "Bubble on. Tap it anywhere for the small EX panel."
                !Settings.canDrawOverlays(activity) -> "Bubble off — overlay permission is off. Grant it below."
                settings.paused -> "Bubble on but paused watching (long-press bubble to resume)."
                else -> "Bubble off. Tap Start Bubble to turn it on."
            }

            setPermStatus(tvPermOverlay, "Overlay (bubble)", Settings.canDrawOverlays(activity), "off — tap Grant")
            setPermStatus(tvPermA11y, "Accessibility", Util.isAccessibilityEnabled(activity), "off (optional)")
            setPermStatus(tvPermNotif, "Notification access", Util.isNotificationListenerEnabled(activity), "off (optional)")
            setPermStatus(tvPermPhotos, "Photos (attach images)", isGranted(photosPermission()), "off — tap Grant")
            setPermStatus(tvPermContacts, "Contacts (call / WhatsApp by name)", isGranted(Manifest.permission.READ_CONTACTS), "off — tap Grant")
            setPermStatus(tvPermMic, "Microphone (voice input)", isGranted(Manifest.permission.RECORD_AUDIO), "off — tap Grant")

            val calRead = isGranted(Manifest.permission.READ_CALENDAR)
            val calWrite = isGranted(Manifest.permission.WRITE_CALENDAR)
            tvPermCalendar?.text = when {
                calRead && calWrite -> "Calendar (today's events + adding): on"
                calRead -> "Calendar (today's events + adding): read-only — tap Grant for adding too"
                else -> "Calendar (today's events + adding): off — tap Grant"
            }
            tvPermCalendar?.setTextColor(
                ContextCompat.getColor(activity, if (calRead && calWrite) R.color.ok else R.color.warn)
            )

            refreshCrashSummary()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun refreshKeyAndModel() {
        tvKeyStatus?.text = if (settings.hasApiKey) {
            "Gemini API key: connected (${settings.maskedKey()})"
        } else {
            "Gemini API key: not set"
        }
        // Keep the dropdown honest if the model changed elsewhere.
        try {
            val index = SettingsStore.MODELS.indexOf(settings.model)
            if (index >= 0 && spModel?.selectedItemPosition != index) {
                spModel?.setSelection(index)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        try {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    // Keep ViewGroup import referenced for layout inflation helpers in dialogs.
    @Suppress("unused")
    private fun rootAsGroup(): ViewGroup? = root as? ViewGroup
}
