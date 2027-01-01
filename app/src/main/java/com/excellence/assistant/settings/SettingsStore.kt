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
 * AndroidKeyStore AES key; it never leaves the device and is never logged.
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
                prefs.edit().putString(KEY_API_ENC, encrypt(value.trim())).apply()
            } catch (e: Exception) {
                prefs.edit().remove(KEY_API_ENC).apply()
            }
        }

    val hasApiKey: Boolean get() = apiKey.isNotEmpty()

    var model: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim().ifEmpty { DEFAULT_MODEL }).apply()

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
        return Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    }

    private fun decrypt(data: String): String {
        val all = Base64.decode(data, Base64.NO_WRAP)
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
        const val DEFAULT_MODEL = "gemini-2.5-flash"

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
    }
}
