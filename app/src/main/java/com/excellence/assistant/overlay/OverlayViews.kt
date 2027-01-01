package com.excellence.assistant.overlay

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.excellence.assistant.R
import com.excellence.assistant.util.CrashLog

/**
 * Inflation for every overlay window (bubble, bubble panel, result panel,
 * WhatsApp card).
 *
 * Why this exists: the old crash. `?attr/selectableItemBackgroundBorderless`
 * in view_bubble_panel.xml was inflated with LayoutInflater.from(service),
 * and a Service's context carries NO app theme — attribute resolution blew
 * up with a Resources.NotFoundException the moment the bubble was tapped.
 *
 * Two layers of defence now:
 * 1. Overlay layouts use only concrete drawables/colors (no ?attr/ at all).
 * 2. Inflation goes through a ContextThemeWrapper with Theme.Excellence, and
 *    ANY inflation failure logs the full stack trace to CrashLog and falls
 *    back to a panel built purely in code (plain views, concrete colors).
 *    A bubble tap can therefore never crash the app.
 */
object OverlayViews {

    private fun themedInflater(context: Context): LayoutInflater {
        val themed = android.view.ContextThemeWrapper(context, R.style.Theme_Excellence)
        return LayoutInflater.from(themed)
    }

    /** Themed inflate that lets the caller handle failures. */
    fun inflateThemed(context: Context, layoutId: Int): View =
        themedInflater(context).inflate(layoutId, null)

    // ---------- Bubble ----------

    fun inflateBubble(context: Context): TextView {
        return try {
            inflateThemed(context, R.layout.view_bubble) as TextView
        } catch (e: Exception) {
            CrashLog.log(e)
            buildFallbackBubble(context)
        }
    }

    private fun buildFallbackBubble(context: Context): TextView {
        val tv = TextView(context)
        tv.text = "EX"
        tv.setTextColor(ContextCompat.getColor(context, R.color.text))
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        tv.setTypeface(tv.typeface, android.graphics.Typeface.BOLD)
        tv.background = ContextCompat.getDrawable(context, R.drawable.bg_bubble)
        val padH = dp(context, 16)
        val padV = dp(context, 10)
        tv.setPadding(padH, padV, padH, padV)
        tv.gravity = android.view.Gravity.CENTER
        return tv
    }

    // ---------- Bubble panel ----------

    fun inflatePanel(context: Context): View {
        return try {
            inflateThemed(context, R.layout.view_bubble_panel)
        } catch (e: Exception) {
            // Full stack trace lands in Settings > Crash Log; user still gets a working panel.
            CrashLog.log(e)
            buildFallbackPanel(context)
        }
    }

    /** Code-built panel with the SAME view ids as view_bubble_panel.xml, so
     *  BubblePanelController wiring works unchanged on the fallback path. */
    fun buildFallbackPanel(context: Context): View {
        val textColor = ContextCompat.getColor(context, R.color.text)
        val mutedColor = ContextCompat.getColor(context, R.color.text_muted)
        val onAccent = ContextCompat.getColor(context, R.color.on_accent)
        val cardBg = ContextCompat.getDrawable(context, R.drawable.bg_card)
        val inputBg = ContextCompat.getDrawable(context, R.drawable.bg_input)
        val answerBg = ContextCompat.getDrawable(context, R.drawable.bg_answer)
        val accentBg = ContextCompat.getDrawable(context, R.drawable.bg_btn_accent)
        val secondaryBg = ContextCompat.getDrawable(context, R.drawable.bg_btn_secondary)

        fun button(label: String, accent: Boolean, id: Int): Button {
            val b = Button(context)
            b.id = id
            b.text = label
            b.isAllCaps = false
            b.minimumWidth = 0
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            b.background = if (accent) accentBg else secondaryBg
            b.setTextColor(if (accent) onAccent else textColor)
            if (accent) b.setTypeface(b.typeface, android.graphics.Typeface.BOLD)
            return b
        }

        val root = LinearLayout(context).apply {
            id = R.id.panelRoot
            orientation = LinearLayout.VERTICAL
            background = cardBg
            val p = dp(context, 14)
            setPadding(p, p, p, p)
        }

        // Title row
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "EX · Excellence"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeTop = button("Close", accent = false, id = R.id.btnPanelCloseTop)
        titleRow.addView(title)
        titleRow.addView(closeTop)
        root.addView(titleRow)

        // Ask box
        val et = EditText(context).apply {
            id = R.id.etPanelAsk
            hint = "Ask EX anything…"
            background = inputBg
            setTextColor(textColor)
            setHintTextColor(mutedColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 8) }
        }
        root.addView(et)

        // Ask / Look / Read row
        fun weighted(b: Button, marginStart: Int = 0, marginEnd: Int = 0): Button {
            b.layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply {
                this.marginStart = dp(context, marginStart)
                this.marginEnd = dp(context, marginEnd)
            }
            return b
        }

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 8) }
        }
        actionRow.addView(weighted(button("Ask EX", true, R.id.btnPanelSend), marginEnd = 4))
        actionRow.addView(weighted(button("Look at Screen", false, R.id.btnPanelLook), marginStart = 4, marginEnd = 4))
        actionRow.addView(weighted(button("Read Text", false, R.id.btnPanelRead), marginStart = 4))
        root.addView(actionRow)

        // Accessibility (Read Text) helper button — hidden unless a11y is off
        val a11yBtn = button("Turn On Accessibility (for Read Text)", false, R.id.btnPanelA11y).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 8) }
        }
        root.addView(a11yBtn)

        // Open Chat / Close row
        val navRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 6) }
        }
        navRow.addView(weighted(button("Open Chat", false, R.id.btnPanelOpenChat), marginEnd = 4))
        navRow.addView(weighted(button("Close", false, R.id.btnPanelClose), marginStart = 4))
        root.addView(navRow)

        // Answer area
        val tv = TextView(context).apply {
            id = R.id.tvPanelAnswer
            text = "Hi! Ask me something, tap Look at Screen and I'll explain what's in front of you, or Read Text to hear what's written on it."
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextIsSelectable(true)
            setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10))
        }
        val sv = ScrollView(context).apply {
            id = R.id.svPanelAnswer
            background = answerBg
            isFillViewport = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 170)
            ).apply { topMargin = dp(context, 10) }
            addView(tv)
        }
        root.addView(sv)

        return root
    }

    // ---------- Result panel ----------

    fun inflateResultPanel(context: Context): View {
        return try {
            inflateThemed(context, R.layout.view_result_panel)
        } catch (e: Exception) {
            CrashLog.log(e)
            buildFallbackResultPanel(context)
        }
    }

    fun buildFallbackResultPanel(context: Context): View {
        val textColor = ContextCompat.getColor(context, R.color.text)
        val onAccent = ContextCompat.getColor(context, R.color.on_accent)
        val cardBg = ContextCompat.getDrawable(context, R.drawable.bg_card)
        val answerBg = ContextCompat.getDrawable(context, R.drawable.bg_answer)
        val accentBg = ContextCompat.getDrawable(context, R.drawable.bg_btn_accent)
        val secondaryBg = ContextCompat.getDrawable(context, R.drawable.bg_btn_secondary)

        fun button(label: String, accent: Boolean, id: Int): Button {
            val b = Button(context)
            b.id = id
            b.text = label
            b.isAllCaps = false
            b.minimumWidth = 0
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            b.background = if (accent) accentBg else secondaryBg
            b.setTextColor(if (accent) onAccent else textColor)
            if (accent) b.setTypeface(b.typeface, android.graphics.Typeface.BOLD)
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            return b
        }

        val root = LinearLayout(context).apply {
            id = R.id.resultRoot
            orientation = LinearLayout.VERTICAL
            background = cardBg
            val p = dp(context, 14)
            setPadding(p, p, p, p)
        }
        val title = TextView(context).apply {
            text = "EX · Screen result"
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        root.addView(title)

        val tv = TextView(context).apply {
            id = R.id.tvResultText
            text = "EX is looking..."
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextIsSelectable(true)
            setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10))
        }
        val sv = ScrollView(context).apply {
            id = R.id.svResultText
            background = answerBg
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 280)
            ).apply { topMargin = dp(context, 10) }
            addView(tv)
        }
        root.addView(sv)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 10) }
        }
        row.addView(button("Copy", false, R.id.btnResultCopy))
        row.addView(button("Ask Follow-up", true, R.id.btnResultFollowup))
        row.addView(button("Close", false, R.id.btnResultClose))
        root.addView(row)

        return root
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
