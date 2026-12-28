package com.pennywiseai.parser.core

import com.pennywiseai.parser.core.bank.BankParserFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Validates the live [BankParserFactory] registry's bank metadata and country grouping:
 * every registered parser must declare a non-empty bank name, a unique `(bankName, currency)`
 * pair, and a currency or bank-name override mapped in [currencyMeta] / [countryOverride].
 */
class SupportedBanksDocTest {

    private data class CountryMeta(val country: String, val flag: String, val symbol: String)

    // Currency -> country presentation. Keep in sync when a parser introduces a new currency.
    private val currencyMeta = mapOf(
        "INR" to CountryMeta("India", "🇮🇳", "₹"),
        "USD" to CountryMeta("United States", "🇺🇸", "$"),
        "AED" to CountryMeta("UAE", "🇦🇪", "د.إ"),
        "THB" to CountryMeta("Thailand", "🇹🇭", "฿"),
        "NPR" to CountryMeta("Nepal", "🇳🇵", "₨"),
        "ETB" to CountryMeta("Ethiopia", "🇪🇹", "ብር"),
        "TZS" to CountryMeta("Tanzania", "🇹🇿", "TSh"),
        "PKR" to CountryMeta("Pakistan", "🇵🇰", "₨"),
        "IRR" to CountryMeta("Iran", "🇮🇷", "﷼"),
        "SAR" to CountryMeta("Saudi Arabia", "🇸🇦", "﷼"),
        "RUB" to CountryMeta("Russia", "🇷🇺", "₽"),
        "BYN" to CountryMeta("Belarus", "🇧🇾", "Br"),
        "COP" to CountryMeta("Colombia", "🇨🇴", "$"),
        "EGP" to CountryMeta("Egypt", "🇪🇬", "E£"),
        "CZK" to CountryMeta("Czech Republic", "🇨🇿", "Kč"),
        "KES" to CountryMeta("Kenya", "🇰🇪", "Ksh"),
        "NGN" to CountryMeta("Nigeria", "🇳🇬", "₦"),
        "MZN" to CountryMeta("Mozambique", "🇲🇿", "MT"),
        "LKR" to CountryMeta("Sri Lanka", "🇱🇰", "Rs"),
        "BDT" to CountryMeta("Bangladesh", "🇧🇩", "৳"),
        "TRY" to CountryMeta("Turkey", "🇹🇷", "₺"),
        "OMR" to CountryMeta("Oman", "🇴🇲", "ر.ع."),
        "JOD" to CountryMeta("Jordan", "🇯🇴", "JD"),
        "EUR" to CountryMeta("Eurozone", "🇪🇺", "€"),
        "GBP" to CountryMeta("United Kingdom", "🇬🇧", "£"),
    )

    // A currency maps 1:1 to a country for most banks — except where a country is dollarised.
    private val countryOverride = mapOf(
        "Banco Cuscatlan" to CountryMeta("El Salvador", "🇸🇻", "$"),
        "Banco Promerica" to CountryMeta("El Salvador", "🇸🇻", "$"),
        "Banco Agricola" to CountryMeta("El Salvador", "🇸🇻", "$"),
    )

    private data class CountryGroup(
        val currency: String,
        val meta: CountryMeta,
        val banks: List<String>,
    )

    private fun buildGroups(parsers: List<Pair<String, String>>): List<CountryGroup> {
        return parsers
            .groupBy(
                { (name, currency) -> currency to (countryOverride[name] ?: currencyMeta.getValue(currency)) },
                { it.first }
            )
            .entries
            .map { (key, names) -> CountryGroup(key.first, key.second, names.distinct().sorted()) }
            .sortedWith(compareByDescending<CountryGroup> { it.banks.size }.thenBy { it.meta.country })
    }

    @Test
    fun `all registered parsers have unique names, mapped currencies, and valid country grouping`() {
        val parsers = BankParserFactory.getAllParsers()
        assertTrue(parsers.isNotEmpty(), "Expected BankParserFactory to register at least one parser")

        val pairs = parsers.map { it.getBankName() to it.getCurrency() }

        pairs.forEach { (bankName, currency) ->
            assertTrue(bankName.isNotBlank(), "Every registered parser must have a non-blank bank name")
            assertTrue(
                Regex("^[A-Z]{3}$").matches(currency),
                "Parser '$bankName' must declare an ISO-4217 3-letter currency code, got '$currency'"
            )
            assertTrue(
                bankName in countryOverride || currency in currencyMeta,
                "No country mapping for parser '$bankName' with currency '$currency' — add it to currencyMeta or countryOverride"
            )
        }

        val duplicates = pairs.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        assertTrue(
            duplicates.isEmpty(),
            "Found duplicate (bankName, currency) registrations in BankParserFactory: $duplicates"
        )

        val groups = buildGroups(pairs)
        assertTrue(groups.isNotEmpty(), "Expected non-empty country groups")
        groups.forEach { group ->
            assertTrue(group.meta.country.isNotBlank(), "Country name must not be blank for ${group.currency}")
            assertTrue(group.meta.flag.isNotBlank(), "Country flag must not be blank for ${group.meta.country}")
            assertTrue(group.meta.symbol.isNotBlank(), "Currency symbol must not be blank for ${group.meta.country}")
            assertTrue(group.banks.isNotEmpty(), "Country group ${group.meta.country} must contain at least one bank")
            assertEquals(group.banks.sorted(), group.banks, "Banks in ${group.meta.country} must be sorted")
        }

        val totalGroupedBanks = groups.sumOf { it.banks.size }
        assertEquals(
            parsers.size,
            totalGroupedBanks,
            "Total grouped banks ($totalGroupedBanks) should match registered parser count (${parsers.size})"
        )
    }
}
