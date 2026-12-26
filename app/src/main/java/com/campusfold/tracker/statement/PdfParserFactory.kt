/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 * Original path: app/src/main/java/com/pennywiseai/tracker/data/statement/PdfParserFactory.kt
 *
 * Extended with CampusFold's AxisBankPdfParser.
 */
package com.campusfold.tracker.statement

object PdfParserFactory {

    private val parsers: List<PdfStatementParser> = listOf(
        GPayPdfParser(),
        PhonePePdfParser(),
        PaytmPdfParser(),
        SlicePdfParser(),
        IciciBankPdfParser(),
        AxisBankPdfParser()
    )

    fun getParser(extractedText: String): PdfStatementParser? {
        return parsers.firstOrNull { it.canHandle(extractedText) }
    }
}
