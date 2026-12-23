package com.campusfold.tracker

import com.campusfold.tracker.service.CandidateFilterOutcome
import com.campusfold.tracker.service.GmailNotificationExtractor
import com.campusfold.tracker.service.MessagingStyleEntry
import com.campusfold.tracker.service.NotificationExtrasSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailNotificationExtractorTest {

    @Test
    fun mergesSubjectAndBigTextWithoutDroppingSubject() {
        val snapshot = NotificationExtrasSnapshot(
            title = "Axis Bank Alerts",
            subText = "student@gmail.com",
            text = "Transaction alert: INR 450.00 debited from A/c XX2003",
            bigText = "Dear Customer, INR 450.00 has been debited on 22-12-26.\nUPI/P2M/612345678901/SWIGGY",
            postTime = 1_766_370_000_000L
        )

        val candidates = GmailNotificationExtractor.extractCandidates(snapshot)
        assertEquals(1, candidates.size)
        val c = candidates.first()

        assertEquals("Axis Bank Alerts", c.sender)
        assertEquals("Transaction alert: INR 450.00 debited from A/c XX2003", c.subject)
        assertTrue(c.body.contains("Transaction alert: INR 450.00 debited from A/c XX2003"))
        assertTrue(c.body.contains("UPI/P2M/612345678901/SWIGGY"))
        // Personal recipient email in subText must not leak into body (could confuse VPA regex)
        assertFalse(c.body.contains("student@gmail.com"))
        assertEquals("BIG_TEXT", c.styleTag)

        val classification = GmailNotificationExtractor.classify(c)
        assertEquals(CandidateFilterOutcome.ACCEPTED, classification.outcome)
        assertEquals("Axis Bank", classification.detectedBank)
    }

    @Test
    fun mergesDuplicatePrefixWithoutRepeating() {
        val snapshot = NotificationExtrasSnapshot(
            title = "Axis Bank",
            titleBig = "Axis Bank Alerts",
            text = "INR 120.00 debited",
            bigText = "INR 120.00 debited from A/c XX2003 at CHAI SHOP",
            postTime = 1_766_370_000_000L
        )

        val c = GmailNotificationExtractor.extractCandidates(snapshot).single()
        val occurrences = Regex("INR 120\\.00 debited").findAll(c.body).count()
        assertEquals(1, occurrences)
        assertTrue(c.body.contains("at CHAI SHOP"))
    }

    @Test
    fun extractsGroupSummaryInboxLinesAndSkipsNonBankLines() {
        val snapshot = NotificationExtrasSnapshot(
            title = "3 new messages",
            isGroupSummary = true,
            textLines = listOf(
                "Axis Bank Alerts  INR 899.00 debited from A/c XX2003 at ZOMATO",
                "GitHub  [CampusFold] Pull request #42 merged",
                "alerts@axis.bank.in: INR 1,500.00 credited to your A/c XX2003",
                "+1 more"
            ),
            postTime = 1_766_370_100_000L
        )

        val candidates = GmailNotificationExtractor.extractCandidates(snapshot)
        assertEquals(3, candidates.size) // "+1 more" footer skipped

        val outcomes = candidates.map { GmailNotificationExtractor.classify(it).outcome }
        assertEquals(
            listOf(
                CandidateFilterOutcome.ACCEPTED,
                CandidateFilterOutcome.FILTERED_SENDER,
                CandidateFilterOutcome.ACCEPTED
            ),
            outcomes
        )
        assertEquals("GROUP_LINE", candidates[0].styleTag)
    }

    @Test
    fun extractsMessagingStyleBundlesIndividually() {
        val snapshot = NotificationExtrasSnapshot(
            title = "Gmail",
            messages = listOf(
                MessagingStyleEntry(
                    sender = "Axis Bank",
                    text = "INR 250.00 spent on Credit Card XX1234 at CAFE",
                    timestamp = 1_766_370_200_000L
                ),
                MessagingStyleEntry(
                    sender = "Newsletter",
                    text = "Weekly digest: top Kotlin tips",
                    timestamp = 1_766_370_210_000L
                )
            ),
            postTime = 1_766_370_220_000L
        )

        val candidates = GmailNotificationExtractor.extractCandidates(snapshot)
        assertEquals(2, candidates.size)
        assertEquals("MESSAGING", candidates[0].styleTag)
        assertEquals(CandidateFilterOutcome.ACCEPTED, GmailNotificationExtractor.classify(candidates[0]).outcome)
        assertEquals(CandidateFilterOutcome.FILTERED_SENDER, GmailNotificationExtractor.classify(candidates[1]).outcome)
    }

    @Test
    fun detectsAndroid15SensitiveContentRedaction() {
        val explicit = NotificationExtrasSnapshot(
            title = "Axis Bank",
            text = "Sensitive notification content hidden",
            postTime = 1_766_370_300_000L
        )
        val explicitCandidates = GmailNotificationExtractor.extractCandidates(explicit)
        assertEquals(1, explicitCandidates.size)
        assertTrue(explicitCandidates[0].isRedacted)
        assertEquals(
            CandidateFilterOutcome.REDACTED,
            GmailNotificationExtractor.classify(explicitCandidates[0]).outcome
        )

        val blankBody = NotificationExtrasSnapshot(
            title = "Axis Bank Alerts",
            text = "",
            bigText = "",
            isGroupSummary = false,
            postTime = 1_766_370_300_000L
        )
        val blankCandidates = GmailNotificationExtractor.extractCandidates(blankBody)
        assertEquals(1, blankCandidates.size)
        assertTrue(blankCandidates[0].isRedacted)
        assertEquals(
            CandidateFilterOutcome.REDACTED,
            GmailNotificationExtractor.classify(blankCandidates[0]).outcome
        )
    }

    @Test
    fun ignoresEmptyGroupSummaryContainer() {
        val snapshot = NotificationExtrasSnapshot(
            title = "2 new messages",
            isGroupSummary = true,
            postTime = 1_766_370_400_000L
        )
        assertTrue(GmailNotificationExtractor.extractCandidates(snapshot).isEmpty())
    }

    @Test
    fun matchesAxisDisplayNameWithoutEmailAddress() {
        val snapshot = NotificationExtrasSnapshot(
            title = "Axis Bank Alerts",
            text = "Rs. 1,250.00 debited from A/c XX2003",
            bigText = "Your account has been updated via UPI/P2M/612345678902/BOOKSTORE",
            postTime = 1_766_370_500_000L
        )

        val candidate = GmailNotificationExtractor.extractCandidates(snapshot).single()
        val classification = GmailNotificationExtractor.classify(candidate, scanAllSenders = false)
        assertEquals(CandidateFilterOutcome.ACCEPTED, classification.outcome)
        assertEquals("Axis Bank", classification.detectedBank)
    }

    @Test
    fun filtersNonTransactionBankEmailAsFilteredSubject() {
        val snapshot = NotificationExtrasSnapshot(
            title = "Axis Bank",
            text = "Exciting loan offers just for you",
            bigText = "Apply now for a pre-approved personal loan with zero paperwork.",
            postTime = 1_766_370_600_000L
        )

        val candidate = GmailNotificationExtractor.extractCandidates(snapshot).single()
        val classification = GmailNotificationExtractor.classify(candidate, scanAllSenders = false)
        assertEquals(CandidateFilterOutcome.FILTERED_SUBJECT, classification.outcome)
        assertEquals("Axis Bank", classification.detectedBank)
    }

    @Test
    fun producesDeterministicDedupKeyAndSourceIdIgnoringPostTimeDrift() {
        val first = GmailNotificationExtractor.extractCandidates(
            NotificationExtrasSnapshot(
                title = "Axis Bank",
                text = "INR 500.00 debited from A/c XX2003",
                bigText = "UPI/P2M/612345678903/CANTEEN",
                postTime = 1_766_370_700_000L
            )
        ).single()

        val updated = GmailNotificationExtractor.extractCandidates(
            NotificationExtrasSnapshot(
                title = "  axis   bank ",
                text = "INR 500.00 debited from A/c XX2003",
                bigText = "UPI/P2M/612345678903/CANTEEN",
                postTime = 1_766_370_745_999L
            )
        ).single()

        assertEquals(first.dedupKey, updated.dedupKey)
        assertEquals(first.sourceId, updated.sourceId)
        assertTrue(first.sourceId.startsWith("gmail_notif_"))

        val different = GmailNotificationExtractor.extractCandidates(
            NotificationExtrasSnapshot(
                title = "Axis Bank",
                text = "INR 501.00 debited from A/c XX2003",
                bigText = "UPI/P2M/612345678904/CANTEEN",
                postTime = 1_766_370_700_000L
            )
        ).single()
        assertNotEquals(first.dedupKey, different.dedupKey)
        assertNotEquals(first.sourceId, different.sourceId)
    }
}
