package com.excellence.assistant.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.accessibility.ExAccessibilityService
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.ai.AiUi
import com.excellence.assistant.ai.FunctionCall
import com.excellence.assistant.ai.ScreenContext
import com.excellence.assistant.ai.SkillRunner
import com.excellence.assistant.capture.ScreenshotController
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.ExtrasRepository
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.memory.SkillEntity
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.tools.AppLauncher
import com.excellence.assistant.tools.CalculatorEngine
import com.excellence.assistant.tools.CalendarHelper
import com.excellence.assistant.tools.DeviceInfo
import com.excellence.assistant.tools.ImageFiles
import com.excellence.assistant.tools.ParsedCalendarAdd
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Chat tab: WhatsApp-style bubbles, voice, TTS on replies, copy reply,
 * image attach, saved conversations (search / new / clear), local phone
 * commands (open apps, calendar, calculator, call/WhatsApp prefill, alarms,
 * notifications, read screen) and Gemini for everything else.
 */
class ChatTab(
    private val activity: AppCompatActivity,
    private val host: TabHost
) {

    private data class ChatUi(val role: String, val text: String, val modelUsed: String? = null)

    private class ChatAdapter(
        private val onCopy: (String) -> Unit,
        private val onSpeak: (String) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        val items = mutableListOf<ChatUi>()

        fun submit(list: List<ChatUi>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        fun add(item: ChatUi) {
            items.add(item)
            notifyItemInserted(items.size - 1)
        }

        fun clearAll() {
            items.clear()
            notifyDataSetChanged()
        }

        override fun getItemViewType(position: Int): Int =
            if (items[position].role == "user") 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == 0) {
                UserVH(inflater.inflate(R.layout.item_chat_user, parent, false))
            } else {
                ModelVH(inflater.inflate(R.layout.item_chat_model, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val item = items[position]
            when (holder) {
                is UserVH -> holder.text.text = item.text
                is ModelVH -> {
                    holder.text.text = if (item.modelUsed.isNullOrBlank()) {
                        item.text
                    } else {
                        item.text + "\n— via ${item.modelUsed}"
                    }
                    holder.copy.setOnClickListener { onCopy(item.text) }
                    holder.speak.setOnClickListener { onSpeak(item.text) }
                    holder.text.setOnLongClickListener {
                        onCopy(item.text)
                        true
                    }
                }
            }
        }

        override fun getItemCount(): Int = items.size

        class UserVH(view: View) : RecyclerView.ViewHolder(view) {
            val text: TextView = view.findViewById(R.id.tvUserText)
        }

        class ModelVH(view: View) : RecyclerView.ViewHolder(view) {
            val text: TextView = view.findViewById(R.id.tvModelText)
            val copy: Button = view.findViewById(R.id.btnCopyReply)
            val speak: Button = view.findViewById(R.id.btnSpeakReply)
        }
    }

    private val settings by lazy { SettingsStore(activity) }
    private val repo by lazy { MemoryRepository(ExDatabase.get(activity)) }
    private val extras by lazy { ExtrasRepository(ExDatabase.get(activity)) }
    private val ai by lazy { AiController(activity) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())
    private val chatPrefs by lazy { activity.getSharedPreferences("ex_chat", Context.MODE_PRIVATE) }

    private var root: View? = null
    private var rvChat: RecyclerView? = null
    private var etInput: EditText? = null
    private var tvTyping: TextView? = null
    private var tvModelInfo: TextView? = null
    private var llChips: LinearLayout? = null
    private var llPendingImage: LinearLayout? = null
    private var ivPendingThumb: ImageView? = null
    private var tvPendingName: TextView? = null

    private val adapter = ChatAdapter(
        onCopy = { text -> copyToClipboard("EX reply", text) },
        onSpeak = { text -> speakReply(text) }
    )

    private var conversationId: String =
        activity.getSharedPreferences("ex_chat", Context.MODE_PRIVATE)
            .getString("current_conversation", "default") ?: "default"

    private var activeSkill: SkillEntity? = null
    private var skillsCache: List<SkillEntity> = emptyList()
    private var pendingCalendar: ParsedCalendarAdd? = null

    private var pendingImageBase64: String? = null
    private var pendingImageBitmap: Bitmap? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeak: String? = null

    init {
        if (conversationId.isBlank()) conversationId = "default"
    }

    // ---- view lifecycle ----

    fun view(container: FrameLayout): View {
        root?.let { return it }
        val inflated = LayoutInflater.from(activity).inflate(R.layout.tab_chat, container, false)
        root = inflated

        rvChat = inflated.findViewById(R.id.rvChat)
        etInput = inflated.findViewById(R.id.etChatInput)
        tvTyping = inflated.findViewById(R.id.tvTyping)
        tvModelInfo = inflated.findViewById(R.id.tvChatModel)
        llChips = inflated.findViewById(R.id.llSkillChips)
        llPendingImage = inflated.findViewById(R.id.llPendingImage)
        ivPendingThumb = inflated.findViewById(R.id.ivPendingThumb)
        tvPendingName = inflated.findViewById(R.id.tvPendingName)

        rvChat?.layoutManager = LinearLayoutManager(activity)
        rvChat?.adapter = adapter

        inflated.findViewById<Button>(R.id.btnSendChat).setOnClickListener { sendTyped() }
        inflated.findViewById<Button>(R.id.btnAttachImage).setOnClickListener { pickImage() }
        inflated.findViewById<Button>(R.id.btnMicChat).setOnClickListener { startVoice() }
        inflated.findViewById<Button>(R.id.btnRemoveImage).setOnClickListener { clearPendingImage() }
        inflated.findViewById<Button>(R.id.btnChatLook).setOnClickListener {
            lookAtScreen("Look at my screen and explain what is on it.")
        }
        inflated.findViewById<Button>(R.id.btnChatRead).setOnClickListener {
            readScreenNow()
        }
        inflated.findViewById<Button>(R.id.btnChatSearch).setOnClickListener { showSearchDialog() }
        inflated.findViewById<Button>(R.id.btnChatNew).setOnClickListener { newChat() }
        inflated.findViewById<Button>(R.id.btnChatClear).setOnClickListener { confirmClearChat() }

        etInput?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendTyped()
                true
            } else false
        }

        updateModelInfo()
        loadConversation()
        return inflated
    }

    fun onShown() {
        updateModelInfo()
        scope.launch { loadSkillsAndChips() }
    }

    fun shutdown() {
        try {
            speechRecognizer?.destroy()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        speechRecognizer = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        tts = null
    }

    // ---- public entry points used by MainActivity / other tabs ----

    fun prefill(text: String?) {
        if (text.isNullOrBlank()) return
        if (root == null) return
        etInput?.setText(text)
        etInput?.setSelection(text.length)
    }

    fun sendExternal(text: String) {
        if (root == null) return
        etInput?.setText(text)
        sendTyped()
    }

    fun lookAtScreenExternal() {
        lookAtScreen("Look at my screen and explain what is on it. If it is a design app, give layout, colour, font and spacing tips. If it is WhatsApp, suggest a reply.")
    }

    fun handleImageResult(data: Intent?) {
        val uri = data?.data ?: return
        handleImageUri(uri)
    }

    fun handleImageUri(uri: Uri) {
        scope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) { ImageFiles.decode(activity, uri) }
                if (decoded == null) {
                    toast("Couldn't read that image.")
                    return@launch
                }
                pendingImageBitmap?.recycle()
                pendingImageBitmap = decoded.bitmap
                pendingImageBase64 = decoded.base64
                withContext(Dispatchers.Main) {
                    ivPendingThumb?.setImageBitmap(decoded.bitmap)
                    tvPendingName?.text = decoded.name + " — type a message or tap Send"
                    llPendingImage?.visibility = View.VISIBLE
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                toast("Couldn't attach that image.")
            }
        }
    }

    fun activateSkill(skill: SkillEntity) {
        activeSkill = skill
        etInput?.hint = "For ${skill.buttonLabel}: type your text, or tap Send for clipboard…"
        updateModelInfo()
        toast("Skill “${skill.buttonLabel}” ready — type your text and tap Send.")
    }

    // ---- sending ----

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            activity.startActivityForResult(
                Intent.createChooser(intent, "Attach image"),
                MainActivity.REQ_CHAT_IMAGE
            )
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("No gallery app found to pick an image.")
        }
    }

    private fun clearPendingImage() {
        try {
            pendingImageBitmap?.recycle()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        pendingImageBitmap = null
        pendingImageBase64 = null
        llPendingImage?.visibility = View.GONE
        ivPendingThumb?.setImageBitmap(null)
    }

    private fun sendTyped() {
        val typed = etInput?.text?.toString()?.trim().orEmpty()
        val image = pendingImageBase64
        if (typed.isEmpty() && image == null) {
            val skill = activeSkill
            if (skill != null) {
                activeSkill = null
                etInput?.hint = "Message EX…"
                updateModelInfo()
                dispatch("[Skill: ${skill.buttonLabel}]", "", null, forcedSkill = skill)
                return
            }
            toast("Type a message, attach a photo, or tap Mic.")
            return
        }
        etInput?.setText("")
        if (image != null) clearPendingImage()
        val display = typed.ifEmpty { "[Photo]" }
        dispatch(display, typed, image)
    }

    private fun dispatch(displayText: String, rawText: String, imageBase64: String?, forcedSkill: SkillEntity? = null) {
        addUi(ChatUi("user", displayText))
        scrollToBottom()
        showTyping(true)
        scope.launch {
            try {
                if (imageBase64 != null) {
                    val prompt = rawText.ifBlank {
                        "Describe this image. If it is a design/flyer, critique layout, colour, font and spacing " +
                            "and write a caption with hashtags plus a WhatsApp broadcast message."
                    }
                    val result = ai.simpleAsk(
                        systemExtra = "The user attached an image in EX chat. Answer like a friend beside them: brief, useful.",
                        userText = prompt,
                        imageBase64 = imageBase64
                    )
                    val answer = when {
                        result.error != null -> "Error: ${result.error}"
                        result.text.isNullOrBlank() -> "I looked at the image but got no answer back."
                        else -> result.text
                    }
                    finishLocal(displayText, rawText.ifBlank { "[Photo]" }, answer, result.modelUsed)
                    return@launch
                }

                // Calendar confirmation pending?
                val pending = pendingCalendar
                if (pending != null && rawText.isNotBlank()) {
                    val norm = rawText.trim().lowercase()
                    val yes = norm in setOf("yes", "y", "confirm", "confirmed", "save", "add it", "yes please", "do it")
                    val no = norm in setOf("no", "n", "cancel", "nope", "don't", "dont")
                    if (yes) {
                        finishLocal(displayText, rawText, confirmCalendarAdd(pending))
                        return@launch
                    }
                    if (no) {
                        pendingCalendar = null
                        finishLocal(displayText, rawText, "Cancelled — nothing was added to your calendar.")
                        return@launch
                    }
                }

                val skillToRun = forcedSkill ?: takeActiveSkillFor(rawText)
                if (skillToRun != null) {
                    val answer = SkillRunner.run(activity, skillToRun, rawText, ai)
                    finishLocal(displayText, rawText.ifBlank { "[Skill: ${skillToRun.buttonLabel}]" }, answer)
                    return@launch
                }

                val local = routeLocal(rawText)
                if (local != null) {
                    finishLocal(displayText, rawText, local)
                    return@launch
                }

                askViaAi(displayText, rawText)
            } catch (e: Exception) {
                CrashLog.log(e)
                showTyping(false)
                addUi(ChatUi("model", "EX hit a problem: ${e.message}. Details are in Settings > Crash Log."))
                scrollToBottom()
            }
        }
    }

    private suspend fun finishLocal(displayText: String, userText: String, answer: String, modelUsed: String? = null) {
        showTyping(false)
        addUi(ChatUi("model", answer, modelUsed))
        scrollToBottom()
        try {
            repo.saveChat("user", userText.ifBlank { displayText }, conversationId)
            repo.saveChat("model", answer, conversationId)
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        updateModelInfo()
    }

    private fun takeActiveSkillFor(raw: String): SkillEntity? {
        activeSkill?.let {
            activeSkill = null
            etInput?.hint = "Message EX…"
            updateModelInfo()
            return it
        }
        if (raw.isBlank()) return null
        val lower = raw.lowercase()
        return skillsCache.firstOrNull { skill ->
            skill.triggerPhrase.isNotBlank() && lower.contains(skill.triggerPhrase.lowercase())
        }
    }

    // ---- AI path (with tool approval) ----

    private fun currentScreenContext(): ScreenContext {
        val service = ExAccessibilityService.get()
        return ScreenContext(
            appPackage = service?.currentPackage,
            appLabel = service?.currentAppLabel(),
            screenText = try { service?.currentScreenText()?.take(4000) } catch (e: Exception) { null },
            editableText = try { service?.currentEditableText() } catch (e: Exception) { null },
            screenshotBase64 = null
        )
    }

    private fun askViaAi(displayText: String, rawText: String) {
        ai.ask(rawText, currentScreenContext(), object : AiUi {
            override fun onAnswer(text: String) {
                showTyping(false)
                addUi(ChatUi("model", text))
                scrollToBottom()
                updateModelInfo()
            }

            override fun onAnswer(text: String, modelUsed: String?) {
                showTyping(false)
                addUi(ChatUi("model", text, modelUsed))
                scrollToBottom()
                updateModelInfo()
            }

            override fun onToolCall(call: FunctionCall) {
                showTyping(false)
                showToolApproval(displayText, rawText, call)
            }

            override fun onError(message: String) {
                showTyping(false)
                addUi(ChatUi("model", "Error: $message"))
                scrollToBottom()
                scope.launch {
                    try {
                        repo.saveChat("user", rawText, conversationId)
                    } catch (e: Exception) {
                        CrashLog.log(e)
                    }
                }
            }
        }, conversationId = conversationId)
    }

    private fun showToolApproval(userText: String, rawText: String, call: FunctionCall) {
        val description = describeCall(call)
        try {
            AlertDialog.Builder(activity)
                .setTitle("EX wants to do this")
                .setMessage(description + "\n\nNothing runs until you tap Approve. EX never sends messages or calls by itself.")
                .setPositiveButton("Approve") { _, _ ->
                    addUi(ChatUi("model", "Running: $description"))
                    scrollToBottom()
                    ai.executeApproved(call, object : AiUi {
                        override fun onAnswer(text: String) {
                            addUi(ChatUi("model", text))
                            scrollToBottom()
                            scope.launch {
                                try {
                                    repo.saveChat("user", rawText, conversationId)
                                    repo.saveChat("model", text, conversationId)
                                } catch (e: Exception) {
                                    CrashLog.log(e)
                                }
                            }
                        }

                        override fun onAnswer(text: String, modelUsed: String?) = onAnswer(text)

                        override fun onToolCall(inner: FunctionCall) {
                            addUi(ChatUi("model", "EX wanted another step (${inner.name}). Tap Send again if you still want it."))
                            scrollToBottom()
                        }

                        override fun onError(message: String) {
                            addUi(ChatUi("model", "Error: $message"))
                            scrollToBottom()
                        }
                    })
                }
                .setNegativeButton("Cancel") { _, _ ->
                    addUi(ChatUi("model", "Cancelled — nothing ran."))
                    scrollToBottom()
                    scope.launch {
                        try {
                            repo.saveChat("user", rawText, conversationId)
                        } catch (e: Exception) {
                            CrashLog.log(e)
                        }
                    }
                }
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
            addUi(ChatUi("model", "EX wanted to use a tool ($description) but the approval prompt failed. Details in Settings > Crash Log."))
            scrollToBottom()
        }
    }

    private fun describeCall(call: FunctionCall): String {
        val args = try {
            call.args.keys().asSequence().joinToString(", ") { key -> "$key=${call.args.optString(key)}" }
        } catch (e: Exception) {
            ""
        }
        return if (args.isBlank()) call.name else "${call.name}($args)"
    }

    // ---- local commands ----

    private val rememberRegex =
        Regex("^(?:ex\\s+)?(?:please\\s+)?remember(?:\\s+that)?[:\\s]+(.+)$", RegexOption.IGNORE_CASE)
    private val saveRegex =
        Regex("^(?:save this|note this|save)[:\\s]+(.+)$", RegexOption.IGNORE_CASE)
    private val forgetRegex =
        Regex("^(?:forget|delete|remove)(?:\\s+memory)?(?:\\s+(?:about|that))?\\s*[:\\s]*(.*)$", RegexOption.IGNORE_CASE)
    private val callRegex =
        Regex("^(?:please\\s+)?(?:call|dial)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val openRegex =
        Regex("^(?:please\\s+)?(?:open|launch|start)\\s+(.+)$", RegexOption.IGNORE_CASE)

    /** Returns a ready answer for local commands, or null to fall through to Gemini. */
    private suspend fun routeLocal(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()

        // Memory: "remember that ..."
        rememberRegex.find(trimmed)?.let { m ->
            val fact = m.groupValues[1].trim()
            if (fact.isNotEmpty()) {
                repo.addMemory(fact)
                return "Saved to memory: $fact"
            }
        }
        saveRegex.find(trimmed)?.let { m ->
            // Avoid hijacking "save ..." sentences that are really requests to EX.
            val fact = m.groupValues[1].trim()
            if (fact.isNotEmpty() && trimmed.lowercase().startsWith("save this")) {
                repo.addMemory(fact)
                return "Saved to memory: $fact"
            }
        }

        // Profile memory from chat: "my name is ...", "I am a graphic designer", "my price for flyer is ..."
        Regex("^(?:my name is|call me)\\s+(.+)$", RegexOption.IGNORE_CASE).find(trimmed)?.let { m ->
            val name = m.groupValues[1].trim().trim('.', '!')
            if (name.isNotEmpty()) {
                settings.userName = name
                return "Got it — I'll call you $name. Saved to your EX profile."
            }
        }
        Regex("^(?:i am|i'm)\\s+(?:a\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(trimmed)?.let { m ->
            val rest = m.groupValues[1].trim()
            // Only treat as work if it sounds like a role, not a mood/feeling.
            val roleWords = listOf("designer", "teacher", "developer", "writer", "photographer", "marketer", "student", "trader", "business")
            if (roleWords.any { rest.lowercase().contains(it) }) {
                settings.workType = rest.replaceFirstChar { it.uppercase() }
                return "Saved to your profile: work = ${settings.workType}."
            }
        }
        Regex("^(?:my price for|i charge|price for)\\s+(.+)$", RegexOption.IGNORE_CASE).find(trimmed)?.let { m ->
            val fact = m.groupValues[1].trim()
            if (fact.isNotEmpty()) {
                val line = "Price: $fact"
                val existing = settings.priceList
                settings.priceList = if (existing.contains(fact)) existing else {
                    if (existing.isBlank()) line else existing + "\n" + line
                }
                return "Added to your price list: $line"
            }
        }

        // Forget / delete a memory
        forgetRegex.find(trimmed)?.let { m ->
            val needle = m.groupValues[1].trim()
            if (needle.lowercase() in setOf("everything", "all", "all memories")) {
                repo.clearMemories()
                return "All saved memories cleared. Your profile (name/prices in Settings) is untouched — clear that there if you want."
            }
            if (needle.isNotEmpty()) {
                val deleted = repo.deleteMemoryContaining(needle)
                return if (deleted > 0) {
                    "Deleted the memory about “$needle”."
                } else {
                    "I couldn't find a saved memory about “$needle”. Ask “what do you remember about me” to see the list."
                }
            }
        }

        // "what do you remember about me"
        if (lower.contains("what do you remember") || lower == "show memories" ||
            lower == "my memories" || lower.contains("remind me what you know")
        ) {
            return rememberSummary()
        }

        // Notifications (real locally-stored data)
        if (lower.contains("missed") && lower.contains("whatsapp")) {
            return missedWhatsAppSummary()
        }
        if (lower.contains("important") && lower.contains("notification")) {
            return importantTodaySummary()
        }
        if ((lower.contains("summarise") || lower.contains("summarize")) && lower.contains("notification")) {
            return SkillRunner.notificationsSummary(activity, extras)
        }
        if (lower == "clear notifications" || lower.contains("clear my notifications")) {
            extras.clearNotifications()
            return "Stored notifications cleared."
        }

        // Calendar read
        val wantsCalendarRead = lower.contains("my calendar") ||
            (lower.contains("calendar") && (lower.contains("what") || lower.contains("show") || lower.contains("today") || lower.contains("tomorrow"))) ||
            ((lower.contains("today") || lower.contains("tomorrow")) && lower.contains("on my"))
        if (wantsCalendarRead && !isCalendarAdd(lower)) {
            val offset = if (lower.contains("tomorrow")) 1 else 0
            return withContext(Dispatchers.IO) { CalendarHelper.daySummary(activity, offset) }
        }

        // Calendar add (confirmation first)
        if (isCalendarAdd(lower)) {
            val parsed = withContext(Dispatchers.IO) { CalendarHelper.parseAddCommand(trimmed) }
                ?: return "I couldn't find a clear date and time in that. Try: “Add client meeting tomorrow 2pm”."
            pendingCalendar = parsed
            val whenText = java.text.SimpleDateFormat("EEEE, d MMM 'at' h:mm a", Locale.getDefault())
                .format(java.util.Date(parsed.startMillis))
            return "Add “${parsed.title}” on $whenText (${parsed.durationMinutes} min) to your calendar?\n" +
                "Reply YES to confirm, or NO to cancel. Nothing is saved yet."
        }

        // Calculator (maths answered directly with working)
        CalculatorEngine.tryEvaluate(trimmed)?.let { math ->
            return "Working: ${CalculatorEngine.workingLine(math)}"
        }
        if (lower.contains("calculator")) {
            return withContext(Dispatchers.IO) { AppLauncher.openAppByName(activity, "Calculator") }
        }

        // Open apps by prompt
        openRegex.find(trimmed)?.let { m ->
            var target = m.groupValues[1].trim()
            val searchSplit = target.split(Regex("\\s+and search\\s+", RegexOption.IGNORE_CASE), limit = 2)
            if (searchSplit.size == 2) {
                val query = searchSplit[1].trim()
                return AppLauncher.openChromeSearch(activity, query)
            }
            target = target.replace(Regex("\\s+and search.*$", RegexOption.IGNORE_CASE), "").trim()
            return withContext(Dispatchers.IO) { AppLauncher.openAppByName(activity, target) }
        }

        // call <name> — dialer prefilled, user presses call
        callRegex.find(trimmed)?.let { m ->
            var name = m.groupValues[1].trim().replace(Regex("\\s+(?:on the phone|please)$", RegexOption.IGNORE_CASE), "")
            name = name.removeSuffix(" on phone").trim()
            if (name.isNotEmpty()) return callContact(name)
        }

        // WhatsApp <name>: <message> — chat prefilled, user presses send
        whatsappCommand(trimmed)?.let { (name, message) ->
            return whatsappTo(name, message)
        }

        // Alarm / timer — opens Clock, user confirms there
        if (lower.contains("alarm")) {
            alarmCommand(trimmed)?.let { return it }
        }
        if (lower.contains("timer")) {
            timerCommand(trimmed)?.let { return it }
        }

        // Read this note/screen via Accessibility (optional)
        if ((lower.contains("read this") || lower.contains("read the screen") ||
                lower.contains("summarise this") || lower.contains("summarize this") ||
                lower.contains("rewrite this note") || lower.contains("read this note"))
        ) {
            return readScreenAnswer(trimmed)
        }

        // Look at screen (explicit command only)
        if (isLookCommand(lower)) {
            return lookAtScreenAnswer(trimmed)
        }

        // Phone status questions
        if (lower.contains("battery") || lower.contains("storage") ||
            lower.contains("phone status") || lower.contains("android version") ||
            lower.contains("how is my phone")
        ) {
            return DeviceInfo.phoneSummary(activity, settings)
        }

        // Daily plan without a saved skill
        if (lower.contains("daily plan") || lower.contains("plan my day") || lower.contains("plan for today")) {
            return SkillRunner.dailyPlanFallback(activity, ai)
        }

        return null
    }

    private fun isCalendarAdd(lower: String): Boolean {
        val startsAdd = Regex("^(please\\s+)?(add|create|schedule|set up|put)\\b").containsMatchIn(lower)
        val mentions = lower.contains("calendar") || lower.contains("meeting") ||
            lower.contains("appointment") || lower.contains("event")
        val hasWhen = lower.contains("today") || lower.contains("tomorrow") ||
            Regex("\\d").containsMatchIn(lower)
        return (startsAdd && mentions && hasWhen) || lower.contains("to my calendar")
    }

    private suspend fun confirmCalendarAdd(parsed: ParsedCalendarAdd): String {
        if (!CalendarHelper.hasWrite(activity)) {
            host.requestAppPermission(
                Manifest.permission.WRITE_CALENDAR,
                MainActivity.REQ_CALENDAR_WRITE
            )
            return "Calendar write permission is off. I asked for it — grant it, then reply YES again and I'll add “${parsed.title}”."
        }
        val ok = withContext(Dispatchers.IO) {
            CalendarHelper.addEvent(activity, parsed.title, parsed.startMillis, parsed.durationMinutes)
        }
        pendingCalendar = null
        val whenText = java.text.SimpleDateFormat("EEEE, d MMM 'at' h:mm a", Locale.getDefault())
            .format(java.util.Date(parsed.startMillis))
        return if (ok) {
            "Added to your calendar: “${parsed.title}” on $whenText."
        } else {
            "Couldn't add that event — no writable calendar was found on this phone."
        }
    }

    private fun isLookCommand(lower: String): Boolean {
        val phrases = listOf(
            "look at screen", "look at my screen", "look at the screen",
            "what's on my screen", "whats on my screen", "what is on my screen",
            "what am i looking at", "describe this screen", "describe this design",
            "explain this screen", "explain this design", "critique this", "this design"
        )
        return phrases.any { lower.contains(it) }
    }

    private fun callContact(name: String): String {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            host.requestAppPermission(Manifest.permission.READ_CONTACTS, MainActivity.REQ_CONTACTS)
            return "Contacts permission is off — I asked for it. Grant it, then say “call $name” again."
        }
        val hit = AppLauncher.findContact(activity, name)
            ?: return "Contact “$name” not found. Check the spelling or add them in Contacts first."
        if (hit.number.isBlank()) {
            return "“${hit.name}” has no phone number saved. I opened the dialer instead."
        }
        return AppLauncher.openDialer(activity, hit.number)
    }

    private fun whatsappCommand(raw: String): Pair<String, String>? {
        // WhatsApp <name>: <message>
        Regex("^whatsapp\\s+(.+?)\\s*[:\\-]\\s*(.*)$", RegexOption.IGNORE_CASE).find(raw)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.isNotEmpty()) return name to m.groupValues[2].trim()
        }
        // message <name> on whatsapp: <message>  /  send whatsapp to <name>: <message>
        Regex(
            "^(?:message|send(?:\\s+a)? whatsapp(?: message)? to)\\s+(.+?)\\s*(?:on whatsapp)?\\s*[:\\-]\\s*(.*)$",
            RegexOption.IGNORE_CASE
        ).find(raw)?.let { m ->
            val name = m.groupValues[1].trim().removeSuffix(" on whatsapp").trim()
            if (name.isNotEmpty()) return name to m.groupValues[2].trim()
        }
        return null
    }

    private fun whatsappTo(name: String, message: String): String {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            host.requestAppPermission(Manifest.permission.READ_CONTACTS, MainActivity.REQ_CONTACTS)
            return "Contacts permission is off — I asked for it. Grant it, then send that again."
        }
        val hit = AppLauncher.findContact(activity, name)
        return if (hit == null) {
            AppLauncher.openAppByName(activity, "WhatsApp") +
                " (“$name” wasn't found in contacts, so open the chat there. I won't send anything for you.)"
        } else {
            AppLauncher.openWhatsAppMessage(activity, hit.number, message)
        }
    }

    private fun alarmCommand(raw: String): String? {
        val match = Regex("(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm)?\\b", RegexOption.IGNORE_CASE).find(raw)
            ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        when (match.groupValues[3].lowercase()) {
            "pm" -> if (hour < 12) hour += 12
            "am" -> if (hour == 12) hour = 0
            else -> if (hour in 1..7 && minute >= 0 && !raw.contains(":")) hour += 12
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        var label = raw.replace(match.value, " ")
            .replace(Regex("\\b(set|an?|the|alarm|for|at)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+", RegexOption.MULTILINE), " ")
            .trim().trim('.', '!', '?', '-')
        if (label.length > 40) label = label.take(40)
        return AppLauncher.openAlarm(activity, hour, minute, label)
    }

    private fun timerCommand(raw: String): String? {
        val match = Regex("(\\d+)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\\b", RegexOption.IGNORE_CASE)
            .find(raw) ?: return null
        val n = match.groupValues[1].toIntOrNull() ?: return null
        val unit = match.groupValues[2].lowercase()
        val seconds = when {
            unit.startsWith("hour") || unit.startsWith("hr") -> n * 3600
            unit.startsWith("min") -> n * 60
            else -> n
        }
        var label = raw.replace(match.value, " ")
            .replace(Regex("\\b(set|a|the|timer|for)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+", RegexOption.MULTILINE), " ")
            .trim().trim('.', '!', '?', '-')
        return AppLauncher.openTimer(activity, seconds.coerceAtLeast(10), label)
    }

    private suspend fun rememberSummary(): String {
        val profile = settings.profileSummary()
        val memories = repo.memories().take(30)
        val sb = StringBuilder()
        sb.append("Here's what I know:\n")
        if (profile.isNotBlank()) sb.append("\nProfile:\n").append(profile).append('\n')
        if (memories.isEmpty()) {
            sb.append("\nNo saved memory facts yet. Say “remember that …” and I'll keep it here, on this phone.")
        } else {
            sb.append("\nMemories:\n")
            memories.forEach { sb.append("• ").append(it.text).append('\n') }
            sb.append("\nManage them in Settings > Memories, or say “forget …”.")
        }
        return sb.toString().trim()
    }

    private suspend fun missedWhatsAppSummary(): String {
        val items = withContext(Dispatchers.IO) {
            extras.notificationsForPackage("com.whatsapp", 30) +
                extras.notificationsForPackage("com.whatsapp.w4b", 30)
        }.sortedByDescending { it.postedAt }
        if (items.isEmpty()) {
            return "No WhatsApp messages are stored on this phone. Turn on Notification Access in " +
                "EX Settings and keep it on — then I can list missed WhatsApp messages here. Nothing leaves the phone."
        }
        return SkillRunner.todayNotificationsSummary(activity, extras, items)
    }

    private suspend fun importantTodaySummary(): String {
        val since = MemoryRepository.startOfToday()
        val items = extras.notificationsSince(since, 100)
        if (items.isEmpty()) {
            return "No notifications stored for today yet. If Notification Access is on, new ones will appear here."
        }
        val importantWords = listOf(
            "meeting", "call me", "urgent", "important", "payment", "delivery", "invoice",
            "class", "appointment", "deadline", "missed", "client"
        )
        val filtered = items.filter { n ->
            val hay = (n.title + " " + n.text).lowercase()
            importantWords.any { hay.contains(it) } || n.pkg.contains("whatsapp")
        }
        val chosen = if (filtered.isNotEmpty()) filtered else items
        return SkillRunner.todayNotificationsSummary(activity, extras, chosen)
    }

    private suspend fun readScreenAnswer(raw: String): String {
        val service = ExAccessibilityService.get()
            ?: return "Accessibility is off (that's fine — it's optional). Turn it on in EX Settings > Permissions " +
                "if you want me to read screens, then open the note/screen and say “read this” again."
        val screenText = try { service.currentScreenText() } catch (e: Exception) { null }
        if (screenText.isNullOrBlank()) {
            return "I can't read this screen — it may be a banking/password screen (never read), or Accessibility just turned on. Open the note again and retry."
        }
        val lower = raw.lowercase()
        val instruction = when {
            lower.contains("rewrite") -> "Rewrite the visible text professionally and clearly. Reply only with the rewritten text."
            lower.contains("summarise") || lower.contains("summarize") -> "Summarise the following visible text briefly, preserving key details."
            else -> "Explain/summarise the following visible text briefly for the user, like a friend beside them."
        }
        val label = service.currentAppLabel() ?: "this screen"
        val result = ai.simpleAsk(
            systemExtra = instruction,
            userText = "Current app: $label\nVisible text:\n${screenText.take(5000)}"
        )
        return result.error?.let { "Error: $it" } ?: result.text ?: "I read the screen but got no answer back."
    }

    private suspend fun lookAtScreenAnswer(prompt: String): String {
        val bitmap = captureBitmapSuspend()
            ?: return "Couldn't capture the screen. If Accessibility is off, allow the Android screen-record " +
                "prompt when it appears. (Accessibility is optional — turn it on in EX Settings for instant screenshots.)"
        return try {
            val base64 = Util.bitmapToBase64Jpeg(bitmap)
            bitmap.recycle()
            val label = ExAccessibilityService.get()?.currentAppLabel() ?: "this screen"
            val result = ai.simpleAsk(
                systemExtra = "The user asked EX to look at this screen on purpose. Explain what is on screen " +
                    "like a person beside them. Design apps: layout, colour, font, spacing tips. WhatsApp: suggest a reply. Brief.",
                userText = "$prompt\nCurrent app: $label",
                imageBase64 = base64
            )
            when {
                result.error != null -> "Error: ${result.error}"
                result.text.isNullOrBlank() -> "I looked, but got no answer back."
                result.modelUsed.isNullOrBlank() -> result.text
                else -> result.text + "\n— via ${result.modelUsed}"
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            "Looking at the screen failed inside EX. Details in Settings > Crash Log."
        }
    }

    private fun lookAtScreen(prompt: String) {
        addUi(ChatUi("user", prompt.take(60)))
        showTyping(true)
        scrollToBottom()
        scope.launch {
            try {
                val answer = lookAtScreenAnswer(prompt)
                showTyping(false)
                addUi(ChatUi("model", answer))
                scrollToBottom()
                try {
                    repo.saveChat("user", prompt, conversationId)
                    repo.saveChat("model", answer, conversationId)
                } catch (e: Exception) {
                    CrashLog.log(e)
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                showTyping(false)
                addUi(ChatUi("model", "Looking failed: ${e.message}"))
                scrollToBottom()
            }
        }
    }

    private fun readScreenNow() {
        addUi(ChatUi("user", "Read this screen"))
        showTyping(true)
        scrollToBottom()
        scope.launch {
            try {
                val answer = readScreenAnswer("read this screen")
                showTyping(false)
                addUi(ChatUi("model", answer))
                scrollToBottom()
                try {
                    repo.saveChat("user", "Read this screen", conversationId)
                    repo.saveChat("model", answer, conversationId)
                } catch (e: Exception) {
                    CrashLog.log(e)
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                showTyping(false)
                addUi(ChatUi("model", "Reading failed: ${e.message}"))
                scrollToBottom()
            }
        }
    }

    private suspend fun captureBitmapSuspend(): Bitmap? = suspendCancellableCoroutine { cont ->
        try {
            ScreenshotController.capture(activity) { bitmap ->
                if (cont.isActive) cont.resume(bitmap)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            if (cont.isActive) cont.resume(null)
        }
    }

    // ---- conversations: load / search / new / clear ----

    private fun setConversation(id: String) {
        conversationId = id.ifBlank { "default" }
        chatPrefs.edit().putString("current_conversation", conversationId).apply()
    }

    private fun loadConversation() {
        scope.launch {
            try {
                val msgs = repo.conversationMessages(conversationId).takeLast(200)
                withContext(Dispatchers.Main) {
                    val ui = msgs.map { ChatUi(it.role, it.text) }.toMutableList()
                    if (ui.isEmpty()) {
                        ui.add(
                            ChatUi(
                                "model",
                                "Hey, I'm EX. What are we doing today?\n" +
                                    "Try: “open WhatsApp”, “add client meeting tomorrow 2pm”, " +
                                    "“what's on my calendar today”, or just gist with me."
                            )
                        )
                    }
                    adapter.submit(ui)
                    scrollToBottom()
                    updateModelInfo()
                }
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }
    }

    private fun newChat() {
        setConversation("chat_" + System.currentTimeMillis())
        activeSkill = null
        pendingCalendar = null
        clearPendingImage()
        etInput?.hint = "Message EX…"
        adapter.clearAll()
        addUi(
            ChatUi(
                "model",
                "Fresh chat started. Hey, I'm EX — what are we doing?"
            )
        )
        scrollToBottom()
        updateModelInfo()
        toast("New chat started.")
    }

    private fun confirmClearChat() {
        try {
            AlertDialog.Builder(activity)
                .setTitle("Clear this chat?")
                .setMessage("This deletes the messages in the current conversation on this phone. Other chats are kept.")
                .setPositiveButton("Clear chat") { _, _ ->
                    scope.launch {
                        try {
                            repo.clearConversation(conversationId)
                        } catch (e: Exception) {
                            CrashLog.log(e)
                        }
                        withContext(Dispatchers.Main) {
                            adapter.clearAll()
                            addUi(ChatUi("model", "Chat cleared. Fresh start — what are we doing?"))
                            scrollToBottom()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun showSearchDialog() {
        val input = EditText(activity).apply {
            hint = "Search your chats…"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        try {
            AlertDialog.Builder(activity)
                .setTitle("Search chats")
                .setView(input)
                .setPositiveButton("Search") { _, _ ->
                    val q = input.text.toString().trim()
                    if (q.isEmpty()) return@setPositiveButton
                    scope.launch {
                        val results = repo.searchChats(q, 30)
                        withContext(Dispatchers.Main) {
                            if (results.isEmpty()) {
                                toast("No chats matched “$q”.")
                                return@withContext
                            }
                            val labels = results.map { r ->
                                val date = java.text.SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault())
                                    .format(java.util.Date(r.createdAt))
                                "$date • ${r.text.take(70).replace("\n", " ")}"
                            }.toTypedArray()
                            AlertDialog.Builder(activity)
                                .setTitle("Chats matching “$q”")
                                .setItems(labels) { _, which ->
                                    val picked = results[which]
                                    setConversation(picked.conversationId)
                                    loadConversation()
                                    toast("Opened that chat.")
                                }
                                .setNegativeButton("Close", null)
                                .show()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    // ---- skills chips ----

    private suspend fun loadSkillsAndChips() {
        try {
            extras.ensurePreloadedSkills()
            val skills = extras.skills()
            withContext(Dispatchers.Main) {
                skillsCache = skills
                buildChips(skills)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun buildChips(skills: List<SkillEntity>) {
        val container = llChips ?: return
        container.removeAllViews()
        skills.take(12).forEach { skill ->
            val chip = Button(activity).apply {
                text = skill.buttonLabel.ifBlank { skill.name }
                isAllCaps = false
                textSize = 12f
                setTextColor(ContextCompat.getColor(activity, R.color.text))
                background = ContextCompat.getDrawable(activity, R.drawable.bg_btn_secondary)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener { activateSkill(skill) }
            }
            container.addView(chip)
        }
    }

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

    // ---- voice input ----

    @SuppressLint("MissingPermission")
    private fun startVoice() {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            host.requestAppPermission(Manifest.permission.RECORD_AUDIO, MainActivity.REQ_MIC)
            toast("Grant microphone access, then tap Mic again.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            toast("Voice input is not available on this phone.")
            return
        }
        try {
            speechRecognizer?.destroy()
            val recognizer = SpeechRecognizer.createSpeechRecognizer(activity)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        etInput?.setText(text)
                        etInput?.setSelection(text.length)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!text.isNullOrBlank()) {
                        etInput?.setText(text)
                        etInput?.setSelection(text.length)
                    }
                }

                override fun onError(error: Int) {
                    toast(
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission missing."
                            else -> "Voice error $error"
                        }
                    )
                }

                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            recognizer.startListening(intent)
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("Voice input failed on this phone.")
        }
    }

    // ---- TTS ----

    private fun ensureTts() {
        if (tts != null) return
        try {
            tts = TextToSpeech(activity) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    try {
                        tts?.language = Locale.UK
                    } catch (e: Exception) {
                        CrashLog.log(e)
                    }
                    pendingSpeak?.let { text ->
                        pendingSpeak = null
                        speakNow(text)
                    }
                }
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            tts = null
        }
    }

    private fun speakNow(text: String) {
        try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "exReply")
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun speakReply(text: String) {
        if (text.isBlank()) return
        ensureTts()
        if (ttsReady) speakNow(text) else pendingSpeak = text
    }

    // ---- small helpers ----

    private fun addUi(item: ChatUi) {
        adapter.add(item)
    }

    private fun scrollToBottom() {
        try {
            val count = adapter.itemCount
            if (count > 0) rvChat?.scrollToPosition(count - 1)
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun showTyping(show: Boolean) {
        try {
            tvTyping?.visibility = if (show) View.VISIBLE else View.GONE
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun updateModelInfo() {
        try {
            val last = settings.lastModelUsed
            val skill = activeSkill
            val base = if (last.isNotBlank()) {
                "Model: ${settings.model}" + if (last != settings.model) " · last answered via $last" else ""
            } else {
                "Model: ${settings.model} · screenshots use ${SettingsStore.VISION_MODEL}"
            }
            tvModelInfo?.text = if (skill != null) {
                "$base · Skill ready: ${skill.buttonLabel}"
            } else {
                base
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            toast("Copied.")
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("Couldn't copy on this phone.")
        }
    }

    private fun toast(message: String) {
        try {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }
}
