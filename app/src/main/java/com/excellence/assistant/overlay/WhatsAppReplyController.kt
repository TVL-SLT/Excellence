package com.excellence.assistant.overlay

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.excellence.assistant.MainActivity
import com.excellence.assistant.R
import com.excellence.assistant.util.CrashLog

/**
 * Draft reply card for WhatsApp. Never sends by itself: only the Send tap
 * goes through the notification's RemoteInput.
 */
class WhatsAppReplyController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val sender: String,
    private val original: String,
    private val draft: String,
    private val action: Notification.Action?
) {

    private var rootView: View? = null

    fun show() {
        val view = LayoutInflater.from(context).inflate(R.layout.view_whatsapp_card, null)
        view.findViewById<TextView>(R.id.tvWpSender).text = sender
        view.findViewById<TextView>(R.id.tvWpOriginal).text = original
        view.findViewById<EditText>(R.id.etWpDraft).setText(draft)
        view.findViewById<Button>(R.id.btnWpSend).setOnClickListener { send() }
        view.findViewById<Button>(R.id.btnWpEdit).setOnClickListener { editInEx() }
        view.findViewById<Button>(R.id.btnWpDismiss).setOnClickListener { dismiss() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP }

        try {
            windowManager.addView(view, params)
            rootView = view
        } catch (e: Exception) {
            rootView = null
            Toast.makeText(context, "Cannot show the reply card.", Toast.LENGTH_SHORT).show()
        }
    }

    fun dispose() {
        try {
            rootView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
        }
        rootView = null
    }

    private fun send() {
        val text = rootView?.findViewById<EditText>(R.id.etWpDraft)
            ?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            Toast.makeText(context, "Draft is empty.", Toast.LENGTH_SHORT).show()
            return
        }
        val act = action
        val remoteInputs = act?.remoteInputs
        if (act == null || remoteInputs == null || remoteInputs.isEmpty()) {
            Toast.makeText(context, "Reply action unavailable.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent()
            val bundle = Bundle()
            remoteInputs.forEach { remoteInput ->
                bundle.putCharSequence(remoteInput.resultKey, text)
            }
            RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
            act.actionIntent.send(context, 0, intent)
            Toast.makeText(context, "Reply sent.", Toast.LENGTH_SHORT).show()
        } catch (e: PendingIntent.CanceledException) {
            Toast.makeText(context, "Could not send the reply.", Toast.LENGTH_SHORT).show()
        }
        dismiss()
    }

    private fun editInEx() {
        val text = rootView?.findViewById<EditText>(R.id.etWpDraft)?.text?.toString().orEmpty()
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_OPEN_DRAFT, text)
        context.startActivity(intent)
        dismiss()
    }

    private fun dismiss() = dispose()
}
