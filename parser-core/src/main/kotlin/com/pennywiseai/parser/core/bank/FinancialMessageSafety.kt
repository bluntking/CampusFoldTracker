package com.pennywiseai.parser.core.bank


import java.util.Locale
internal object FinancialMessageSafety {

    fun hasExplicitFailure(message: String, additionalPhrases: Collection<String> = emptyList()): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        return GENERIC_FAILURES.any { lower.contains(it) } ||
            additionalPhrases.any { lower.contains(it.lowercase(Locale.ROOT)) }
    }

    fun isSecurityCode(message: String): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        return SECURITY_PHRASES.any { lower.contains(it) }
    }

    fun isOperationalOrPromotionalNotice(message: String): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        return OPERATIONAL_PHRASES.any { lower.contains(it) }
    }

    private val GENERIC_FAILURES = listOf(
        "declined", "decline", "failed", "failure", "unsuccessful", "not successful",
        "was not completed", "could not be completed", "could not be processed",
        "rejected", "cancelled", "canceled", "insufficient balance", "insufficient funds",
        "reversed due to error"
    )
    private val SECURITY_PHRASES = listOf(
        "your code is", "verification code", "one time password",
        "one-time password", "otp", "الرقم السري"
    )
    private val OPERATIONAL_PHRASES = listOf(
        "scheduled maintenance", "service interruption", "service is unavailable",
        "terms and conditions", "learn more", "exclusive offer", "cashback offer"
    )
}
