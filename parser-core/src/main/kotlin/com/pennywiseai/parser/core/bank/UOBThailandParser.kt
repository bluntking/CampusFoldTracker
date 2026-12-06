package com.pennywiseai.parser.core.bank


import java.util.Locale
/**
 * UOB Thailand parser for Thai banking SMS messages.
 */
class UOBThailandParser : BaseThailandBankParser() {

    override fun getBankName() = "UOB Thailand"

    override fun canHandle(sender: String): Boolean {
        val upperSender = sender.uppercase(Locale.ROOT)
        return upperSender == "UOB" ||
                upperSender.contains("UOB THAILAND") ||
                upperSender.contains("UOBTHAILAND")
    }
}
