package com.excellence.assistant.safety

/**
 * Local safety rules. Nothing here ever calls the network.
 *
 * Banking / password / OTP apps and fields are never captured or sent.
 * WhatsApp OTP and bank alerts are never drafted.
 */
object SafetyFilter {

    private val BLOCKED_PACKAGES = setOf(
        // authenticator / password managers
        "com.google.android.apps.authenticator2",
        "com.azure.authenticator",
        "com.authy.authy",
        "com.lastpass.android",
        "com.lastpass.lpmobiliary",
        "com.onepassword",
        "com.bitwarden",
        "keepass",
        // common banking / wallet apps (label check also covers local banks)
        "com.kudabank",
        "com.kuda.android",
        "com.palmpay",
        "com.opay",
        "com.gtbank.gtworld",
        "com.gtbank.mobile",
        "com.accessbank.accessbank",
        "com.accessbank.plc",
        "com.zenithbank",
        "com.firstbank",
        "com.uBAmobile"
    )

    private val BLOCKED_LABEL_HINTS = listOf(
        "bank", "banking", "wallet", "payment", "money", "fintech",
        "finance", "loan", "savings", "password", "authenticator", "passcode", "otp"
    )

    private val SENSITIVE_FIELD = Regex(
        "password|passwd|passcode|otp|one.?time|\\bpin\\b|cvv|cvc|card.?number|card.?no|verification.?code|security.?code|expire",
        RegexOption.IGNORE_CASE
    )

    private val OTP_BANK_MESSAGE = Regex(
        "otp|one.?time password|verification code|vpin|cvv|debit alert|credit alert|transaction alert|bank alert|payment received|transfer successful|\\bpin\\b|login code",
        RegexOption.IGNORE_CASE
    )

    fun isBlockedPackage(pkg: String?, appLabel: String? = null): Boolean {
        if (pkg.isNullOrEmpty()) return false
        if (BLOCKED_PACKAGES.contains(pkg)) return true
        if (!appLabel.isNullOrEmpty()) {
            val label = appLabel.lowercase()
            if (BLOCKED_LABEL_HINTS.any { label.contains(it) }) return true
        }
        return false
    }

    fun isSensitiveField(hint: String?): Boolean =
        !hint.isNullOrEmpty() && SENSITIVE_FIELD.containsMatchIn(hint)

    fun isOtpOrBankMessage(text: String): Boolean =
        text.isNotBlank() && OTP_BANK_MESSAGE.containsMatchIn(text)
}
