package com.excellence.assistant.accessibility

/**
 * Detects stuck signals locally, without any AI call:
 *  - typing pause (20s) in an editable field
 *  - delete-and-retype repeatedly
 *  - same screen for 3 minutes with little change
 *  - rapid app switching
 */
class StuckDetector {

    private var lastTextChangeAt = 0L
    private var lastEditableText = ""
    private var shrinkCount = 0
    private var screenStableSince = System.currentTimeMillis()
    private var lastScreenHash = 0
    private var lastInteractionAt = System.currentTimeMillis()
    private val switchTimes = ArrayDeque<Long>()
    private var lastSignalAt = 0L
    private var stableSignaled = false

    fun noteInteraction(now: Long) {
        lastInteractionAt = now
    }

    fun noteScreenHash(hash: Int, now: Long): String? {
        if (hash == lastScreenHash && hash != 0) {
            if (!stableSignaled && now - screenStableSince > STABLE_MS && now - lastInteractionAt > STABLE_MS) {
                stableSignaled = true
                return signal("You have been on the same screen for a while. Want EX to explain it, or help you move forward?")
            }
        } else {
            lastScreenHash = hash
            screenStableSince = now
            stableSignaled = false
        }
        return null
    }

    fun noteTextChanged(newText: String, now: Long): String? {
        lastTextChangeAt = now
        if (newText.length < lastEditableText.length) shrinkCount++ else shrinkCount = 0
        lastEditableText = newText
        if (shrinkCount >= 3) {
            shrinkCount = 0
            return signal("You keep deleting and retyping. Want EX to suggest a cleaner message?")
        }
        return null
    }

    fun noteTypingPaused(now: Long): String? {
        if (lastEditableText.length >= 3 && now - lastTextChangeAt >= TYPING_PAUSE_MS) {
            return signal("Still thinking about that message? EX can help you write it.")
        }
        return null
    }

    fun noteAppSwitch(now: Long): String? {
        switchTimes.addLast(now)
        while (switchTimes.isNotEmpty() && now - switchTimes.first() > SWITCH_WINDOW_MS) {
            switchTimes.removeFirst()
        }
        if (switchTimes.size >= SWITCH_COUNT) {
            switchTimes.clear()
            return signal("You are jumping between apps. Want EX to focus on one thing with you?")
        }
        return null
    }

    private fun signal(text: String): String? {
        val now = System.currentTimeMillis()
        if (now - lastSignalAt < COOLDOWN_MS) return null
        lastSignalAt = now
        return text
    }

    companion object {
        const val TYPING_PAUSE_MS = 20_000L
        const val STABLE_MS = 180_000L
        const val SWITCH_WINDOW_MS = 20_000L
        const val SWITCH_COUNT = 6
        const val COOLDOWN_MS = 60_000L
    }
}
