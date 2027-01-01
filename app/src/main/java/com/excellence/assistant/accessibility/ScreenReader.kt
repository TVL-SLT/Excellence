package com.excellence.assistant.accessibility

import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.excellence.assistant.safety.SafetyFilter

/**
 * Reads the visible text of a window. Password fields, OTP/PIN fields and
 * anything on the safety blocklist are never collected.
 */
class ScreenReader {

    fun collect(root: AccessibilityNodeInfo?): String {
        if (root == null) return ""
        val sb = StringBuilder()
        traverse(root, sb, 0)
        return sb.toString().take(MAX_LEN)
    }

    private fun traverse(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (node == null || depth > MAX_DEPTH) return
        try {
            if (node.isPassword) return
            val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
            if (node.isEditable && SafetyFilter.isSensitiveField(hint)) return
            val text = node.text?.toString()
            if (!text.isNullOrBlank() && !SafetyFilter.isSensitiveField(text)) {
                sb.append(text).append('\n')
            }
            val desc = node.contentDescription?.toString()
            if (!desc.isNullOrBlank() && !SafetyFilter.isSensitiveField(desc)) {
                sb.append(desc).append('\n')
            }
            if (!hint.isNullOrBlank() && !SafetyFilter.isSensitiveField(hint)) {
                sb.append(hint).append('\n')
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChild(i), sb, depth + 1)
            }
        } catch (e: Exception) {
            // Node can go stale mid-traversal; skip the rest of this branch.
        }
    }

    fun findFocusedEditable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        return try {
            if (root.isFocused && root.isEditable && !root.isPassword) {
                val hint = if (Build.VERSION.SDK_INT >= 26) root.hintText?.toString() else null
                if (!SafetyFilter.isSensitiveField(hint)) root else null
            } else {
                var found: AccessibilityNodeInfo? = null
                for (i in 0 until root.childCount) {
                    found = findFocusedEditable(root.getChild(i))
                    if (found != null) break
                }
                found
            }
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        private const val MAX_LEN = 6000
        private const val MAX_DEPTH = 40
    }
}
