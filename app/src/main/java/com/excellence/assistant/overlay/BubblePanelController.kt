package com.excellence.assistant.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.ai.AiUi
import com.excellence.assistant.ai.FunctionCall
import com.excellence.assistant.ai.ScreenContext
import com.excellence.assistant.capture.ScreenshotController
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The small panel that expands from the bubble tap — inside BubbleService.
 *
 * Crash-safety rules (this is the panel that used to crash the app):
 * - EVERY click handler is wrapped in try/catch and logs to CrashLog.
 * - addView is wrapped; if the overlay window can't be added we toast and stop.
 * - A bubble tap NEVER starts MediaProjection/screenshot. Capture happens
 *   only when the user explicitly taps "Look at Screen" in this panel.
 */
class BubblePanelController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val callback: Callback
) {

    interface Callback {
        fun onClose()
    }

    private val settings = SettingsStore(context)
    private val ai = AiController(context)
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private var rootView: View? = null

    private val etAsk: EditText? get() = rootView?.findViewById(R.id.etPanelAsk)
    private val tvAnswer: TextView? get() = rootView?.findViewById(R.id.tvPanelAnswer)

    fun isShowing(): Boolean = rootView != null

    fun show(prefill: String?) {
        if (rootView != null) {
            updatePrefill(prefill)
            return
        }
        try {
            val view = LayoutInflater.from(context).inflate(R.layout.view_bubble_panel, null)
            val widthPx = (context.resources.displayMetrics.widthPixels * 0.92f).toInt()
            val yMargin = (24f * context.resources.displayMetrics.density).toInt()
            val params = WindowManager.LayoutParams(
                widthPx,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = yMargin
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
            wire(view)
            try {
                windowManager.addView(view, params)
                rootView = view
            } catch (e: Exception) {
                CrashLog.log(e)
                rootView = null
                toast("EX panel couldn't open. Check overlay permission in EX Settings.")
                return
            }
            updatePrefill(prefill)
            if (settings.lastSuggestion.isNotEmpty() && settings.mode == SettingsStore.MODE_COACH) {
                showAnswer(settings.lastSuggestion)
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            rootView = null
            toast("EX panel hit a problem. It was saved to Settings > Crash Log.")
        }
    }

    fun updatePrefill(text: String?) {
        if (!text.isNullOrEmpty()) {
            etAsk?.setText(text)
            etAsk?.setSelection(text.length)
        }
    }

    fun dispose() {
        try {
            rootView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        rootView = null
    }

    private fun wire(view: View) {
        view.findViewById<ImageButton>(R.id.btnPanelCloseTop)
            .setOnClickListener { safe { callback.onClose() } }
        view.findViewById<Button>(R.id.btnPanelClose)
            .setOnClickListener { safe { callback.onClose() } }
        view.findViewById<Button>(R.id.btnPanelSend)
            .setOnClickListener { safe { sendAsk() } }
        view.findViewById<Button>(R.id.btnPanelLook)
            .setOnClickListener { safe { lookAtScreen() } }
        view.findViewById<Button>(R.id.btnPanelRewrite)
            .setOnClickListener { safe { rewriteClipboard() } }
        view.findViewById<Button>(R.id.btnPanelOpenChat)
            .setOnClickListener { safe { openChat() } }
        view.findViewById<EditText>(R.id.etPanelAsk).setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                safe { sendAsk() }
                true
            } else false
        }
    }

    private inline fun safe(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("That hit a problem inside EX. Details saved in Settings > Crash Log.")
        }
    }

    // ---- Ask EX ----

    private fun sendAsk() {
        val text = etAsk?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            toast("Type a question first.")
            return
        }
        etAsk?.setText("")
        showAnswer("EX is thinking…")
        ai.ask(text, currentScreenContext(), object : AiUi {
            override fun onAnswer(text: String) = showAnswer(text)

            override fun onAnswer(text: String, modelUsed: String?) {
                showAnswer(
                    if (modelUsed.isNullOrBlank()) text else "$text\n— via $modelUsed"
                )
            }

            override fun onToolCall(call: FunctionCall) {
                showAnswer(
                    "I can do that — open Chat and approve it there, so nothing runs by accident from the bubble."
                )
            }

            override fun onError(message: String) = showAnswer("Error: $message")
        })
    }

    private fun currentScreenContext(): ScreenContext {
        val service = com.excellence.assistant.accessibility.ExAccessibilityService.get()
        return ScreenContext(
            appPackage = service?.currentPackage,
            appLabel = service?.currentAppLabel(),
            screenText = service?.currentScreenText()?.take(4000),
            editableText = service?.currentEditableText(),
            screenshotBase64 = null
        )
    }

    // ---- Look at Screen (the ONLY place the panel may capture) ----

    private fun lookAtScreen() {
        showAnswer("Looking at your screen… (you tapped Look at Screen — nothing captures without that tap)")
        ScreenshotController.capture(context) { bitmap ->
            scope.launch {
                try {
                    if (bitmap == null) {
                        showAnswer(
                            "Couldn't capture the screen. If Accessibility is off, allow the " +
                                "screen-record prompt next. Or turn on Accessibility in EX " +
                                "Settings for instant screenshots (it's optional)."
                        )
                        return@launch
                    }
                    val base64 = Util.bitmapToBase64Jpeg(bitmap)
                    bitmap.recycle()
                    val appLabel = com.excellence.assistant.accessibility.ExAccessibilityService
                        .get()?.currentAppLabel() ?: "this screen"
                    val result = ai.simpleAsk(
                        systemExtra = "The user tapped 'Look at Screen' on purpose. Explain what is " +
                            "on screen like a friend beside them. If it is a design app, give layout, " +
                            "colour, font and spacing tips. If it is WhatsApp, suggest a reply. Brief.",
                        userText = "What is on my screen right now ($appLabel)? Give me the key points.",
                        imageBase64 = base64
                    )
                    showAnswer(
                        when {
                            result.error != null -> "Error: ${result.error}"
                            result.text.isNullOrBlank() -> "I looked, but got no answer back."
                            else -> {
                                val via = result.modelUsed
                                if (via.isNullOrBlank()) result.text else result.text + "\n— via $via"
                            }
                        }
                    )
                } catch (e: Exception) {
                    CrashLog.log(e)
                    showAnswer("Looking failed inside EX. Details saved in Settings > Crash Log.")
                }
            }
        }
    }

    // ---- Rewrite Clipboard ----

    private fun rewriteClipboard() {
        val text = clipboardText()
        if (text.isBlank()) {
            toast("Clipboard is empty — copy some text first, then tap Rewrite Clipboard.")
            return
        }
        showAnswer("Rewriting your clipboard text professionally…")
        scope.launch {
            try {
                val result = ai.simpleAsk(
                    systemExtra = "Rewrite the user's copied text professionally and clearly. " +
                        "Keep the meaning and the user's voice. Reply only with the rewritten text.",
                    userText = text.take(4000)
                )
                when {
                    result.error != null -> showAnswer("Error: ${result.error}")
                    result.text.isNullOrBlank() -> showAnswer("EX returned no rewrite.")
                    else -> {
                        setClipboardText(result.text.trim())
                        showAnswer(result.text.trim() + "\n\n— rewritten text copied to your clipboard")
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                showAnswer("Rewrite failed inside EX. Details saved in Settings > Crash Log.")
            }
        }
    }

    // ---- Open Chat ----

    private fun openChat() {
        val prefill = etAsk?.text?.toString()?.trim().orEmpty()
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MainActivity.EXTRA_TAB, "chat")
            if (prefill.isNotEmpty()) putExtra(MainActivity.EXTRA_OPEN_DRAFT, prefill)
        }
        context.startActivity(intent)
    }

    // ---- helpers ----

    private fun clipboardText(): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return ""
            if (clip.itemCount == 0) return ""
            clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
        } catch (e: Exception) {
            CrashLog.log(e)
            ""
        }
    }

    private fun setClipboardText(text: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("EX rewrite", text))
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun showAnswer(text: String) {
        try {
            tvAnswer?.text = text
            val sv = rootView?.findViewById<ScrollView>(R.id.svPanelAnswer) ?: return
            sv.post {
                try {
                    sv.fullScroll(View.FOCUS_DOWN)
                } catch (e: Exception) {
                    CrashLog.log(e)
                }
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun toast(message: String) {
        try {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }
}
