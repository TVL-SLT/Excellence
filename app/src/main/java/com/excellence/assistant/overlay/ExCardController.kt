package com.excellence.assistant.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.ai.AiUi
import com.excellence.assistant.ai.FunctionCall
import com.excellence.assistant.ai.ScreenContext
import com.excellence.assistant.capture.ScreenshotController
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.settings.SettingsStore
import com.excellence.assistant.util.CrashLog
import com.excellence.assistant.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * The floating EX card: text/voice input, screenshot, quick actions, answers,
 * and the approval step for every tool.
 */
class ExCardController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val callback: Callback
) : AiUi {

    interface Callback {
        fun onClose()
    }

    private val settings = SettingsStore(context)
    private val ai = AiController(context)
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private var rootView: View? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var pendingCall: FunctionCall? = null

    private val tvAnswer: TextView? get() = rootView?.findViewById(R.id.tvAnswer)
    private val etInput: EditText? get() = rootView?.findViewById(R.id.etInput)
    private val llConfirm: LinearLayout? get() = rootView?.findViewById(R.id.llConfirm)
    private val tvConfirmText: TextView? get() = rootView?.findViewById(R.id.tvConfirmText)

    fun show(prefill: String?) {
        if (rootView != null) {
            updatePrefill(prefill)
            return
        }
        val view = LayoutInflater.from(context).inflate(R.layout.view_ex_card, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        wire(view)
        try {
            windowManager.addView(view, params)
            rootView = view
            if (!prefill.isNullOrEmpty()) etInput?.setText(prefill)
            if (settings.lastSuggestion.isNotEmpty() && settings.mode == SettingsStore.MODE_COACH) {
                tvAnswer?.text = settings.lastSuggestion
            }
        } catch (e: Exception) {
            rootView = null
            Toast.makeText(context, "Cannot show EX card: overlay permission missing.", Toast.LENGTH_SHORT).show()
        }
    }

    fun updatePrefill(text: String?) {
        if (!text.isNullOrEmpty()) etInput?.setText(text)
    }

    fun dispose() {
        try {
            rootView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
        }
        rootView = null
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    private fun wire(view: View) {
        view.findViewById<ImageButton>(R.id.btnCloseCard).setOnClickListener { callback.onClose() }
        view.findViewById<ImageButton>(R.id.btnSend).setOnClickListener { send() }
        view.findViewById<ImageButton>(R.id.btnMic).setOnClickListener { startVoice() }
        view.findViewById<ImageButton>(R.id.btnCamera).setOnClickListener {
            captureThenAsk("What is on my screen right now? Give me the key points.")
        }
        view.findViewById<Button>(R.id.btnExplain).setOnClickListener {
            captureThenAsk("Explain this screen to me like a wise friend. What is it for, and what should I do next?")
        }
        view.findViewById<Button>(R.id.btnSummarize).setOnClickListener {
            captureThenAsk("Summarize what is on this screen in a few short sentences.")
        }
        view.findViewById<Button>(R.id.btnCritique).setOnClickListener {
            captureThenAsk(
                "Act as a senior designer. Critique the hierarchy, spacing, contrast, typography " +
                    "and alignment of this screen. Be specific and brief."
            )
        }
        view.findViewById<Button>(R.id.btnImprove).setOnClickListener {
            val text = currentInputOrAnswer()
            if (text.isEmpty()) {
                toast("Type or generate a message first.")
                return@setOnClickListener
            }
            ask("Improve this message for me. Keep my voice, protect my price and professionalism:\n$text")
        }
        view.findViewById<Button>(R.id.btnNote).setOnClickListener { noteThis() }
        view.findViewById<Button>(R.id.btnRemind).setOnClickListener { remindMe() }
        view.findViewById<Button>(R.id.btnApprove).setOnClickListener { approveTool() }
        view.findViewById<Button>(R.id.btnCancel).setOnClickListener { hideConfirm() }
    }

    // ---- input ----

    private fun inputText(): String = etInput?.text?.toString()?.trim() ?: ""
    private fun answerText(): String = tvAnswer?.text?.toString()?.trim() ?: ""
    private fun currentInputOrAnswer(): String = inputText().ifEmpty { answerText() }

    private fun send() {
        val text = inputText()
        if (text.isEmpty()) {
            toast("Type something first.")
            return
        }
        etInput?.setText("")
        hideConfirm()
        ask(text)
    }

    private fun ask(text: String) {
        if (maybeRemember(text)) return
        if (asksAboutScreen(text)) {
            captureThenAsk(text)
        } else {
            showAnswer("Thinking…")
            ai.ask(text, currentScreenContext(), this)
        }
    }

    private fun asksAboutScreen(text: String): Boolean =
        SCREEN_ASK.containsMatchIn(text.lowercase())

    private val SCREEN_ASK = Regex(
        "screen|this page|this app|this screen|what am i looking|what's on|whats on|here\\b|current app"
    )

    private val rememberRegex =
        Regex("^(please\\s+)?remember(\\s+that)?[:\\s]+(.+)$", RegexOption.IGNORE_CASE)

    private fun maybeRemember(text: String): Boolean {
        val match = rememberRegex.find(text) ?: return false
        val memory = match.groupValues[3].trim()
        if (memory.isEmpty()) return false
        scope.launch {
            MemoryRepository(ExDatabase.get(context)).addMemory(memory)
            showAnswer("Remembered: $memory")
        }
        return true
    }

    // ---- screen capture + vision ----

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

    private fun captureThenAsk(prompt: String) {
        val service = com.excellence.assistant.accessibility.ExAccessibilityService.get()
        if (service == null) {
            showAnswer("Accessibility is off. Grant it in Settings, then try again.")
            return
        }
        val screenText = service.currentScreenText()
        if (screenText == null) {
            showAnswer("I cannot read this screen (banking/password screen, or accessibility off).")
            return
        }
        showAnswer("Capturing screen…")
        ScreenshotController.capture(context) { bitmap ->
            if (bitmap == null) {
                showAnswer("Couldn't capture the screen. On Android 9, allow the screen-record prompt.")
                return@capture
            }
            val base64 = Util.bitmapToBase64Jpeg(bitmap)
            bitmap.recycle()
            val ctx = ScreenContext(
                appPackage = service.currentPackage,
                appLabel = service.currentAppLabel(),
                screenText = screenText,
                editableText = service.currentEditableText(),
                screenshotBase64 = base64
            )
            showAnswer("Thinking…")
            ai.ask(prompt, ctx, this)
        }
    }

    // ---- quick actions ----

    private fun noteThis() {
        val text = currentInputOrAnswer().trim()
        if (text.isEmpty()) {
            toast("Nothing to note yet.")
            return
        }
        scope.launch {
            MemoryRepository(ExDatabase.get(context)).addNote(text.take(60), text)
            toast("Noted.")
            showAnswer("Noted: ${text.take(80)}")
        }
    }

    private fun remindMe() {
        val text = currentInputOrAnswer().trim()
        if (text.isEmpty()) {
            toast("Nothing to remind you about yet.")
            return
        }
        scope.launch {
            MemoryRepository(ExDatabase.get(context)).addTask(text.take(80), null)
            toast("Task created.")
            showAnswer("Kept as a task: ${text.take(80)}")
        }
    }

    // ---- AiUi ----

    override fun onAnswer(text: String) = showAnswer(text)

    override fun onToolCall(call: FunctionCall) {
        pendingCall = call
        tvConfirmText?.text = describeCall(call)
        llConfirm?.visibility = View.VISIBLE
        tvAnswer?.text = "EX wants to use a tool. Approve?"
    }

    override fun onError(message: String) = showAnswer("Error: $message")

    private fun describeCall(call: FunctionCall): String {
        val args = call.args.keys().asSequence()
            .joinToString(", ") { key -> "$key=${call.args.optString(key)}" }
        return "${call.name}($args)"
    }

    private fun approveTool() {
        val call = pendingCall ?: return
        hideConfirm()
        showAnswer("Running ${call.name}…")
        ai.executeApproved(call, this)
    }

    private fun hideConfirm() {
        llConfirm?.visibility = View.GONE
        pendingCall = null
    }

    private fun showAnswer(text: String) {
        tvAnswer?.text = text
        val sv = rootView?.findViewById<ScrollView>(R.id.svAnswer) ?: return
        sv.post { sv.fullScroll(View.FOCUS_DOWN) }
    }

    // ---- voice ----

    @SuppressLint("MissingPermission")
    private fun startVoice() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            toast("Grant microphone access in the Excellence app first.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            toast("Voice input is not available on this phone.")
            return
        }
        try {
            startVoiceInternal()
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("Voice input failed on this phone.")
        }
    }

    private fun startVoiceInternal() {
        speechRecognizer?.destroy()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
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
                if (!text.isNullOrBlank()) etInput?.setText(text)
            }

            override fun onError(error: Int) {
                toast(voiceErrorText(error))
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
    }

    private fun voiceErrorText(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech heard."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission missing."
        else -> "Voice error $error"
    }

    private fun toast(message: String) =
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
