package com.excellence.assistant.phase2

/**
 * Phase 2 scaffold — NOT wired into Phase 1.
 * Google Calendar and Gmail access, behind the same approval pattern as tools.
 */

data class CalendarEvent(
    val id: String,
    val title: String,
    val startMillis: Long,
    val endMillis: Long
)

interface CalendarGateway {
    suspend fun listUpcoming(limit: Int): List<CalendarEvent>
    suspend fun createEvent(title: String, startMillis: Long, durationMinutes: Int): Boolean
}

class StubCalendarGateway : CalendarGateway {
    // TODO(phase 2): add Google Accounts + Calendar API (or CalendarProvider) integration.
    override suspend fun listUpcoming(limit: Int): List<CalendarEvent> = emptyList()
    override suspend fun createEvent(title: String, startMillis: Long, durationMinutes: Int) = false
}

data class GmailMessage(
    val id: String,
    val from: String,
    val subject: String,
    val snippet: String
)

interface GmailGateway {
    suspend fun listUnread(limit: Int): List<GmailMessage>
    suspend fun send(to: String, subject: String, body: String): Boolean
}

class StubGmailGateway : GmailGateway {
    // TODO(phase 2): add Gmail API integration with approval before every send.
    override suspend fun listUnread(limit: Int): List<GmailMessage> = emptyList()
    override suspend fun send(to: String, subject: String, body: String) = false
}
