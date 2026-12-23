package com.campusfold.tracker

import com.campusfold.tracker.statement.CsvTokenizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvTokenizerTest {

    @Test
    fun parsesQuotedFieldsWithEmbeddedCommas() {
        val csv = """
            Date,Particulars,Debit,Credit,Balance
            01-10-2026,"UPI/P2M/123456789012/SWIGGY, BANGALORE",450.50,,10000.00
            02-10-2026,"ACME ""INDIA"" PVT LTD, MUMBAI",,2500.00,12500.00
        """.trimIndent()

        val rows = CsvTokenizer.parse(csv)
        assertEquals(3, rows.size)
        assertEquals(listOf("Date", "Particulars", "Debit", "Credit", "Balance"), rows[0])
        assertEquals("UPI/P2M/123456789012/SWIGGY, BANGALORE", rows[1][1])
        assertEquals("450.50", rows[1][2])
        assertEquals("""ACME "INDIA" PVT LTD, MUMBAI""", rows[2][1])
        assertEquals("2500.00", rows[2][3])
    }

    @Test
    fun stripsUtf8BomAndHandlesCrlfLineEndings() {
        val bom = "\uFEFF"
        val csv = "${bom}Tran Date,Particulars,Debit,Credit,Balance\r\n" +
            "05-10-2026,COFFEE SHOP,19.99,,9980.01\r\n" +
            "06-10-2026,SALARY,,50000.00,59980.01\r\n"

        val rows = CsvTokenizer.parse(csv)
        assertEquals(3, rows.size)
        assertEquals("Tran Date", rows[0][0])
        assertEquals("COFFEE SHOP", rows[1][1])
        assertEquals("59980.01", rows[2][4])
    }

    @Test
    fun autoDetectsTsvDelimiterEvenWithSingleColumnPreamble() {
        val tsv = "Name :- ALEX MORGAN\n" +
            "Statement of Account No : XXXXXXXXXXXX2003\n" +
            "\n" +
            "Tran Date\tValue Date\tCHQNO\tParticulars\tDebit\tCredit\tBalance\n" +
            "01-10-2026\t01-10-2026\t-\tUPI/P2M/666113532290/DD STORE\t120.00\t\t4880.00\n" +
            "02-10-2026\t02-10-2026\t-\tNEFT/N12345678/STIPEND\t\t15000.00\t19880.00\n"

        assertEquals('\t', CsvTokenizer.detectDelimiter(tsv))
        val rows = CsvTokenizer.parse(tsv)
        assertEquals(5, rows.size)
        assertEquals("Tran Date", rows[2][0])
        assertEquals("UPI/P2M/666113532290/DD STORE", rows[3][3])
        assertEquals("19880.00", rows[4][6])
    }

    @Test
    fun handlesEmbeddedNewlinesInsideQuotedField() {
        val csv = "Date,Description,Amount\n" +
            "01-10-2026,\"Line one\nLine two\",100.00\n"

        val rows = CsvTokenizer.parse(csv)
        assertEquals(2, rows.size)
        assertEquals("Line one\nLine two", rows[1][1])
        assertEquals("100.00", rows[1][2])
    }

    @Test
    fun returnsEmptyListForBlankInput() {
        assertTrue(CsvTokenizer.parse("").isEmpty())
        assertTrue(CsvTokenizer.parse("\uFEFF   \r\n  ").isEmpty())
    }
}
