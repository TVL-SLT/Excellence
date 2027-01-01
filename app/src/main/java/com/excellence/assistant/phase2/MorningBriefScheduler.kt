package com.excellence.assistant.phase2

import android.content.Context

/**
 * Phase 2 scaffold — NOT wired into Phase 1.
 * Automatic morning brief: schedule a daily time, gather tasks, memories and
 * the weather/calendar, and show a card without the user asking.
 */
object MorningBriefScheduler {

    // TODO(phase 2): schedule with AlarmManager (setExactAndAllowWhileIdle behind
    // Settings.canScheduleExactAlarms check) or WorkManager; add a notification
    // with actions Open / Snooze. Nothing here runs in Phase 1.

    fun schedule(context: Context, hourOfDay: Int, minute: Int) {
        // intentionally empty
    }

    fun cancel(context: Context) {
        // intentionally empty
    }
}
