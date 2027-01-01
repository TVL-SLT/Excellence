package com.excellence.assistant

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.gallery.GalleryIndexService
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.overlay.BubbleService
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.ui.GalleryActivity
import com.excellence.assistant.ui.MemoriesActivity
import com.excellence.assistant.ui.TasksActivity
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val settings by lazy { SettingsStore(this) }
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvA11yStatus: TextView
    private lateinit var tvNotifStatus: TextView
    private lateinit var tvPhotosStatus: TextView
    private lateinit var tvContactsStatus: TextView
    private lateinit var tvMicStatus: TextView
    private lateinit var tvKeyStatus: TextView
    private lateinit var etModel: EditText
    private lateinit var tvStatus: TextView
    private lateinit var rgMode: RadioGroup
    private lateinit var swPause: SwitchMaterial
    private lateinit var swGroups: SwitchMaterial

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        wire()
        maybeRequestNotificationPermission()
        handleIntent(intent)
        refresh()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun bindViews() {
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvA11yStatus = findViewById(R.id.tvA11yStatus)
        tvNotifStatus = findViewById(R.id.tvNotifStatus)
        tvPhotosStatus = findViewById(R.id.tvPhotosStatus)
        tvContactsStatus = findViewById(R.id.tvContactsStatus)
        tvMicStatus = findViewById(R.id.tvMicStatus)
        tvKeyStatus = findViewById(R.id.tvKeyStatus)
        etModel = findViewById(R.id.etModel)
        tvStatus = findViewById(R.id.tvStatus)
        rgMode = findViewById(R.id.rgMode)
        swPause = findViewById(R.id.swPause)
        swGroups = findViewById(R.id.swGroups)
    }

    private fun wire() {
        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            if (Settings.canDrawOverlays(this)) {
                BubbleService.start(this)
                Toast.makeText(this, "Overlay on — EX bubble is live.", Toast.LENGTH_SHORT).show()
                refresh()
            } else {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
        findViewById<Button>(R.id.btnGrantA11y).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnGrantNotif).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<Button>(R.id.btnGrantPhotos).setOnClickListener {
            requestPermission(photosPermission(), REQ_PHOTOS)
        }
        findViewById<Button>(R.id.btnGrantContacts).setOnClickListener {
            requestPermission(Manifest.permission.READ_CONTACTS, REQ_CONTACTS)
        }
        findViewById<Button>(R.id.btnGrantMic).setOnClickListener {
            requestPermission(Manifest.permission.RECORD_AUDIO, REQ_MIC)
        }

        findViewById<Button>(R.id.btnKey).setOnClickListener { showKeyDialog() }
        findViewById<Button>(R.id.btnSaveModel).setOnClickListener {
            settings.model = etModel.text.toString()
            Toast.makeText(this, "Model saved: ${settings.model}", Toast.LENGTH_SHORT).show()
        }

        rgMode.setOnCheckedChangeListener { _, checkedId ->
            settings.mode = when (checkedId) {
                R.id.rbSilent -> SettingsStore.MODE_SILENT
                R.id.rbDoer -> SettingsStore.MODE_DOER
                else -> SettingsStore.MODE_COACH
            }
        }
        swPause.setOnCheckedChangeListener { _, checked ->
            settings.paused = checked
            Toast.makeText(
                this,
                if (checked) "EX paused watching." else "EX resumed watching.",
                Toast.LENGTH_SHORT
            ).show()
        }
        swGroups.setOnCheckedChangeListener { _, checked -> settings.replyToGroups = checked }

        findViewById<Button>(R.id.btnMemories).setOnClickListener {
            startActivity(Intent(this, MemoriesActivity::class.java))
        }
        findViewById<Button>(R.id.btnTasks).setOnClickListener {
            startActivity(Intent(this, TasksActivity::class.java))
        }
        findViewById<Button>(R.id.btnGallery).setOnClickListener {
            startActivity(Intent(this, GalleryActivity::class.java))
        }
        findViewById<Button>(R.id.btnDailyBrief).setOnClickListener { showDailyBrief() }
        findViewById<Button>(R.id.btnTest).setOnClickListener {
            tvStatus.text = "Testing…"
            AiController(this).testConnection { message -> tvStatus.text = message }
        }
        findViewById<Button>(R.id.btnStartWatching).setOnClickListener {
            settings.watching = true
            BubbleService.start(this)
            Toast.makeText(this, "EX is watching.", Toast.LENGTH_SHORT).show()
            refresh()
        }
        findViewById<Button>(R.id.btnStopWatching).setOnClickListener {
            settings.watching = false
            BubbleService.stop(this)
            stopService(Intent(this, GalleryIndexService::class.java))
            Toast.makeText(this, "EX stopped watching.", Toast.LENGTH_SHORT).show()
            refresh()
        }
        findViewById<Button>(R.id.btnClearMemory).setOnClickListener { confirmClearMemory() }
        findViewById<Button>(R.id.btnCrashLog).setOnClickListener { showCrashLog() }
    }

    // ---- permissions ----

    private fun photosPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun requestPermission(permission: String, code: Int) {
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Already granted.", Toast.LENGTH_SHORT).show()
            return
        }
        ActivityCompat.requestPermissions(this, arrayOf(permission), code)
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQ_NOTIFICATIONS
            )
        }
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    // ---- status ----

    private fun refresh() {
        setStatus(tvOverlayStatus, if (Settings.canDrawOverlays(this)) "Overlay: on" else "Overlay: off — tap Grant")
        setStatus(tvA11yStatus, if (Util.isAccessibilityEnabled(this)) "Accessibility: on" else "Accessibility: off — tap Grant")
        setStatus(tvNotifStatus, if (Util.isNotificationListenerEnabled(this)) "Notification access: on" else "Notification access: off — tap Grant")
        setStatus(tvPhotosStatus, if (isGranted(photosPermission())) "Photos: on" else "Photos: off — tap Grant")
        setStatus(tvContactsStatus, if (isGranted(Manifest.permission.READ_CONTACTS)) "Contacts: on" else "Contacts: off — tap Grant")
        setStatus(tvMicStatus, if (isGranted(Manifest.permission.RECORD_AUDIO)) "Microphone: on" else "Microphone: off — tap Grant")

        tvKeyStatus.text = if (settings.hasApiKey) "Gemini API key: ${settings.maskedKey()}"
        else "Gemini API key: not set"

        val currentModel = settings.model
        if (etModel.text.toString() != currentModel) etModel.setText(currentModel)

        rgMode.check(
            when (settings.mode) {
                SettingsStore.MODE_SILENT -> R.id.rbSilent
                SettingsStore.MODE_DOER -> R.id.rbDoer
                else -> R.id.rbCoach
            }
        )
        swPause.isChecked = settings.paused
        swGroups.isChecked = settings.replyToGroups

        tvStatus.text = if (!settings.hasApiKey) {
            "Add your Gemini API key, then Test AI."
        } else {
            "Mode: ${settings.mode} · model: ${settings.model} · " +
                if (settings.watching) "watching" else "stopped"
        }
    }

    private fun setStatus(view: TextView, text: String) {
        view.text = text
        val on = text.endsWith(": on")
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (on) R.color.ok else R.color.warn
            )
        )
    }

    // ---- dialogs ----

    private fun showKeyDialog() {
        val input = EditText(this).apply {
            hint = "Gemini API key"
            setText(if (settings.hasApiKey) "" else "")
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Gemini API key")
            .setMessage("Stored encrypted on this device only. Never uploaded anywhere else.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                settings.apiKey = input.text.toString().trim()
                refresh()
                Toast.makeText(this, "Key saved.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCrashLog() {
        val text = CrashLog.read(this)
        val message = if (text.isBlank()) "No crashes recorded yet." else text
        AlertDialog.Builder(this)
            .setTitle("Crash log")
            .setMessage(message)
            .setPositiveButton("Close", null)
            .setNeutralButton("Share") { _, _ ->
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, message)
                }
                startActivity(
                    Intent.createChooser(intent, "Crash log")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .setNegativeButton("Clear") { _, _ ->
                CrashLog.clear(this)
                Toast.makeText(this, "Crash log cleared.", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun confirmClearMemory() {
        AlertDialog.Builder(this)
            .setTitle("Clear memory?")
            .setMessage("This deletes memories, tasks, notes and chat history on this device. Photos index is kept.")
            .setPositiveButton("Clear") { _, _ ->
                scope.launch {
                    MemoryRepository(ExDatabase.get(this@MainActivity)).clearAll()
                    Toast.makeText(this@MainActivity, "Memory cleared.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDailyBrief() {
        scope.launch {
            val repo = MemoryRepository(ExDatabase.get(this@MainActivity))
            val tasks = repo.pendingTasks()
            val memories = repo.todayMemories()
            val fmt = SimpleDateFormat("EEE, d MMM · HH:mm", Locale.getDefault())
            val sb = StringBuilder()
            sb.append("Pending tasks (").append(tasks.size).append(")\n")
            if (tasks.isEmpty()) sb.append("— none\n")
            else tasks.take(8).forEach {
                sb.append("• ").append(it.title)
                if (it.dueAt != null) sb.append("  (due ").append(fmt.format(Date(it.dueAt!!))).append(")")
                sb.append('\n')
            }
            sb.append("\nToday's memories\n")
            if (memories.isEmpty()) sb.append("— none\n")
            else memories.take(6).forEach { sb.append("• ").append(it.text).append('\n') }
            sb.append("\nOne priority\n")
            sb.append(
                when {
                    tasks.isNotEmpty() -> "Finish: " + tasks.first().title
                    memories.isNotEmpty() -> "Review: " + memories.first().text
                    else -> "Nothing pending. Plan one good thing for today."
                }
            )
            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Daily brief")
                    .setMessage(sb.toString())
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        val draft = intent?.getStringExtra(EXTRA_OPEN_DRAFT)
        if (!draft.isNullOrEmpty()) {
            BubbleService.start(this)
            BubbleService.openCard(this, draft)
        }
    }

    companion object {
        const val EXTRA_OPEN_DRAFT = "open_draft"
        private const val REQ_NOTIFICATIONS = 100
        private const val REQ_PHOTOS = 101
        private const val REQ_CONTACTS = 102
        private const val REQ_MIC = 103
    }
}
