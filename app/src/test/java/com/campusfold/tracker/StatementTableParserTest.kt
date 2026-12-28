/*
 * Ported and adapted from sarim2000/pennywiseai-tracker (AGPL-3.0).
 */
package com.campusfold.tracker

import com.campusfold.tracker.statement.CellAmount
import com.campusfold.tracker.statement.ParsedTransactionAdapter
import com.campusfold.tracker.statement.StatementAccount
import com.campusfold.tracker.statement.StatementColumnMapping
import com.campusfold.tracker.statement.StatementTableParser
import com.pennywiseai.parser.core.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.charset.Charset
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StatementTableParserTest {

    private val account = StatementAccount(bankName = "Sample Bank", last4 = "1234", currency = "INR")

    private val debitCreditCsv = """
        Sample Bank Ltd,,,,,
        Statement of account,,,,,
        Period: 01/01/2025 - 31/01/2025,,,,,
        Txn Date,Narration,Ref No,Withdrawal Amt,Deposit Amt,Closing Balance
        ,Opening Balance,,,,"1,00,000.00"
        02/01/2025,UPI/512345678901/GROCERY MART/okaxis,512345678901,"1,250.50",,"98,749.50"
        03/01/2025,SALARY JAN,,,"1,23,456.78","2,22,206.28"

        05/01/2025,ATM WDL,,"2,000.00",,"2,20,206.28"
        ,,,,,
        Total,,,"3,250.50","1,23,456.78",
    """.trimIndent()

    @Test
    fun `separate debit and credit columns with preamble header`() {
        val rows = StatementTableParser.readCsv(debitCreditCsv)
        assertEquals(3, StatementTableParser.guessHeaderRow(rows))
        val mapping = StatementTableParser.guessMapping(rows)
        assertEquals(0, mapping.dateColumn)
        assertEquals(1, mapping.descriptionColumn)
        assertEquals(3, mapping.debitColumn)
        assertEquals(4, mapping.creditColumn)
        assertEquals(5, mapping.balanceColumn)

        val result = StatementTableParser.parse(rows, mapping, account)
        assertEquals(3, result.transactions.size)
        assertEquals(2, result.skippedRows)
        assertEquals(BigDecimal("1250.50"), result.transactions[0].amount)
        assertEquals(TransactionType.EXPENSE, result.transactions[0].type)
        assertEquals("512345678901", result.transactions[0].reference)
        assertEquals(BigDecimal("123456.78"), result.transactions[1].amount)
        assertEquals(TransactionType.INCOME, result.transactions[1].type)
        assertEquals(LocalDate.of(2025, 1, 3), StatementTableParser.dateOf(result.transactions[1]))

        val adapted = ParsedTransactionAdapter.toParsedStatement(result.transactions)
        assertEquals(125050L, adapted.rows[0].amountPaise)
        assertEquals(12345678L, adapted.rows[1].amountPaise)
        assertEquals(22020628L, adapted.closingBalancePaise)
    }

    @Test
    fun `single signed amount column and Dr Cr column`() {
        val signedRows = StatementTableParser.readCsv(
            """
            Date,Description,Amount,Balance
            2025-02-01,Coffee,-120.00,880.00
            2025-02-02,Refund,+45.5,925.50
            2025-02-03,Rent,(500.00),425.50
            """.trimIndent()
        )
        val signedTxns = StatementTableParser.parse(signedRows, StatementTableParser.guessMapping(signedRows), account).transactions
        assertEquals(listOf(TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.EXPENSE), signedTxns.map { it.type })
        assertEquals(listOf(BigDecimal("120.00"), BigDecimal("45.50"), BigDecimal("500.00")), signedTxns.map { it.amount })

        val semiRows = StatementTableParser.readCsv(
            """
            Value Date;Particulars;Amount;Dr/Cr
            05-JAN-25;POS SHOP;"1.234,56";DR
            06-Jan-25;INTEREST;10;CR
            """.trimIndent()
        )
        val semiMap = StatementTableParser.guessMapping(semiRows)
        assertEquals(3, semiMap.typeColumn)
        val semiTxns = StatementTableParser.parse(semiRows, semiMap, account).transactions
        assertEquals(TransactionType.EXPENSE, semiTxns[0].type)
        assertEquals(BigDecimal("1234.56"), semiTxns[0].amount)
        assertEquals(TransactionType.INCOME, semiTxns[1].type)
    }

    @Test
    fun `amounts and dates in Indian and Excel serial formats`() {
        assertEquals(BigDecimal("123456.78"), StatementTableParser.parseAmount("1,23,456.78")!!.value)
        assertEquals(CellAmount(BigDecimal("500.00"), false), StatementTableParser.parseAmount("₹ 500.00 Cr"))
        assertEquals(CellAmount(BigDecimal("500.00"), true), StatementTableParser.parseAmount("500.00Dr"))
        assertEquals(true, StatementTableParser.parseAmount("Rs.-75")!!.negative)
        assertNull(StatementTableParser.parseAmount("Opening Balance"))

        assertEquals(LocalDate.of(2025, 1, 5), StatementTableParser.parseDate("05/01/2025", "dd/MM/yyyy"))
        assertEquals(LocalDate.of(2025, 1, 5), StatementTableParser.parseDate("05-JAN-25", "dd-MMM-yy"))
        assertEquals(LocalDate.of(2026, 11, 2), StatementTableParser.parseDate("02 Nov '26", "dd MMM yy"))
        assertEquals(LocalDate.of(2025, 1, 5), StatementTableParser.parseDate("45662", StatementTableParser.EXCEL_SERIAL))
        assertNull(StatementTableParser.parseDate("45662", "dd/MM/yyyy"))
        assertNull(StatementTableParser.parseDate("999999999999", StatementTableParser.EXCEL_SERIAL))
    }

    @Test
    fun `saved mappings round-trip via org json and match shifted header`() {
        val rows = StatementTableParser.readCsv(debitCreditCsv)
        val mapping = StatementTableParser.guessMapping(rows).copy(accountBankName = "Sample Bank", accountLast4 = "1234")
        val saved = mapOf(StatementTableParser.signature(rows[3]) to mapping.copy(headerRow = 0))

        val encoded = StatementTableParser.encodeMappings(saved)
        val decoded = StatementTableParser.decodeMappings(encoded)
        assertEquals(saved, decoded)

        val shifted = listOf(listOf("extra preamble")) + rows
        val found = StatementTableParser.findSavedMapping(shifted, decoded)!!
        assertEquals(4, found.headerRow)
        assertEquals("1234", found.accountLast4)
        assertTrue(StatementTableParser.decodeMappings("not json").isEmpty())
    }

    @Test
    fun `identical rows get distinct fingerprints that stay stable across re-imports`() {
        val csv = """
            Date,Narration,Debit,Credit
            01/03/2025,TEA,20,
            01/03/2025,TEA,20,
        """.trimIndent()
        val rows = StatementTableParser.readCsv(csv)
        val mapping = StatementTableParser.guessMapping(rows)
        val first = StatementTableParser.parse(rows, mapping, account).transactions.map { it.generateTransactionId() }
        val second = StatementTableParser.parse(rows, mapping, account).transactions.map { it.generateTransactionId() }
        assertEquals(2, first.toSet().size)
        assertEquals(first, second)
        val otherAccount = StatementTableParser.parse(rows, mapping, account.copy(last4 = "9999")).transactions
        assertNotEquals(first[0], otherAccount[0].generateTransactionId())
    }

    @Test
    fun `one Debit-Credit header is a direction column not two amount columns`() {
        val rows = StatementTableParser.readCsv(
            """
            Date,Description,Amount,Debit/Credit
            02/01/2025,SHOP,450.00,Dr
            03/01/2025,REFUND,450.00,Cr
            """.trimIndent()
        )
        val mapping = StatementTableParser.guessMapping(rows)
        assertFalse(mapping.usesDebitCredit)
        assertEquals(2, mapping.amountColumn)
        assertEquals(3, mapping.typeColumn)
    }

    @Test
    fun `xlsx with shared strings, numeric dates and sparse row`() {
        val xlsx = zip(
            "[Content_Types].xml" to "<Types/>",
            "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Statement" sheetId="1" r:id="rId7"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId7" Type="worksheet" Target="worksheets/sheet2.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Date</t></si><si><t>Narration</t></si><si><t>Debit</t></si><si><t>Credit</t></si><si><t>Balance</t></si><si><r><t>SHOP </t></r><r><t>ONE</t></r></si></sst>""",
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>wrong sheet</t></is></c></row></sheetData></worksheet>""",
            "xl/worksheets/sheet2.xml" to """<x:worksheet xmlns:x="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><x:sheetData>
                <x:row r="2"><x:c r="A2" t="s"><x:v>0</x:v></x:c><x:c r="B2" t="s"><x:v>1</x:v></x:c><x:c r="C2" t="s"><x:v>2</x:v></x:c><x:c r="D2" t="s"><x:v>3</x:v></x:c><x:c r="E2" t="s"><x:v>4</x:v></x:c></x:row>
                <x:row r="3"><x:c r="A3"><x:v>45662</x:v></x:c><x:c r="B3" t="s"><x:v>5</x:v></x:c><x:c r="C3"><x:v>250.5</x:v></x:c><x:c r="E3"><x:v>749.5</x:v></x:c></x:row>
            </x:sheetData></x:worksheet>"""
        )
        val rows = StatementTableParser.readTable(xlsx)
        assertEquals(listOf<String>(), rows[0])
        assertEquals(listOf("Date", "Narration", "Debit", "Credit", "Balance"), rows[1])
        assertEquals(listOf("45662", "SHOP ONE", "250.5", "", "749.5"), rows[2])

        val txns = StatementTableParser.parse(rows, StatementTableParser.guessMapping(rows), account).transactions
        assertEquals(1, txns.size)
        assertEquals(LocalDate.of(2025, 1, 5), StatementTableParser.dateOf(txns[0]))
        assertEquals(BigDecimal("749.50"), txns[0].balance)
    }

    @Test(expected = StatementTableParser.LegacyXlsException::class)
    fun `legacy binary xls magic bytes are rejected cleanly`() {
        val fakeXls = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0, 0, 0, 0)
        StatementTableParser.readTable(fakeXls)
    }

    @Test
    fun `decodes Windows-1252 and UTF-16 BOM CSV bytes accurately`() {
        val win1252Csv = "Date,Description,Amount\n01/01/2025,Café “A”,-100.00\n"
        val win1252Bytes = win1252Csv.toByteArray(Charset.forName("windows-1252"))
        val winRows = StatementTableParser.readTable(win1252Bytes)
        assertEquals(2, winRows.size)
        assertEquals("Café “A”", winRows[1][1])

        val utf16Csv = "Date,Description,Amount\n02/01/2025,Bistro,+250.50\n"
        val utf16LeWithBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + utf16Csv.toByteArray(Charsets.UTF_16LE)
        val utf16BeWithBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + utf16Csv.toByteArray(Charsets.UTF_16BE)

        val leRows = StatementTableParser.readTable(utf16LeWithBom)
        val beRows = StatementTableParser.readTable(utf16BeWithBom)
        assertEquals("Bistro", leRows[1][1])
        assertEquals("+250.50", leRows[1][2])
        assertEquals("Bistro", beRows[1][1])
        assertEquals("+250.50", beRows[1][2])
    }

    @Test
    fun `Cr suffix takes precedence over leading minus and footnote digits are not merged`() {
        assertEquals(CellAmount(BigDecimal("500.00"), false), StatementTableParser.parseAmount("-500.00 Cr"))
        assertEquals(CellAmount(BigDecimal("500.00"), true), StatementTableParser.parseAmount("-500.00 Dr"))
        assertEquals(CellAmount(BigDecimal("500.00"), null), StatementTableParser.parseAmount("Rs. 500.00 (2)"))
        assertEquals(CellAmount(BigDecimal("1250.75"), false), StatementTableParser.parseAmount("₹ 1,250.75 Cr (1)"))

        val csv = """
            Date,Description,Amount
            01/02/2025,REVERSAL,-500.00 Cr
            02/02/2025,FEE,-25.00 Dr
        """.trimIndent()
        val rows = StatementTableParser.readCsv(csv)
        val result = StatementTableParser.parse(rows, StatementTableParser.guessMapping(rows), account)
        assertEquals(2, result.transactions.size)
        assertEquals(TransactionType.INCOME, result.transactions[0].type)
        assertEquals(BigDecimal("500.00"), result.transactions[0].amount)
        assertEquals(TransactionType.EXPENSE, result.transactions[1].type)
        assertEquals(BigDecimal("25.00"), result.transactions[1].amount)
    }

    @Test
    fun `skips ambiguous unsigned rows without explicit sign or recognized typeColumn`() {
        val unsignedCsv = """
            Date,Description,Amount
            01/02/2025,Salary Credit,500.00
            02/02/2025,Generic Transfer,250.00
            03/02/2025,Coffee,-120.00
            04/02/2025,Cashback,+300.00
        """.trimIndent()
        val rows = StatementTableParser.readCsv(unsignedCsv)
        val result = StatementTableParser.parse(rows, StatementTableParser.guessMapping(rows), account)
        assertEquals(2, result.transactions.size)
        assertEquals(2, result.skippedRows)
        assertEquals(listOf(TransactionType.EXPENSE, TransactionType.INCOME), result.transactions.map { it.type })

        val unknownTypeCsv = """
            Date,Description,Amount,Dr/Cr
            01/02/2025,Shop,400.00,PENDING
            02/02/2025,Cafe,150.00,DR
        """.trimIndent()
        val typedRows = StatementTableParser.readCsv(unknownTypeCsv)
        val typedResult = StatementTableParser.parse(typedRows, StatementTableParser.guessMapping(typedRows), account)
        assertEquals(1, typedResult.transactions.size)
        assertEquals(1, typedResult.skippedRows)
        assertEquals(TransactionType.EXPENSE, typedResult.transactions[0].type)
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
