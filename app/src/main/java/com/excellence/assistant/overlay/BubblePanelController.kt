package com.excellence.assistant.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The small panel that expands from the bubble tap — inside BubbleService.
 *
 * Crash-safety rules (this is the panel that used to crash the app):
 * - Inflation goes through [OverlayViews]: themed context + code-built
 *   fallback panel, full stack trace to CrashLog on any failure. The panel
 *   layout itself contains zero ?attr/ theme references.
 * - EVERY click handler is wrapped in try/catch and logs to CrashLog.
 * - addView is wrapped; if the overlay window can't be added we toast and stop.
 * - A bubble tap NEVER starts MediaProjection/screenshot and never reads the
 *   screen. Capture/read happen only when the user explicitly taps
 *   "Look at Screen" or "Read Text" in this panel.
 */
class BubblePanelController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val callback: Callback
) {

    interface Callback {
        fun onClose()
        /** Hide the bubble (panel hides itself) so EX isn't in the screenshot. */
        fun onHideForCapture()
        /** Bring the bubble back after a capture/read finished. */
        fun onRestoreAfterCapture()
    }

    private val settings = SettingsStore(context)
    private val ai = AiController(context)
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private var rootView: View? = null
    private var resultPanelRef: ResultPanelController? = null

    private val etAsk: EditText? get() = rootView?.findViewById(R.id.etPanelAsk)
    private val tvAnswer: TextView? get() = rootView?.findViewById(R.id.tvPanelAnswer)

    private fun resultPanel(): ResultPanelController {
        return resultPanelRef ?: ResultPanelController(
            context, windowManager,
            object : ResultPanelController.Callback {
                override fun onClose() {}
                override fun onAskFollowup() {
                    // Back to the ask panel, prefilled about the result.
                    show("About that screen result: ")
                }
            }
        ).also { resultPanelRef = it }
    }

    fun isShowing(): Boolean = rootView != null

    fun show(prefill: String?) {
        if (rootView != null) {
            updatePrefill(prefill)
            return
        }
        try {
            // Themed inflation with automatic code-built fallback — see OverlayViews.
            val view = OverlayViews.inflatePanel(context)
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
            updateA11yButton()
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
        view.findViewById<Button>(R.id.btnPanelCloseTop)
            .setOnClickListener { safe { callback.onClose() } }
        view.findViewById<Button>(R.id.btnPanelClose)
            .setOnClickListener { safe { callback.onClose() } }
        view.findViewById<Button>(R.id.btnPanelSend)
            .setOnClickListener { safe { sendAsk() } }
        view.findViewById<Button>(R.id.btnPanelLook)
            .setOnClickListener { safe { lookAtScreen() } }
        view.findViewById<Button>(R.id.btnPanelRead)
            .setOnClickListener { safe { readText() } }
        view.findViewById<Button>(R.id.btnPanelA11y)
            .setOnClickListener { safe { openAccessibilitySettings() } }
        view.findViewById<Button>(R.id.btnPanelOpenChat)
            .setOnClickListener { safe { openChat() } }
        view.findViewById<EditText>(R.id.etPanelAsk).setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                safe { sendAsk() }
                true
            } else false
        }
    }

    private fun updateA11yButton() {
        try {
            val btn = rootView?.findViewById<Button>(R.id.btnPanelA11y) ?: return
            btn.visibility =
                if (Util.isAccessibilityEnabled(context)) View.GONE else View.VISIBLE
        } catch (e: Exception) {
            CrashLog.log(e)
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
        // Hide bubble + panel FIRST (350ms settle) so EX isn't in the shot,
        // then a fresh system consent prompt, one frame, bubble restored,
        // answer in the scrollable result panel.
        callback.onHideForCapture()
        dispose()
        scope.launch {
            delay(350)
            ScreenshotController.capture(context) { bitmap ->
                scope.launch {
                    try {
                        callback.onRestoreAfterCapture()
                        val panel = resultPanel()
                        panel.showLoading()
                        if (bitmap == null) {
                            panel.setResult(
                                "Screen capture didn't go through — it was cancelled, the " +
                                    "one-time permission had expired, or Android stopped it. " +
                                    "Tap Look at Screen again and tap Start now on the prompt."
                            )
                            return@launch
                        }
                        // Service already capped width at 1024px; JPEG quality 80.
                        val base64 = Util.bitmapToBase64Jpeg(bitmap)
                        bitmap.recycle()
                        val appLabel = com.excellence.assistant.accessibility.ExAccessibilityService
                            .get()?.currentAppLabel() ?: "this screen"
                        val result = ai.simpleAsk(
                            systemExtra = "Look at this screenshot carefully and first decide what " +
                                "kind of screen it is. If it is a design, poster or flyer: score the " +
                                "layout, colours, typography, spacing and visual hierarchy out of 10 " +
                                "each, say specifically what is working and what is not, and give " +
                                "exactly 3 concrete fixes to apply. If it is a chat conversation: " +
                                "briefly summarise what is being said and suggest a good reply the " +
                                "user could send. Otherwise: explain what is on the screen in plain " +
                                "words and suggest a sensible next step. Be clear and practical.",
                            userText = "What is on my screen right now ($appLabel)?",
                            imageBase64 = base64
                        )
                        panel.setResult(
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
                        try {
                            resultPanel().setResult(
                                "Looking failed inside EX. Details saved in Settings > Crash Log."
                            )
                        } catch (e2: Exception) {
                            CrashLog.log(e2)
                        }
                    }
                }
            }
        }
    }

    // ---- Read Text (Accessibility only; screenshots never need it) ----

    private fun readText() {
        val service = com.excellence.assistant.accessibility.ExAccessibilityService.get()
        if (service == null || !Util.isAccessibilityEnabled(context)) {
            showAnswer(
                "Read Text needs Accessibility turned on — that is what lets EX read the " +
                    "words on the screen you're looking at. It does not record your screen. " +
                    "Tap the button below to turn it on, then come back and tap Read Text. " +
                    "(Look at Screen works without it.)"
            )
            rootView?.findViewById<Button>(R.id.btnPanelA11y)?.visibility = View.VISIBLE
            return
        }
        // Hide our own windows first so the reader sees the app underneath,
        // read it, then bring the panel back with EX's summary.
        callback.onHideForCapture()
        dispose()
        scope.launch {
            delay(300)
            val text = try {
                service.currentScreenText()?.trim().orEmpty()
            } catch (e: Exception) {
                CrashLog.log(e)
                ""
            }
            callback.onRestoreAfterCapture()
            show(null)
            if (text.isBlank()) {
                showAnswer(
                    "I couldn't read any text on that screen — it may be mostly images/video, " +
                        "or a banking/OTP screen EX deliberately never reads. Try Look at Screen " +
                        "instead; that works without Accessibility."
                )
                return@launch
            }
            showAnswer("Got the screen text — asking EX to make sense of it…")
            try {
                val result = ai.simpleAsk(
                    systemExtra = "The user tapped 'Read Text'. Below is the visible text extracted " +
                        "from their current screen. Summarise it briefly in plain words, rewrite " +
                        "anything garbled into clean sentences, and if it looks like a message " +
                        "waiting for a reply, suggest a reply they could send. Be practical.",
                    userText = text.take(6000),
                    preferredModel = SettingsStore.DEFAULT_MODEL
                )
                showAnswer(
                    when {
                        result.error != null -> "Error: ${result.error}"
                        result.text.isNullOrBlank() -> "EX returned no summary."
                        else -> {
                            val via = result.modelUsed
                            if (via.isNullOrBlank()) result.text else result.text + "\n— via $via"
                        }
                    }
                )
            } catch (e: Exception) {
                CrashLog.log(e)
                showAnswer("Read Text failed inside EX. Details saved in Settings > Crash Log.")
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("Couldn't open Accessibility Settings on this phone. Open Android Settings > Accessibility manually.")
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

    private fun showAnswer(text: String) {
        try {
            if (rootView == null) {
                // Panel was disposed (e.g. mid-capture restore race) — bring it back.
                show(null)
            }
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
