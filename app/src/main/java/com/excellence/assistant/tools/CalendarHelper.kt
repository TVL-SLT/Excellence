package com.excellence.assistant.tools

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.util.CrashLog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class CalEvent(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val location: String = "",
    val allDay: Boolean = false
)

data class ParsedCalendarAdd(
    val title: String,
    val startMillis: Long,
    val durationMinutes: Int
)

/**
 * Real phone calendar via CalendarContract (READ/WRITE_CALENDAR).
 * Adding always goes through the chat confirmation step first.
 */
object CalendarHelper {

    private val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val dayFmt = SimpleDateFormat("EEEE, d MMM", Locale.getDefault())

    fun hasRead(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun hasWrite(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun eventsBetween(context: Context, fromMillis: Long, toMillis: Long): List<CalEvent> {
        if (!hasRead(context)) return emptyList()
        val out = mutableListOf<CalEvent>()
        try {
            val uri: Uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(fromMillis.toString())
                .appendPath(toMillis.toString())
                .build()
            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.ALL_DAY
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    out.add(
                        CalEvent(
                            title = cursor.getString(0) ?: "Event",
                            startMillis = cursor.getLong(1),
                            endMillis = cursor.getLong(2),
                            location = cursor.getString(3) ?: "",
                            allDay = cursor.getInt(4) != 0
                        )
                    )
                }
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        return out.sortedBy { it.startMillis }
    }

    fun eventsForDayOffset(context: Context, dayOffset: Int): List<CalEvent> {
        val start = MemoryRepository.startOfDayPlus(dayOffset)
        val end = start + 24L * 60 * 60 * 1000
        return eventsBetween(context, start, end)
    }

    fun dayLabel(dayOffset: Int): String =
        dayFmt.format(java.util.Date(MemoryRepository.startOfDayPlus(dayOffset)))

    fun formatTime(millis: Long): String = timeFmt.format(java.util.Date(millis))

    fun formatStart(ev: CalEvent): String =
        if (ev.allDay) "All day" else formatTime(ev.startMillis)

    /** Human summary used by chat, Home status card and the Daily Plan skill. */
    fun daySummary(context: Context, dayOffset: Int): String {
        if (!hasRead(context)) {
            return "Calendar permission is off. Grant Calendar in Settings > Permissions, then ask me again."
        }
        val label = dayLabel(dayOffset)
        val events = eventsForDayOffset(context, dayOffset)
        if (events.isEmpty()) return "Nothing on your calendar for $label."
        val sb = StringBuilder("Your calendar for ").append(label).append(":\n")
        events.take(12).forEach { ev ->
            sb.append("• ").append(formatStart(ev)).append(" — ").append(ev.title)
            if (ev.location.isNotBlank()) sb.append(" (").append(ev.location).append(")")
            sb.append('\n')
        }
        if (events.size > 12) sb.append("…and ").append(events.size - 12).append(" more.")
        return sb.toString().trim()
    }

    fun todayCount(context: Context): Int =
        if (hasRead(context)) eventsForDayOffset(context, 0).size else -1

    fun firstTodayTitle(context: Context): String? =
        if (hasRead(context)) eventsForDayOffset(context, 0).firstOrNull()?.title else null

    fun addEvent(
        context: Context,
        title: String,
        startMillis: Long,
        durationMinutes: Int = 60
    ): Boolean {
        if (!hasWrite(context)) return false
        return try {
            val calendarId = firstCalendarId(context) ?: return false
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title.ifBlank { "Event" })
                put(CalendarContract.Events.DTSTART, startMillis)
                put(
                    CalendarContract.Events.DTEND,
                    startMillis + durationMinutes.coerceAtLeast(5) * 60_000L
                )
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(CalendarContract.Events.HAS_ALARM, 0)
            }
            val inserted = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            inserted != null
        } catch (e: Exception) {
            CrashLog.log(e)
            false
        }
    }

    private fun firstCalendarId(context: Context): Long? {
        try {
            val uri = CalendarContract.Calendars.CONTENT_URI
            val projection = arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.VISIBLE
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                var firstAny: Long? = null
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    if (firstAny == null) firstAny = id
                    if (cursor.getInt(1) != 0) return id
                }
                return firstAny
            }
        } catch (e: Exception) {
            CrashLog.log(e)
        }
        return null
    }

    // ---- "add client meeting tomorrow 2pm" parsing ----

    private val MONTHS = mapOf(
        "jan" to Calendar.JANUARY, "feb" to Calendar.FEBRUARY, "mar" to Calendar.MARCH,
        "apr" to Calendar.APRIL, "may" to Calendar.MAY, "jun" to Calendar.JUNE,
        "jul" to Calendar.JULY, "aug" to Calendar.AUGUST, "sep" to Calendar.SEPTEMBER,
        "sept" to Calendar.SEPTEMBER, "oct" to Calendar.OCTOBER, "nov" to Calendar.NOVEMBER,
        "dec" to Calendar.DECEMBER,
        "january" to Calendar.JANUARY, "february" to Calendar.FEBRUARY,
        "march" to Calendar.MARCH, "april" to Calendar.APRIL, "june" to Calendar.JUNE,
        "july" to Calendar.JULY, "august" to Calendar.AUGUST, "september" to Calendar.SEPTEMBER,
        "october" to Calendar.OCTOBER, "november" to Calendar.NOVEMBER, "december" to Calendar.DECEMBER
    )

    private val WEEKDAYS = mapOf(
        "sunday" to Calendar.SUNDAY, "monday" to Calendar.MONDAY, "tuesday" to Calendar.TUESDAY,
        "wednesday" to Calendar.WEDNESDAY, "thursday" to Calendar.THURSDAY,
        "friday" to Calendar.FRIDAY, "saturday" to Calendar.SATURDAY
    )

    private val TIME_REGEX = Regex(
        "(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm)?\\b",
        RegexOption.IGNORE_CASE
    )

    /**
     * Parses a calendar-add sentence. Supports today/tomorrow, weekday names,
     * "12 Jan" dates, "2pm", "2:30 pm", "14:00", noon, and "for 30 minutes".
     * Returns null when there is no usable time.
     */
    fun parseAddCommand(raw: String): ParsedCalendarAdd? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val lower = text.lowercase()

        var hour: Int
        var minute = 0
        var timeMatch: MatchResult? = null

        if (Regex("\\bnoon\\b").containsMatchIn(lower)) {
            hour = 12
        } else if (Regex("\\bmidnight\\b").containsMatchIn(lower)) {
            hour = 0
        } else {
            timeMatch = TIME_REGEX.find(text) ?: return null
            val g = timeMatch.groupValues
            var h = g[1].toIntOrNull() ?: return null
            minute = g[2].toIntOrNull() ?: 0
            if (minute > 59) minute = 0
            val amPm = g[3].lowercase()
            when (amPm) {
                "pm" -> if (h < 12) h += 12
                "am" -> if (h == 12) h = 0
                else -> {
                    // Bare "2" for a meeting almost always means 2pm in chat speak.
                    if (h in 1..7 && !lower.contains(':')) h += 12
                }
            }
            if (h !in 0..23) return null
            hour = h
        }

        // Duration: "for 30 minutes", "1 hour", "30 min"
        var durationMinutes = 60
        val durMatch = Regex("(\\d+)\\s*(minutes?|mins?|hours?|hrs?)\\b", RegexOption.IGNORE_CASE)
            .find(text)
        if (durMatch != null) {
            val n = durMatch.groupValues[1].toIntOrNull() ?: 60
            val unit = durMatch.groupValues[2].lowercase()
            durationMinutes = if (unit.startsWith("hour") || unit.startsWith("hr")) n * 60 else n
        }

        // Date resolution
        val base = Calendar.getInstance()
        base.set(Calendar.HOUR_OF_DAY, hour)
        base.set(Calendar.MINUTE, minute)
        base.set(Calendar.SECOND, 0)
        base.set(Calendar.MILLISECOND, 0)

        var dateResolved = false
        when {
            Regex("\\btomorrow\\b").containsMatchIn(lower) -> {
                base.add(Calendar.DAY_OF_YEAR, 1); dateResolved = true
            }
            Regex("\\bnext week\\b").containsMatchIn(lower) -> {
                base.add(Calendar.DAY_OF_YEAR, 7); dateResolved = true
            }
            Regex("\\btoday\\b").containsMatchIn(lower) -> {
                dateResolved = true
            }
        }
        if (!dateResolved) {
            val daysMatch = Regex("(\\d+)\\s*days?\\b").find(lower)
            val monthMatch = Regex(
                "\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(january|february|march|april|may|june|july|august|september|sept|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec)\\b"
            ).find(lower)
            val monthFirstMatch = Regex(
                "\\b(january|february|march|april|may|june|july|august|september|sept|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec)\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b"
            ).find(lower)
            when {
                daysMatch != null -> {
                    val n = daysMatch.groupValues[1].toIntOrNull() ?: 0
                    base.add(Calendar.DAY_OF_YEAR, n); dateResolved = true
                }
                monthMatch != null -> {
                    val day = monthMatch.groupValues[1].toIntOrNull()
                    val month = MONTHS[monthMatch.groupValues[2]]
                    if (day != null && month != null) {
                        base.set(Calendar.DAY_OF_MONTH, day)
                        base.set(Calendar.MONTH, month)
                        dateResolved = true
                    }
                }
                monthFirstMatch != null -> {
                    val month = MONTHS[monthFirstMatch.groupValues[1]]
                    val day = monthFirstMatch.groupValues[2].toIntOrNull()
                    if (day != null && month != null) {
                        base.set(Calendar.DAY_OF_MONTH, day)
                        base.set(Calendar.MONTH, month)
                        dateResolved = true
                    }
                }
            }
        }
        if (!dateResolved) {
            for ((name, calDay) in WEEKDAYS) {
                if (Regex("\\b$name\\b").containsMatchIn(lower)) {
                    val todayDow = base.get(Calendar.DAY_OF_WEEK)
                    var delta = (calDay - todayDow + 7) % 7
                    if (delta == 0) delta = 7
                    base.add(Calendar.DAY_OF_YEAR, delta)
                    dateResolved = true
                    break
                }
            }
        }

        // Title: strip the command scaffolding, keep the meaningful words.
        var title = text
        timeMatch?.let { title = title.replaceRange(it.range, " ") }
        title = title.replace(Regex("\\bnoon\\b|\\bmidnight\\b", RegexOption.IGNORE_CASE), " ")
        durMatch?.let { title = title.replaceRange(it.range, " ") }
        title = title.replace(Regex("\\bfor\\s*$", RegexOption.IGNORE_CASE), " ")
        title = title.replace(
            Regex(
                "\\b(today|tomorrow|next week)\\b",
                RegexOption.IGNORE_CASE
            ),
            " "
        )
        title = title.replace(Regex("(\\d+)\\s*days?\\b", RegexOption.IGNORE_CASE), " ")
        for (name in WEEKDAYS.keys) {
            title = title.replace(Regex("\\b$name\\b", RegexOption.IGNORE_CASE), " ")
        }
        title = title.replace(
            Regex(
                "\\b\\d{1,2}(?:st|nd|rd|th)?\\s+(january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec)\\b",
                RegexOption.IGNORE_CASE
            ),
            " "
        )
        title = title.replace(
            Regex(
                "\\b(january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec)\\s+\\d{1,2}(?:st|nd|rd|th)?\\b",
                RegexOption.IGNORE_CASE
            ),
            " "
        )
        title = title.replace(
            Regex("^\\s*(please\\s+)?(add|create|schedule|set|put)\\s+(an?\\s+)?", RegexOption.IGNORE_CASE),
            ""
        )
        title = title.replace(Regex("\\b(at|on)\\s*$", RegexOption.IGNORE_CASE), " ")
        title = title.replace(Regex("\\s+", RegexOption.MULTILINE), " ")
            .trim().trim('.', ',', '!', '?', '-', '—', ':')
        if (title.isBlank()) title = "Event"
        title = title.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

        return ParsedCalendarAdd(
            title = title,
            startMillis = base.timeInMillis,
            durationMinutes = durationMinutes.coerceIn(5, 24 * 60)
        )
    }
}
