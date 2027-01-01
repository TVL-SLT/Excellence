package com.excellence.assistant.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * All persistent settings. The Gemini API key is encrypted with an
 * AndroidKeyStore AES key; it never leaves the device and is never logged
 * and never lives anywhere in GitHub.
 *
 * Profile fields (name / work / style / price list / clients) are the
 * long-term memory EX uses in replies.
 */
class SettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    var apiKey: String
        get() {
            val enc = prefs.getString(KEY_API_ENC, null) ?: return ""
            return try {
                decrypt(enc)
            } catch (e: Exception) {
                ""
            }
        }
        set(value) {
            try {
                if (value.trim().isEmpty()) {
                    prefs.edit().remove(KEY_API_ENC).apply()
                } else {
                    prefs.edit().putString(KEY_API_ENC, encrypt(value.trim())).apply()
                }
            } catch (e: Exception) {
                prefs.edit().remove(KEY_API_ENC).apply()
            }
        }

    val hasApiKey: Boolean get() = apiKey.isNotEmpty()

    /** Selected text model. Values outside the dropdown list fall back to the default. */
    var model: String
        get() {
            val raw = prefs.getString(KEY_MODEL, null) ?: return DEFAULT_MODEL
            return if (MODELS.contains(raw)) raw else DEFAULT_MODEL
        }
        set(value) {
            val v = value.trim()
            prefs.edit().putString(KEY_MODEL, if (MODELS.contains(v)) v else DEFAULT_MODEL).apply()
        }

    var mode: String
        get() = prefs.getString(KEY_MODE, MODE_COACH) ?: MODE_COACH
        set(value) = prefs.edit().putString(KEY_MODE, value).apply()

    var paused: Boolean
        get() = prefs.getBoolean(KEY_PAUSED, false)
        set(value) = prefs.edit().putBoolean(KEY_PAUSED, value).apply()

    var watching: Boolean
        get() = prefs.getBoolean(KEY_WATCHING, true)
        set(value) = prefs.edit().putBoolean(KEY_WATCHING, value).apply()

    var replyToGroups: Boolean
        get() = prefs.getBoolean(KEY_GROUPS, false)
        set(value) = prefs.edit().putBoolean(KEY_GROUPS, value).apply()

    var galleryWifiOnly: Boolean
        get() = prefs.getBoolean(KEY_WIFI_ONLY, true)
        set(value) = prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()

    var galleryDataAccepted: Boolean
        get() = prefs.getBoolean(KEY_DATA_ACCEPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_DATA_ACCEPTED, value).apply()

    var lastPulseAt: Long
        get() = prefs.getLong(KEY_LAST_PULSE, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_PULSE, value).apply()

    var lastSuggestion: String
        get() = prefs.getString(KEY_LAST_SUGGESTION, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_SUGGESTION, value).apply()

    var lastModelUsed: String
        get() = prefs.getString(KEY_LAST_MODEL_USED, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_MODEL_USED, value).apply()

    // ---- profile ("what EX knows about me") ----

    var userName: String
        get() = prefs.getString(KEY_USER_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_USER_NAME, value.trim()).apply()

    var workType: String
        get() = prefs.getString(KEY_WORK, "") ?: ""
        set(value) = prefs.edit().putString(KEY_WORK, value.trim()).apply()

    var style: String
        get() = prefs.getString(KEY_STYLE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_STYLE, value.trim()).apply()

    var priceList: String
        get() = prefs.getString(KEY_PRICE_LIST, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PRICE_LIST, value.trim()).apply()

    var clients: String
        get() = prefs.getString(KEY_CLIENTS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CLIENTS, value.trim()).apply()

    fun profileSummary(): String {
        val sb = StringBuilder()
        if (userName.isNotBlank()) sb.append("Name: ").append(userName).append('\n')
        if (workType.isNotBlank()) sb.append("Work: ").append(workType).append('\n')
        if (style.isNotBlank()) sb.append("Style: ").append(style).append('\n')
        if (priceList.isNotBlank()) sb.append("Price list:\n").append(priceList).append('\n')
        if (clients.isNotBlank()) sb.append("Clients:\n").append(clients).append('\n')
        return sb.toString().trim()
    }

    fun maskedKey(): String {
        val k = apiKey
        return if (k.length <= 4) "set" else "••••" + k.takeLast(4)
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    // ---- Keystore-backed encryption ----

    private fun ensureKey(): SecretKey {
        val entry = keyStore.getEntry(KEY_ALIAS, null)
        if (entry is KeyStore.SecretKeyEntry) return entry.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, ensureKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + ct, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(iv, Base64.NO_WRAP) // marker kept simple; iv prefix below is authoritative
    }

    private fun decrypt(data: String): String {
        // Stored format: Base64(iv+ct) + ":" + Base64(iv). Only the first
        // part is used, so keys saved by older builds still decrypt.
        val first = data.substringBefore(":")
        val all = Base64.decode(first, Base64.NO_WRAP)
        val iv = all.copyOfRange(0, 12)
        val ct = all.copyOfRange(12, all.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, ensureKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    companion object {
        const val MODE_SILENT = "silent"
        const val MODE_COACH = "coach"
        const val MODE_DOER = "doer"

        /** Dropdown models, in fallback order. First entry is the text default. */
        val MODELS: List<String> = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-helium",
            "gemini-4-hydrogen"
        )

        /** Default for chat/text → the Flash-Lite line. */
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

        /** Screenshot / design / image work always prefers this model. */
        const val VISION_MODEL = "gemini-3.8-flash"

        private const val PREFS_NAME = "ex_settings"
        private const val KEY_ALIAS = "ex_api_key"
        private const val KEY_API_ENC = "ex_api_key_enc"
        private const val KEY_MODEL = "ex_model"
        private const val KEY_MODE = "ex_mode"
        private const val KEY_PAUSED = "ex_paused"
        private const val KEY_WATCHING = "ex_watching"
        private const val KEY_GROUPS = "ex_reply_groups"
        private const val KEY_WIFI_ONLY = "ex_wifi_only"
        private const val KEY_DATA_ACCEPTED = "ex_data_accepted"
        private const val KEY_LAST_PULSE = "ex_last_pulse"
        private const val KEY_LAST_SUGGESTION = "ex_last_suggestion"
        private const val KEY_LAST_MODEL_USED = "ex_last_model_used"
        private const val KEY_USER_NAME = "ex_user_name"
        private const val KEY_WORK = "ex_work"
        private const val KEY_STYLE = "ex_style"
        private const val KEY_PRICE_LIST = "ex_price_list"
        private const val KEY_CLIENTS = "ex_clients"
    }
}
