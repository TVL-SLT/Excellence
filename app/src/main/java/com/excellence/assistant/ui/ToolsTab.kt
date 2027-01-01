package com.excellence.assistant.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.accessibility.ExAccessibilityService
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.capture.ScreenshotController
import com.excellence.assistant.tools.AppLauncher
import com.excellence.assistant.tools.ImageFiles
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Tools tab: Clipboard Helper, Flyer Helper, quick writing tools,
 * an app-launcher grid, and screen tools. Results land in one output card
 * with Copy/Share.
 */
class ToolsTab(
    private val activity: AppCompatActivity,
    private val host: TabHost
) {

    private val ai by lazy { AiController(activity) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private var root: View? = null
    private var tvClipboardPreview: TextView? = null
    private var tvOutput: TextView? = null
    private var tvNotesAppName: TextView? = null
    private var ivFlyerPreview: ImageView? = null

    private var lastResult: String = ""
    private var flyerBase64: String? = null
    private var flyerBitmap: Bitmap? = null

    fun view(container: FrameLayout): View {
        root?.let { return it }
        val inflated = LayoutInflater.from(activity).inflate(R.layout.tab_tools, container, false)
        root = inflated
        tvClipboardPreview = inflated.findViewById(R.id.tvClipboardPreview)
        tvOutput = inflated.findViewById(R.id.tvToolOutput)
        tvNotesAppName = inflated.findViewById(R.id.tvNotesAppName)
        ivFlyerPreview = inflated.findViewById(R.id.ivFlyerPreview)

        inflated.findViewById<Button>(R.id.btnRefreshClipboard).setOnClickListener { refreshClipboard() }
        inflated.findViewById<Button>(R.id.btnClipPro).setOnClickListener {
            runClipboardAction("Rewrite the following text professionally and clearly. Keep the meaning and the user's voice. Reply only with the rewritten text.")
        }
        inflated.findViewById<Button>(R.id.btnClipFriendly).setOnClickListener {
            runClipboardAction("Rewrite the following text in a warm, friendly tone. Keep the meaning. Reply only with the rewritten text.")
        }
        inflated.findViewById<Button>(R.id.btnClipGrammar).setOnClickListener {
            runClipboardAction("Fix the grammar, spelling and punctuation of the following text. Keep the meaning and voice. Reply only with the corrected text.")
        }
        inflated.findViewById<Button>(R.id.btnClipPidgin).setOnClickListener {
            runClipboardAction("Translate between English and Nigerian Pidgin. If the input is English, reply in natural Pidgin. If the input is Pidgin, reply in clean English. Reply only with the translation.")
        }
        inflated.findViewById<Button>(R.id.btnClipSummarise).setOnClickListener {
            runClipboardAction("Summarise the following text briefly. Use short bullets for the key points. No lecture.")
        }
        inflated.findViewById<Button>(R.id.btnClipCaption).setOnClickListener {
            runClipboardAction("Write a catchy caption for the following text/post, then a line of relevant hashtags. Ready to copy-paste.")
        }
        inflated.findViewById<Button>(R.id.btnClipPrice).setOnClickListener {
            runClipboardAction("Draft a WhatsApp reply to a client about the following message. Use the user's price list from their profile, protect the price, be polite and firm, and end with one clear next step (e.g. send design details + deposit). Reply only with the message text.")
        }

        inflated.findViewById<Button>(R.id.btnCopyToolOutput).setOnClickListener {
            val text = lastResult.ifBlank { tvOutput?.text?.toString().orEmpty() }
            if (text.isBlank() || text.startsWith("Your rewritten")) {
                toast("Nothing to copy yet — run a tool first.")
                return@setOnClickListener
            }
            copyToClipboard("EX result", text)
            toast("Copied EX result.")
        }
        inflated.findViewById<Button>(R.id.btnToolsShareResult).setOnClickListener {
            val text = lastResult.ifBlank { tvOutput?.text?.toString().orEmpty() }
            if (text.isBlank()) {
                toast("Nothing to share yet.")
                return@setOnClickListener
            }
            shareText(text)
        }

        inflated.findViewById<Button>(R.id.btnPickFlyer).setOnClickListener { pickFlyer() }
        inflated.findViewById<Button>(R.id.btnFlyerGo).setOnClickListener { runFlyerHelper() }

        inflated.findViewById<Button>(R.id.btnQuickCaption).setOnClickListener {
            showTextPrompt("Caption Generator", "What is the post/design about?") { topic ->
                runAiTool(
                    "Write a ready-to-post caption for this, plus hashtags. Short and catchy.",
                    topic
                )
            }
        }
        inflated.findViewById<Button>(R.id.btnQuickWhatsApp).setOnClickListener {
            showTextPrompt("WhatsApp Reply Writer", "Paste the WhatsApp message you want to reply to…", multiline = true) { message ->
                runAiTool(
                    "Draft a short WhatsApp reply to this message in the user's tone and language. Use their profile (style/prices/clients) where relevant. Reply only with the reply text.",
                    message
                )
            }
        }
        inflated.findViewById<Button>(R.id.btnQuickBusiness).setOnClickListener {
            showTextPrompt("Business Message Writer", "What message do you need? (e.g. remind a client about delivery tomorrow)") { topic ->
                runAiTool(
                    "Write a ready-to-send business message for this. Polite, clear, professional. Reply only with the message.",
                    topic
                )
            }
        }
        inflated.findViewById<Button>(R.id.btnQuickIdea).setOnClickListener {
            showTextPrompt("Idea Generator", "What do you need ideas for?") { topic ->
                runAiTool(
                    "Give practical ideas for this — short bullets, most useful first, no fluff.",
                    topic
                )
            }
        }

        val appButtons: Map<Int, String> = mapOf(
            R.id.btnAppWhatsApp to "WhatsApp",
            R.id.btnAppCanva to "Canva",
            R.id.btnAppCalculator to "Calculator",
            R.id.btnAppCalendar to "Calendar",
            R.id.btnAppNotes to "Notes",
            R.id.btnAppGallery to "Gallery",
            R.id.btnAppChrome to "Chrome",
            R.id.btnAppClock to "Clock",
            R.id.btnAppPhone to "Phone"
        )
        appButtons.forEach { (id, appName) ->
            inflated.findViewById<Button>(id).setOnClickListener {
                openAppNamed(appName)
            }
        }

        inflated.findViewById<Button>(R.id.btnToolsLook).setOnClickListener { lookAtScreen() }
        inflated.findViewById<Button>(R.id.btnToolsRead).setOnClickListener { readScreen() }

        refreshClipboard()
        refreshNotesAppLabel()
        return inflated
    }

    fun onShown() {
        refreshClipboard()
        refreshNotesAppLabel()
    }

    fun handleFlyerResult(data: Intent?) {
        val uri = data?.data ?: return
        handleFlyerUri(uri)
    }

    fun handleFlyerUri(uri: Uri) {
        scope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) { ImageFiles.decode(activity, uri, maxDim = 1280) }
                if (decoded == null) {
                    toast("Couldn't read that design image.")
                    return@launch
                }
                flyerBitmap?.recycle()
                flyerBitmap = decoded.bitmap
                flyerBase64 = decoded.base64
                withContext(Dispatchers.Main) {
                    ivFlyerPreview?.setImageBitmap(decoded.bitmap)
                    ivFlyerPreview?.visibility = View.VISIBLE
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                toast("Couldn't load that design.")
            }
        }
    }

    // ---- clipboard helper ----

    private fun refreshClipboard() {
        val text = clipboardText()
        tvClipboardPreview?.text = if (text.isBlank()) {
            "Clipboard is empty — copy some text, then tap Refresh."
        } else {
            text.take(600)
        }
    }

    private fun runClipboardAction(instruction: String) {
        val text = clipboardText()
        if (text.isBlank()) {
            setOutput("Clipboard is empty. Copy some text first, tap Refresh, then try again.")
            return
        }
        runAiTool(instruction, text.take(6000))
    }

    private fun runAiTool(systemExtra: String, userText: String, imageBase64: String? = null) {
        if (userText.isBlank() && imageBase64 == null) {
            setOutput("Give EX something to work with first.")
            return
        }
        setOutput("EX is thinking…")
        scope.launch {
            try {
                val result = ai.simpleAsk(
                    systemExtra = systemExtra,
                    userText = userText,
                    imageBase64 = imageBase64
                )
                withContext(Dispatchers.Main) {
                    when {
                        result.error != null -> setOutput("Error: ${result.error}")
                        result.text.isNullOrBlank() -> setOutput("EX returned no text. Try again.")
                        result.modelUsed.isNullOrBlank() -> setOutput(result.text)
                        else -> setOutput(result.text + "\n— via ${result.modelUsed}")
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                withContext(Dispatchers.Main) {
                    setOutput("Tool failed inside EX: ${e.message}")
                }
            }
        }
    }

    // ---- flyer helper ----

    private fun pickFlyer() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            activity.startActivityForResult(
                Intent.createChooser(intent, "Upload a design"),
                MainActivity.REQ_FLYER_IMAGE
            )
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("No gallery app found to pick an image.")
        }
    }

    private fun runFlyerHelper() {
        val image = flyerBase64
        if (image == null) {
            toast("Upload a design first.")
            return
        }
        setOutput("EX is looking at your design…")
        scope.launch {
            try {
                val result = ai.simpleAsk(
                    systemExtra = "You are a senior designer beside a graphic designer, plus a social media writer. " +
                        "Reply with exactly these three short sections:\n" +
                        "DESIGN CRITIQUE: layout, hierarchy, colour, font, spacing — specific, practical, most important fixes first.\n" +
                        "CAPTION: one ready-to-post caption with hashtags.\n" +
                        "WHATSAPP BROADCAST: a short message the designer can broadcast to clients about this design/service.\n" +
                        "Be brief and ready to copy. Note: analysis only — do not claim you edited the design.",
                    userText = "Critique this flyer/design and write the caption + WhatsApp broadcast.",
                    imageBase64 = image
                )
                withContext(Dispatchers.Main) {
                    when {
                        result.error != null -> setOutput("Error: ${result.error}")
                        result.text.isNullOrBlank() -> setOutput("EX returned no result for this design.")
                        result.modelUsed.isNullOrBlank() -> setOutput(result.text)
                        else -> setOutput(result.text + "\n— via ${result.modelUsed}")
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                withContext(Dispatchers.Main) {
                    setOutput("Flyer Helper failed inside EX: ${e.message}")
                }
            }
        }
    }

    // ---- screen tools ----

    private fun lookAtScreen() {
        setOutput("Looking at your screen… (only because you tapped Look at Screen)")
        scope.launch {
            try {
                val bitmap = captureBitmapSuspend()
                if (bitmap == null) {
                    setOutput(
                        "Couldn't capture the screen. If Accessibility is off, allow the Android " +
                            "screen-record prompt. Accessibility is optional — EX Settings explains why."
                    )
                    return@launch
                }
                val base64 = Util.bitmapToBase64Jpeg(bitmap)
                bitmap.recycle()
                val label = ExAccessibilityService.get()?.currentAppLabel() ?: "this screen"
                val result = ai.simpleAsk(
                    systemExtra = "The user tapped 'Look at Screen' on purpose. Explain like a person beside them. " +
                        "Design apps: layout, colour, font, spacing tips. WhatsApp: suggest a reply. Brief.",
                    userText = "What is on my screen right now ($label)? Give me the key points.",
                    imageBase64 = base64
                )
                withContext(Dispatchers.Main) {
                    when {
                        result.error != null -> setOutput("Error: ${result.error}")
                        result.text.isNullOrBlank() -> setOutput("I looked, but got no answer back.")
                        result.modelUsed.isNullOrBlank() -> setOutput(result.text)
                        else -> setOutput(result.text + "\n— via ${result.modelUsed}")
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                setOutput("Look at Screen failed inside EX: ${e.message}")
            }
        }
    }

    private fun readScreen() {
        setOutput("Reading this screen…")
        scope.launch {
            try {
                val service = ExAccessibilityService.get()
                if (service == null) {
                    setOutput(
                        "Accessibility is off (optional). Turn it on in EX Settings > Permissions " +
                            "if you want EX to read screen text, then open the screen and tap Read This Screen again."
                    )
                    return@launch
                }
                val text = try { service.currentScreenText() } catch (e: Exception) { null }
                if (text.isNullOrBlank()) {
                    setOutput("I can't read this screen — it may be a banking/password screen (never read), or Accessibility just turned on.")
                    return@launch
                }
                val label = service.currentAppLabel() ?: "this screen"
                val result = ai.simpleAsk(
                    systemExtra = "Summarise/explain the following visible screen text briefly for the user, like a friend beside them.",
                    userText = "Current app: $label\nVisible text:\n${text.take(5000)}"
                )
                withContext(Dispatchers.Main) {
                    when {
                        result.error != null -> setOutput("Error: ${result.error}")
                        result.text.isNullOrBlank() -> setOutput("I read the screen but got no answer back.")
                        result.modelUsed.isNullOrBlank() -> setOutput(result.text)
                        else -> setOutput(result.text + "\n— via ${result.modelUsed}")
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                setOutput("Read Screen failed inside EX: ${e.message}")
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

    // ---- apps ----

    private fun openAppNamed(appName: String) {
        scope.launch {
            try {
                val msg = withContext(Dispatchers.IO) { AppLauncher.openAppByName(activity, appName) }
                withContext(Dispatchers.Main) { toast(msg) }
            } catch (e: Exception) {
                CrashLog.log(e)
                toast("Couldn't open $appName.")
            }
        }
    }

    private fun refreshNotesAppLabel() {
        scope.launch {
            try {
                val notesApp = withContext(Dispatchers.IO) { AppLauncher.detectNotesApp(activity) }
                withContext(Dispatchers.Main) {
                    tvNotesAppName?.text = if (notesApp != null) {
                        "Detected notes app: ${notesApp.label} — “open Notes” and “read this note” use it."
                    } else {
                        "No notes app detected (Google Keep / Samsung Notes / ColorNote). Install one and EX will open it."
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }
    }

    // ---- helpers ----

    private fun showTextPrompt(title: String, hint: String, multiline: Boolean = false, onDone: (String) -> Unit) {
        val input = EditText(activity).apply {
            this.hint = hint
            inputType = if (multiline) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            if (multiline) minLines = 3
        }
        try {
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(input)
                .setPositiveButton("Do it") { _, _ ->
                    val text = input.text.toString().trim()
                    if (text.isEmpty()) {
                        toast("Type something first.")
                        return@setPositiveButton
                    }
                    onDone(text)
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun setOutput(text: String) {
        lastResult = text
        tvOutput?.text = text
    }

    private fun clipboardText(): String {
        return try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return ""
            if (clip.itemCount == 0) return ""
            clip.getItemAt(0).coerceToText(activity)?.toString()?.trim().orEmpty()
        } catch (e: Exception) {
            CrashLog.log(e)
            ""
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

    private fun shareText(text: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            activity.startActivity(Intent.createChooser(intent, "Share EX result"))
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("Couldn't open the share sheet.")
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
