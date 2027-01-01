package com.excellence.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.excellence.assistant.memory.SkillEntity
import com.excellence.assistant.ui.ChatTab
import com.excellence.assistant.ui.HomeTab
import com.excellence.assistant.ui.SettingsTab
import com.excellence.assistant.ui.SkillsTab
import com.excellence.assistant.ui.TabHost
import com.excellence.assistant.ui.ToolsTab
import com.excellence.assistant.ui.MemoriesActivity
import com.excellence.assistant.util.CrashLog

/**
 * EX home: bottom navigation (Home · Chat · Skills · Tools · Settings).
 * Also the entry point for shares from other apps (text/photo into EX)
 * and for "Open Chat" from the floating bubble panel.
 */
class MainActivity : AppCompatActivity(), TabHost {

    private lateinit var tabContainer: FrameLayout
    private lateinit var homeTab: HomeTab
    private lateinit var chatTab: ChatTab
    private lateinit var skillsTab: SkillsTab
    private lateinit var toolsTab: ToolsTab
    private lateinit var settingsTab: SettingsTab

    private var currentTab: String = TAB_HOME

    private val navButtons: Map<String, Button> by lazy {
        mapOf(
            TAB_HOME to findViewById(R.id.btnNavHome),
            TAB_CHAT to findViewById(R.id.btnNavChat),
            TAB_SKILLS to findViewById(R.id.btnNavSkills),
            TAB_TOOLS to findViewById(R.id.btnNavTools),
            TAB_SETTINGS to findViewById(R.id.btnNavSettings)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        tabContainer = findViewById(R.id.tabContainer)

        homeTab = HomeTab(this, this)
        chatTab = ChatTab(this, this)
        skillsTab = SkillsTab(this, this)
        toolsTab = ToolsTab(this, this)
        settingsTab = SettingsTab(this, this)

        navButtons[TAB_HOME]?.setOnClickListener { switchTo(TAB_HOME) }
        navButtons[TAB_CHAT]?.setOnClickListener { switchTo(TAB_CHAT) }
        navButtons[TAB_SKILLS]?.setOnClickListener { switchTo(TAB_SKILLS) }
        navButtons[TAB_TOOLS]?.setOnClickListener { switchTo(TAB_TOOLS) }
        navButtons[TAB_SETTINGS]?.setOnClickListener { switchTo(TAB_SETTINGS) }

        maybeRequestNotificationPermission()

        val initial = intent?.getStringExtra(EXTRA_TAB)?.takeIf { isValidTab(it) } ?: TAB_HOME
        switchTo(initial)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        try {
            when (currentTab) {
                TAB_HOME -> homeTab.onShown()
                TAB_CHAT -> chatTab.onShown()
                TAB_SKILLS -> skillsTab.onShown()
                TAB_TOOLS -> toolsTab.onShown()
                TAB_SETTINGS -> settingsTab.onShown()
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    override fun onDestroy() {
        try {
            chatTab.shutdown()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        try {
            settingsTab.refreshStatuses()
            homeTab.refresh()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        try {
            when (requestCode) {
                REQ_CHAT_IMAGE -> if (resultCode == RESULT_OK) chatTab.handleImageResult(data)
                REQ_FLYER_IMAGE -> if (resultCode == RESULT_OK) toolsTab.handleFlyerResult(data)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    // ---- TabHost ----

    override fun switchTo(tab: String) {
        if (!isValidTab(tab)) return
        try {
            currentTab = tab
            tabContainer.removeAllViews()
            val view: View = when (tab) {
                TAB_CHAT -> chatTab.view(tabContainer)
                TAB_SKILLS -> skillsTab.view(tabContainer)
                TAB_TOOLS -> toolsTab.view(tabContainer)
                TAB_SETTINGS -> settingsTab.view(tabContainer)
                else -> homeTab.view(tabContainer)
            }
            if (view.parent == null) {
                tabContainer.addView(view)
            }
            updateNavStyle()
            when (tab) {
                TAB_HOME -> homeTab.onShown()
                TAB_CHAT -> chatTab.onShown()
                TAB_SKILLS -> skillsTab.onShown()
                TAB_TOOLS -> toolsTab.onShown()
                TAB_SETTINGS -> settingsTab.onShown()
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("That screen hit a problem — saved in Settings > Crash Log.")
            try {
                currentTab = TAB_HOME
                tabContainer.removeAllViews()
                val fallback = homeTab.view(tabContainer)
                if (fallback.parent == null) tabContainer.addView(fallback)
                updateNavStyle()
            } catch (_: Exception) {
            }
        }
    }

    override fun requestAppPermission(permission: String, requestCode: Int) {
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            toast("Already granted.")
            return
        }
        ActivityCompat.requestPermissions(this, arrayOf(permission), requestCode)
    }

    override fun requestAppPermissions(permissions: Array<String>, requestCode: Int) {
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            toast("Already granted.")
            return
        }
        ActivityCompat.requestPermissions(this, missing.toTypedArray(), requestCode)
    }

    override fun openChatLook() {
        switchTo(TAB_CHAT)
        chatTab.lookAtScreenExternal()
    }

    override fun openChatSend(text: String) {
        switchTo(TAB_CHAT)
        chatTab.sendExternal(text)
    }

    override fun openToolsClipboard() {
        switchTo(TAB_TOOLS)
    }

    override fun useSkill(skill: SkillEntity) {
        switchTo(TAB_CHAT)
        chatTab.activateSkill(skill)
    }

    override fun openMemories() {
        startActivity(Intent(this, MemoriesActivity::class.java))
    }

    // ---- intent handling: Open Chat from bubble, shares into EX ----

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        try {
            when (intent.action) {
                Intent.ACTION_SEND -> {
                    if (intent.type?.startsWith("image/") == true) {
                        val uri: Uri? = @Suppress("DEPRECATION")
                        intent.getParcelableExtra(Intent.EXTRA_STREAM)
                        if (uri != null) {
                            switchTo(TAB_CHAT)
                            chatTab.handleImageUri(uri)
                            val caption = intent.getStringExtra(Intent.EXTRA_TEXT)
                            if (!caption.isNullOrBlank()) chatTab.prefill(caption)
                        }
                    } else {
                        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                        if (!sharedText.isNullOrBlank()) {
                            switchTo(TAB_CHAT)
                            chatTab.prefill(sharedText)
                            toast("Shared text ready — tap Send in Chat.")
                        }
                    }
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    val uris: ArrayList<Uri>? = @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                    val first = uris?.firstOrNull()
                    if (first != null) {
                        switchTo(TAB_CHAT)
                        chatTab.handleImageUri(first)
                        val caption = intent.getStringExtra(Intent.EXTRA_TEXT)
                        if (!caption.isNullOrBlank()) chatTab.prefill(caption)
                    }
                }
            }

            // From bubble panel "Open Chat" or WhatsApp card "Edit in EX".
            val tabExtra = intent.getStringExtra(EXTRA_TAB)
            if (isValidTab(tabExtra)) {
                switchTo(tabExtra!!)
            }
            val draft = intent.getStringExtra(EXTRA_OPEN_DRAFT)
            if (!draft.isNullOrEmpty()) {
                switchTo(TAB_CHAT)
                chatTab.prefill(draft)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun isValidTab(tab: String?): Boolean =
        tab != null && tab in setOf(TAB_HOME, TAB_CHAT, TAB_SKILLS, TAB_TOOLS, TAB_SETTINGS)

    private fun updateNavStyle() {
        try {
            navButtons.forEach { (tab, button) ->
                if (tab == currentTab) {
                    button.setBackgroundResource(R.drawable.bg_nav_selected)
                    button.setTextColor(ContextCompat.getColor(this, R.color.on_accent))
                } else {
                    button.setBackgroundResource(android.R.color.transparent)
                    button.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
                }
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQ_NOTIFICATIONS
            )
        }
    }

    private fun toast(message: String) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    companion object {
        const val EXTRA_OPEN_DRAFT = "open_draft"
        const val EXTRA_TAB = "tab"

        const val TAB_HOME = "home"
        const val TAB_CHAT = "chat"
        const val TAB_SKILLS = "skills"
        const val TAB_TOOLS = "tools"
        const val TAB_SETTINGS = "settings"

        const val REQ_NOTIFICATIONS = 100
        const val REQ_PHOTOS = 101
        const val REQ_CONTACTS = 102
        const val REQ_MIC = 103
        const val REQ_CALENDAR = 104
        const val REQ_CALENDAR_WRITE = 105
        const val REQ_CHAT_IMAGE = 201
        const val REQ_FLYER_IMAGE = 202
    }
}
