package com.excellence.assistant.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.excellence.assistant.R
import com.excellence.assistant.util.CrashLog

/**
 * The panel that shows what EX made of a screenshot (or screen read).
 * Scrollable text, Copy, Ask Follow-up, Close. Inflated through
 * [OverlayViews] so a service-context theme failure can never crash it —
 * see OverlayViews for the original ?attr/ crash story.
 */
class ResultPanelController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val callback: Callback
) {

    interface Callback {
        fun onClose()
        fun onAskFollowup()
    }

    private var rootView: View? = null

    private val tvText: TextView? get() = rootView?.findViewById(R.id.tvResultText)

    fun isShowing(): Boolean = rootView != null

    fun showLoading() {
        ensureShown()
        setText("EX is looking...")
    }

    fun setResult(text: String) {
        ensureShown()
        setText(text)
    }

    fun hide() {
        try {
            rootView?.let { windowManager.removeView(it) }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        rootView = null
    }

    private fun ensureShown() {
        if (rootView != null) return
        try {
            val view = OverlayViews.inflateResultPanel(context)
            wire(view)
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
            try {
                windowManager.addView(view, params)
                rootView = view
            } catch (e: Exception) {
                CrashLog.log(e)
                rootView = null
                toast("EX result panel couldn't open. Details in Settings > Crash Log.")
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            rootView = null
        }
    }

    private fun wire(view: View) {
        view.findViewById<Button>(R.id.btnResultCopy)
            .setOnClickListener { safe { copyResult() } }
        view.findViewById<Button>(R.id.btnResultFollowup)
            .setOnClickListener {
                safe {
                    hide()
                    callback.onAskFollowup()
                }
            }
        view.findViewById<Button>(R.id.btnResultClose)
            .setOnClickListener {
                safe {
                    hide()
                    callback.onClose()
                }
            }
    }

    private fun copyResult() {
        val text = tvText?.text?.toString().orEmpty()
        if (text.isBlank() || text == "EX is looking...") {
            toast("Nothing to copy yet — EX is still looking.")
            return
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("EX screen result", text))
        toast("Copied.")
    }

    private fun setText(text: String) {
        try {
            tvText?.text = text
            val sv = rootView?.findViewById<ScrollView>(R.id.svResultText) ?: return
            sv.scrollTo(0, 0)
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

    private fun toast(message: String) {
        try {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }
}
