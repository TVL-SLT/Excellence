package com.excellence.assistant.tools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import com.excellence.assistant.util.CrashLog
import java.net.URLEncoder

data class InstalledApp(val label: String, val pkg: String)

data class ContactHit(val name: String, val number: String)

/**
 * Opens real installed apps by spoken/chat name ("open WhatsApp", "open Canva").
 * Matches by label, then by known package aliases, and otherwise suggests the
 * closest installed app instead of pretending it opened something.
 */
object AppLauncher {

    private val ALIASES: Map<String, List<String>> = mapOf(
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "whatsapp business" to listOf("com.whatsapp.w4b"),
        "canva" to listOf("com.canva.editor"),
        "calculator" to listOf(
            "com.google.android.calculator", "com.android.calculator2",
            "com.sec.android.app.popupcalculator", "com.oneplus.calculator",
            "com.miui.calculator", "com.huawei.calculator"
        ),
        "calc" to listOf(
            "com.google.android.calculator", "com.android.calculator2",
            "com.sec.android.app.popupcalculator", "com.oneplus.calculator",
            "com.miui.calculator"
        ),
        "calendar" to listOf(
            "com.google.android.calendar", "com.android.calendar",
            "com.samsung.android.calendar", "com.huawei.calendar"
        ),
        "gallery" to listOf(
            "com.google.android.apps.photos", "com.android.gallery3d",
            "com.samsung.android.gallery", "com.miui.gallery",
            "com.huawei.photos", "org.lineageos.etar"
        ),
        "photos" to listOf(
            "com.google.android.apps.photos", "com.android.gallery3d",
            "com.samsung.android.gallery", "com.miui.gallery"
        ),
        "chrome" to listOf("com.android.chrome"),
        "clock" to listOf(
            "com.google.android.deskclock", "com.android.deskclock",
            "com.sec.android.app.clockpackage"
        ),
        "phone" to listOf(
            "com.google.android.dialer", "com.android.dialer",
            "com.samsung.android.dialer", "com.huawei.phone"
        ),
        "dialer" to listOf(
            "com.google.android.dialer", "com.android.dialer",
            "com.samsung.android.dialer"
        ),
        "contacts" to listOf(
            "com.google.android.contacts", "com.android.contacts",
            "com.samsung.android.app.contacts"
        ),
        "camera" to listOf(
            "com.android.camera2", "com.google.android.GoogleCamera",
            "com.sec.android.app.camera", "com.miui.camera"
        ),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "youtube" to listOf("com.google.android.youtube"),
        "instagram" to listOf("com.instagram.android"),
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "telegram" to listOf("org.telegram.messenger"),
        "facebook" to listOf("com.facebook.katana"),
        "spotify" to listOf("com.spotify.music"),
        "settings" to listOf("com.android.settings")
    )

    private val NOTES_PACKAGES = listOf(
        "com.google.android.keep",
        "com.samsung.android.app.notes",
        "org.dayup.src.notes",
        "com.socialnm.notes",
        "com.microsoft.office.onenote",
        "com.evernote"
    )

    fun launcherApps(context: Context): List<InstalledApp> {
        return try {
            val pm = context.packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val found = LinkedHashMap<String, InstalledApp>()
            pm.queryIntentActivities(query, 0).forEach { ri ->
                val pkg = ri.activityInfo.packageName
                val label = ri.loadLabel(pm).toString().ifBlank { pkg }
                if (!found.containsKey(pkg)) found[pkg] = InstalledApp(label, pkg)
            }
            found.values.sortedBy { it.label.lowercase() }
        } catch (e: Exception) {
            CrashLog.log(e)
            emptyList()
        }
    }

    fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getLaunchIntentForPackage(pkg) != null ||
            context.packageManager.getPackageInfo(pkg, 0) != null
    } catch (e: Exception) {
        false
    }

    private fun normalizeName(raw: String): String {
        var s = raw.trim().lowercase()
        s = s.removePrefix("open ")
        s = s.removePrefix("the ")
        s = s.removeSuffix(" app")
        s = s.removeSuffix(" please")
        return s.trim().trim('.', '!', '?')
    }

    fun findApp(context: Context, rawName: String): InstalledApp? {
        val name = normalizeName(rawName)
        if (name.isEmpty()) return null

        // Notes have their own detection (Google Keep / Samsung / ColorNote / …).
        if (name == "notes" || name == "note" || name == "notepad") {
            detectNotesApp(context)?.let { return it }
        }

        ALIASES[name]?.forEach { pkg ->
            if (isInstalled(context, pkg)) {
                val label = appLabel(context, pkg) ?: name.replaceFirstChar { it.uppercase() }
                return InstalledApp(label, pkg)
            }
        }

        val apps = launcherApps(context)
        apps.firstOrNull { it.label.equals(name, ignoreCase = true) }?.let { return it }
        apps.firstOrNull { it.label.lowercase().startsWith(name) }?.let { return it }
        apps.firstOrNull { it.label.lowercase().contains(name) }?.let { return it }
        apps.firstOrNull { it.pkg.lowercase().contains(name) }?.let { return it }
        return null
    }

    fun detectNotesApp(context: Context): InstalledApp? {
        for (pkg in NOTES_PACKAGES) {
            if (isInstalled(context, pkg)) {
                return InstalledApp(appLabel(context, pkg) ?: "Notes", pkg)
            }
        }
        val keywords = listOf("keep", "samsung notes", "colornote", "notes")
        val apps = launcherApps(context)
        for (kw in keywords) {
            apps.firstOrNull { it.label.lowercase().contains(kw) }?.let { return it }
        }
        apps.firstOrNull { it.pkg.lowercase().contains("notes") || it.pkg.lowercase().contains("keep") }
            ?.let { return it }
        return null
    }

    fun appLabel(context: Context, pkg: String): String? = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        null
    }

    /** Closest installed launchable app name for a "did you mean …?" suggestion. */
    fun closestSuggestion(context: Context, rawName: String): String? {
        val name = normalizeName(rawName)
        if (name.isEmpty()) return null
        val candidates = launcherApps(context).map { it.label } +
            ALIASES.keys.map { it.replaceFirstChar { c -> c.uppercase() } }
        var best: String? = null
        var bestDist = Int.MAX_VALUE
        for (label in candidates) {
            val d = levenshtein(name, label.lowercase())
            if (d < bestDist) {
                bestDist = d
                best = label
            }
        }
        val allowed = ((name.length + (best?.length ?: 0)) / 3).coerceAtLeast(2)
        return if (best != null && bestDist <= allowed) best else null
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    fun openAppByName(context: Context, rawName: String): String {
        val app = findApp(context, rawName)
            ?: return notFoundMessage(context, rawName)
        return openAppByPackage(context, app.pkg, app.label)
    }

    fun notFoundMessage(context: Context, rawName: String): String {
        val suggestion = closestSuggestion(context, rawName)
        val shown = rawName.trim().ifBlank { "that app" }
        return if (suggestion != null) {
            "I couldn't find “$shown” installed. Closest match: $suggestion — say \"open $suggestion\" if that's the one."
        } else {
            "I couldn't find “$shown” installed on this phone."
        }
    }

    fun openAppByPackage(context: Context, pkg: String, label: String? = null): String {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                ?: return "“${label ?: pkg}” is installed but can't be opened from here."
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Opened ${label ?: appLabel(context, pkg) ?: pkg}."
        } catch (e: Exception) {
            CrashLog.log(e)
            "Couldn't open ${label ?: pkg}: ${e.message}"
        }
    }

    /** Open Chrome (or the default browser) on a Google search — used for "open Chrome and search …". */
    fun openChromeSearch(context: Context, query: String): String {
        val url = "https://www.google.com/search?q=" + URLEncoder.encode(query.trim(), "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (isInstalled(context, "com.android.chrome")) {
            intent.setPackage("com.android.chrome")
        }
        return try {
            context.startActivity(intent)
            "Opened Chrome search for “${query.trim()}”."
        } catch (e: ActivityNotFoundException) {
            "No browser found to search for “${query.trim()}”."
        } catch (e: Exception) {
            CrashLog.log(e)
            "Couldn't open the search: ${e.message}"
        }
    }

    fun findContact(context: Context, name: String): ContactHit? {
        return try {
            val filterUri = Uri.withAppendedPath(
                ContactsContract.Contacts.CONTENT_FILTER_URI,
                Uri.encode(name.trim())
            )
            context.contentResolver.query(
                filterUri,
                arrayOf(
                    ContactsContract.Contacts._ID,
                    ContactsContract.Contacts.DISPLAY_NAME
                ),
                null, null, null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val id = cursor.getString(0)
                val displayName = cursor.getString(1) ?: name
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?",
                    arrayOf(id),
                    null
                )?.use { phones ->
                    if (phones.moveToFirst()) {
                        val number = phones.getString(0)
                        if (!number.isNullOrBlank()) return ContactHit(displayName, number)
                    }
                }
                ContactHit(displayName, "")
            }
        } catch (e: Exception) {
            CrashLog.log(e)
            null
        }
    }

    /** Opens the dialer prefilled. The user presses Call themselves — EX never dials. */
    fun openDialer(context: Context, number: String): String {
        return try {
            val intent = Intent(
                Intent.ACTION_DIAL,
                Uri.parse("tel:" + Uri.encode(number.trim()))
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Dialer opened with ${number.trim()} ready. Press call when you're happy."
        } catch (e: Exception) {
            CrashLog.log(e)
            "Couldn't open the dialer: ${e.message}"
        }
    }

    /** Opens a WhatsApp chat prefilled. The user presses Send themselves — EX never sends. */
    fun openWhatsAppMessage(context: Context, number: String, message: String): String {
        val digits = number.filter { it.isDigit() || it == '+' }.removePrefix("+")
        if (digits.isEmpty()) {
            return openAppByName(context, "WhatsApp") +
                " (contact has no number saved, so I couldn't prefill the chat.)"
        }
        val url = "https://wa.me/$digits" +
            if (message.isNotBlank()) "?text=" + URLEncoder.encode(message, "UTF-8") else ""
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            when {
                isInstalled(context, "com.whatsapp") -> intent.setPackage("com.whatsapp")
                isInstalled(context, "com.whatsapp.w4b") -> intent.setPackage("com.whatsapp.w4b")
            }
            context.startActivity(intent)
            "WhatsApp opened with your message ready. Press send yourself — I won't send it."
        } catch (e: Exception) {
            CrashLog.log(e)
            "Couldn't open WhatsApp: ${e.message}"
        }
    }

    fun openWhatsAppChat(context: Context, number: String): String =
        openWhatsAppMessage(context, number, "")

    /** Opens the Clock app's alarm screen. Nothing is set until the user confirms there. */
    fun openAlarm(context: Context, hour: Int, minute: Int, label: String): String {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Clock opened for ${formatClock(hour, minute)}${if (label.isNotBlank()) " — $label" else ""}. Tap save there to set it."
        } catch (e: ActivityNotFoundException) {
            openAppByName(context, "Clock") + " (this phone's Clock has no alarm shortcut.)"
        } catch (e: Exception) {
            CrashLog.log(e)
            "Couldn't open the alarm screen: ${e.message}"
        }
    }

    fun openTimer(context: Context, seconds: Int, label: String): String {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Timer opened for ${seconds / 60} min. Start it there."
        } catch (e: Exception) {
            CrashLog.log(e)
            openAppByName(context, "Clock")
        }
    }

    fun formatClock(hour: Int, minute: Int): String {
        val suffix = if (hour >= 12) "PM" else "AM"
        var h = hour % 12
        if (h == 0) h = 12
        return "%d:%02d %s".format(h, minute, suffix)
    }
}
