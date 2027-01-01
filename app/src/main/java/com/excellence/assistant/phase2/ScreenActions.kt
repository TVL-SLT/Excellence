package com.excellence.assistant.phase2

import android.graphics.PointF

/**
 * Phase 2 scaffold — NOT wired into Phase 1.
 * Performing taps/swipes/typing on the user's behalf, always behind an
 * explicit approval step in the EX card.
 *
 * The accessibility service already declares canPerformGestures="true",
 * so the transport exists; only the approval UI and gesture dispatch are
 * still to be built.
 */
interface ScreenActionPerformer {
    fun tap(point: PointF): Boolean
    fun swipe(from: PointF, to: PointF, durationMs: Long): Boolean
    fun type(text: String): Boolean
    fun back(): Boolean
}

class ApprovedScreenActionPerformer : ScreenActionPerformer {

    // TODO(phase 2): dispatch gestures through ExAccessibilityService.dispatchGesture,
    // after the user taps Approve in the EX card. Never run without approval.

    override fun tap(point: PointF): Boolean = false
    override fun swipe(from: PointF, to: PointF, durationMs: Long): Boolean = false
    override fun type(text: String): Boolean = false
    override fun back(): Boolean = false
}
