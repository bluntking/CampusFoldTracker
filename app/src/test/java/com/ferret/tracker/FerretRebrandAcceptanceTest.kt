package com.ferret.tracker

import com.ferret.tracker.ai.AiModelCatalog
import com.ferret.tracker.data.backup.BackupManager
import com.ferret.tracker.data.entity.TransactionType
import com.ferret.tracker.parser.GeneralSmsParser
import com.ferret.tracker.parser.MessageExtractor
import com.ferret.tracker.parser.model.Direction
import com.ferret.tracker.parser.model.ExtractionResult
import com.ferret.tracker.parser.model.MessageSource
import com.ferret.tracker.parser.model.RawMessage
import com.ferret.tracker.ui.screens.ChartBreakdownMode
import com.ferret.tracker.ui.theme.DEFAULT_SEED_COLOR_HEX
import com.ferret.tracker.util.DetailedIngestionLogCodec
import com.ferret.tracker.util.NotificationHelper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FerretRebrandAcceptanceTest {

    @Test
    fun `ferret brand constants and identifiers match v3_0_0 contract`() {
        assertEquals("Ferret", BackupManager.BACKUP_APP_ID)
        assertEquals("ferret-enc-v1", BackupManager.BACKUP_FORMAT_ENC_V1)
        assertEquals(4, BackupManager.BACKUP_VERSION)

        assertEquals("#10B981", DEFAULT_SEED_COLOR_HEX)
        assertEquals("ferret_transactions", NotificationHelper.CHANNEL_ID)
        assertEquals("ferret_budget_alerts", NotificationHelper.BUDGET_CHANNEL_ID)

        assertEquals(listOf("CATEGORY", "VENDOR"), ChartBreakdownMode.entries.map { it.name })
        assertTrue(ChartBreakdownMode.entries.contains(ChartBreakdownMode.VENDOR))

        assertEquals(
            listOf("qwen2.5_1.5b", "qwen2.5_0.5b"),
            AiModelCatalog.ALL_MODELS.map { it.id }
        )
        assertTrue(
            AiModelCatalog.ALL_MODELS.all {
                it.id.startsWith("qwen2.5_") && it.displayName.startsWith("Qwen 2.5")
            }
        )
    }

    @Test
    fun `detailed ingestion log export header identifies app as Ferret`() {
        val header = DetailedIngestionLogCodec.formatExportHeader(
            appVersion = "3.0.0",
            device = "Pixel",
            androidRelease = "15",
            sdkInt = 35,
            entryCount = 0,
            exportedAtIso = "2026-12-29T00:00:00Z"
        )
        assertTrue(header.startsWith("# HEADER "))
        val json = JSONObject(header.removePrefix("# HEADER ").trim())
        assertEquals("Ferret", json.getString("app"))
        assertEquals("3.0.0", json.getString("appVersion"))
    }

    @Test
    fun `message extractor emits ferret parserIds for Axis email and GeneralSmsParser`() {
        val email = RawMessage(
            source = MessageSource.EMAIL,
            sender = "alerts@axis.bank.in",
            subject = "INR 350.00 was debited from your A/c no. XX9876.",
            body = """
                Amount Debited:
                INR 350.00
                Account Number:
                XX9876
                Date & Time:
                22-10-26, 20:36:32 IST
                Transaction Info:
                UPI/P2M/999112233445/METRO SUPERMARKET
            """.trimIndent(),
            timestamp = 1_760_000_000_000L
        )
        val emailResult = MessageExtractor.extract(email)
        assertTrue(emailResult is ExtractionResult.Transaction)
        val emailTx = (emailResult as ExtractionResult.Transaction).transaction
        assertEquals("ferret:AxisBankEmailParser", emailTx.parserId)
        assertEquals(350_00L, emailTx.amountPaise)
        assertEquals(Direction.DEBIT, emailTx.direction)

        // Unknown sender bypasses bank-specific PennyWise parsers and routes through GeneralSmsParser
        val sms = RawMessage(
            source = MessageSource.SMS,
            sender = "LOCALBNK",
            body = "INR 180.00 debited\nA/c no. XX2003\n21-10-26, 17:54:38\nUPI/P2M/666090797851/CORNER STORE",
            timestamp = 1_760_000_000_000L
        )
        val directParsed = GeneralSmsParser.parse(sms.body, sms.sender, sms.timestamp)
        assertNotNull(directParsed)
        assertEquals(TransactionType.EXPENSE, directParsed!!.transaction.type)
        assertEquals("CORNER STORE", directParsed.transaction.rawMerchant)

        val smsResult = MessageExtractor.extract(sms)
        assertTrue(smsResult is ExtractionResult.Transaction)
        val smsTx = (smsResult as ExtractionResult.Transaction).transaction
        assertEquals("ferret:GeneralSmsParser", smsTx.parserId)
        assertEquals(180_00L, smsTx.amountPaise)
    }
}
