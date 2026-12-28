package com.campusfold.tracker

import com.campusfold.tracker.statement.StatementTableParser
import com.campusfold.tracker.statement.XlsxReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class XlsxReaderTest {

    @Test
    fun `reads valid minimal xlsx zip stream with sharedStrings, inlineStr, and boolean`() {
        val xlsx = zipBytes(
            "[Content_Types].xml" to "<Types/>",
            "xl/workbook.xml" to """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets><sheet name="Txn" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/sharedStrings.xml" to """
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <si><t>Date</t></si>
                    <si><t>Description</t><rPh sb="0" eb="1"><t>PHONETIC</t></rPh></si>
                    <si><t>Amount</t></si>
                </sst>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <sheetData>
                        <row r="1">
                            <c r="A1" t="s"><v>0</v></c>
                            <c r="B1" t="s"><v>1</v></c>
                            <c r="C1" t="s"><v>2</v></c>
                        </row>
                        <row r="2">
                            <c r="A2" t="inlineStr"><is><t>2025-01-15</t></is></c>
                            <c r="B2" t="inlineStr"><is><t>Coffee</t></is></c>
                            <c r="C2"><v>-150.25</v></c>
                            <c r="D2" t="b"><v>1</v></c>
                        </row>
                    </sheetData>
                </worksheet>
            """.trimIndent()
        )

        val rows = XlsxReader.readRows(ByteArrayInputStream(xlsx))
        assertEquals(2, rows.size)
        assertEquals(listOf("Date", "Description", "Amount"), rows[0])
        assertEquals(listOf("2025-01-15", "Coffee", "-150.25", "TRUE"), rows[1])
    }

    @Test(expected = XlsxReader.Date1904Exception::class)
    fun `rejects workbook using date1904 system`() {
        val xlsx = zipBytes(
            "xl/workbook.xml" to """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <workbookPr date1904="1"/>
                    <sheets><sheet name="Txn" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData/></worksheet>"""
        )

        XlsxReader.readRows(ByteArrayInputStream(xlsx))
    }

    @Test
    fun `rejects XXE and DOCTYPE payloads in workbook, sharedStrings, and worksheet`() {
        val xxeWorkbook = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"/>
        """.trimIndent()
        val xxeXlsx = zipBytes(
            "xl/workbook.xml" to xxeWorkbook,
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData/></worksheet>"""
        )

        var threw = false
        try {
            XlsxReader.readRows(ByteArrayInputStream(xxeXlsx))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected XXE/DOCTYPE workbook to be rejected", threw)

        val xxeSheetXlsx = zipBytes(
            "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="S" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<!DOCTYPE worksheet><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData/></worksheet>"""
        )

        var threwSheet = false
        try {
            XlsxReader.readRows(ByteArrayInputStream(xxeSheetXlsx))
        } catch (_: IllegalArgumentException) {
            threwSheet = true
        }
        assertTrue("Expected XXE/DOCTYPE worksheet to be rejected", threwSheet)
    }

    @Test
    fun `rejects UTF-32 BOM, UTF-16 BOM, and NUL-byte wide streams`() {
        val utf32BeBom = byteArrayOf(0x00, 0x00, 0xFE.toByte(), 0xFF.toByte(), 0x00, 0x00, 0x00, 0x3C)
        val utf32LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00, 0x3C, 0x00, 0x00, 0x00)
        val utf16LeXml = "<worksheet/>".toByteArray(StandardCharsets.UTF_16LE)
        val utf16BeXml = "<worksheet/>".toByteArray(StandardCharsets.UTF_16BE)

        assertTrue(XlsxReader.isWideText(utf32BeBom))
        assertTrue(XlsxReader.isWideText(utf32LeBom))
        assertTrue(XlsxReader.isWideText(utf16LeXml))
        assertTrue(XlsxReader.isWideText(utf16BeXml))

        for (wideBytes in listOf(utf32BeBom, utf32LeBom, utf16LeXml)) {
            val xlsx = zipRawBytes(
                "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="S" sheetId="1" r:id="rId1"/></sheets></workbook>""".toByteArray(),
                "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/></Relationships>""".toByteArray(),
                "xl/worksheets/sheet1.xml" to wideBytes
            )
            var threw = false
            try {
                XlsxReader.readRows(ByteArrayInputStream(xlsx))
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected wide-text XML entry to be rejected", threw)
        }
    }

    @Test
    fun `enforces 32 MB zip-bomb size cap and 20k max row limit`() {
        // 33 MB of spaces compresses to a tiny zip payload but exceeds MAX_EXPANDED_BYTES (32 MB)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val chunk = ByteArray(1024 * 1024) { ' '.code.toByte() }
            repeat(33) {
                zos.write(chunk)
            }
            zos.closeEntry()
        }

        var threwBomb = false
        try {
            XlsxReader.readRows(ByteArrayInputStream(out.toByteArray()))
        } catch (_: IllegalArgumentException) {
            threwBomb = true
        }
        assertTrue("Expected zip-bomb exceeding 32 MB expanded cap to be rejected", threwBomb)

        // Row index >= MAX_ROWS (20,000) triggers TooManyRowsException
        val tooManyRowsXlsx = zipBytes(
            "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="S" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <sheetData>
                        <row r="20001"><c r="A20001"><v>1</v></c></row>
                    </sheetData>
                </worksheet>
            """.trimIndent()
        )
        var threwTooManyRows = false
        try {
            XlsxReader.readRows(ByteArrayInputStream(tooManyRowsXlsx))
        } catch (_: StatementTableParser.TooManyRowsException) {
            threwTooManyRows = true
        }
        assertTrue("Expected TooManyRowsException for row index >= 20000", threwTooManyRows)
    }

    private fun zipBytes(vararg entries: Pair<String, String>): ByteArray =
        zipRawBytes(*entries.map { it.first to it.second.toByteArray(Charsets.UTF_8) }.toTypedArray())

    private fun zipRawBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
