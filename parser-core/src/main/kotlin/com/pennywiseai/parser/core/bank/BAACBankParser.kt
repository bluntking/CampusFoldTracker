package com.pennywiseai.parser.core.bank


import java.util.Locale
/**
 * Bank for Agriculture and Agricultural Cooperatives (BAAC) parser for Thai banking SMS messages.
 */
class BAACBankParser : BaseThailandBankParser() {

    override fun getBankName() = "BAAC"

    override fun canHandle(sender: String): Boolean {
        val upperSender = sender.uppercase(Locale.ROOT)
        return upperSender == "BAAC" ||
                upperSender.contains("AGRICULTURE")
    }
}
