package com.campusfold.tracker.service

import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle
import com.campusfold.tracker.parser.CampusSmsParser
import com.campusfold.tracker.util.BankEmailSyncConfig
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

data class MessagingStyleEntry(
    val sender: String = "",
    val text: String = "",
    val timestamp: Long = 0L
)

data class NotificationExtrasSnapshot(
    val title: String = "",
    val titleBig: String = "",
    val subText: String = "",
    val text: String = "",
    val bigText: String = "",
    val summaryText: String = "",
    val textLines: List<String> = emptyList(),
    val messages: List<MessagingStyleEntry> = emptyList(),
    val isGroupSummary: Boolean = false,
    val postTime: Long = 0L
)

data class ExtractedNotificationCandidate(
    val sender: String,
    val subject: String,
    val body: String,
    val timestamp: Long,
    val dedupKey: String,
    val sourceId: String,
    val styleTag: String,
    val isRedacted: Boolean = false,
    val redactionReason: String? = null
)

enum class CandidateFilterOutcome {
    ACCEPTED,
    REDACTED,
    FILTERED_SENDER,
    FILTERED_SUBJECT
}

data class CandidateClassification(
    val outcome: CandidateFilterOutcome,
    val detectedBank: String?,
    val detail: String
)

/**
 * Pure Kotlin extractor & classifier for Gmail notifications (`com.google.android.gm`).
 * All core logic operates on [NotificationExtrasSnapshot] so it is unit-testable without Robolectric.
 */
object GmailNotificationExtractor {

    private val REDACTION_PHRASES = listOf(
        "sensitive notification content hidden",
        "sensitive content hidden",
        "notification content hidden",
        "contents hidden",
        "content hidden",
        "hidden content"
    )

    private val GENERIC_GMAIL_TITLE_PATTERNS = listOf(
        Regex("""^gmail$""", RegexOption.IGNORE_CASE),
        Regex("""^\d+\s+new\s+(?:messages?|emails?|mails?)$""", RegexOption.IGNORE_CASE),
        Regex("""^\d+\s+unread\s+(?:messages?|emails?|mails?)$""", RegexOption.IGNORE_CASE),
        Regex("""^\d+\s+messages?$""", RegexOption.IGNORE_CASE)
    )

    private val SUMMARY_FOOTER_PATTERNS = listOf(
        Regex("""^\+\s*\d+\s+more$""", RegexOption.IGNORE_CASE),
        Regex("""^\d+\s+more\s+(?:messages?|emails?)$""", RegexOption.IGNORE_CASE),
        Regex("""^\d+\s+new\s+(?:messages?|emails?)$""", RegexOption.IGNORE_CASE)
    )

    private val PERSONAL_EMAIL_DOMAINS = listOf(
        "@gmail.com",
        "@googlemail.com",
        "@outlook.com",
        "@hotmail.com",
        "@yahoo.com",
        "@yahoo.in",
        "@icloud.com",
        "@proton.me",
        "@protonmail.com"
    )

    private val BANK_DISPLAY_NAME_PATTERNS = listOf(
        "axis bank alerts" to "Axis Bank",
        "axis bank" to "Axis Bank",
        "axisbank" to "Axis Bank",
        "alerts@axis.bank.in" to "Axis Bank",
        "hdfc bank" to "HDFC Bank",
        "hdfcbank" to "HDFC Bank",
        "icici bank" to "ICICI Bank",
        "icicibank" to "ICICI Bank",
        "state bank of india" to "SBI",
        "sbi card" to "SBI",
        "punjab national" to "PNB",
        "kotak mahindra" to "Kotak Bank",
        "kotak bank" to "Kotak Bank",
        "idfc first" to "IDFC FIRST",
        "indusind" to "IndusInd Bank",
        "federal bank" to "Federal Bank",
        "jupiter money" to "Jupiter",
        "bank of baroda" to "Bank of Baroda",
        "canara bank" to "Canara Bank",
        "union bank" to "Union Bank",
        "yes bank" to "Yes Bank",
        "rbl bank" to "RBL Bank",
        "idbi bank" to "IDBI Bank",
        "standard chartered" to "Standard Chartered",
        "hsbc" to "HSBC",
        "onecard" to "OneCard"
    )

    private val INR_AMOUNT_REGEX = Regex(
        """(?:inr|rs\.?|₹|rupees?)\s*[\d,]+(?:\.\d{1,2})?|[\d,]+(?:\.\d{1,2})?\s*(?:inr|rs\.?|₹)""",
        RegexOption.IGNORE_CASE
    )

    private val TRANSACTION_ACTION_REGEX = Regex(
        """\b(?:debited|credited|spent|paid|withdrawn|received|sent|transferred|refund|cashback|purchase|transaction|payment|balance|avl\s+bal|a/c|upi)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Thin Android wrapper that reads extras from a [Notification] and delegates to [extractCandidates].
     */
    fun extractFromNotification(
        notification: Notification,
        postTime: Long
    ): List<ExtractedNotificationCandidate> {
        val extras = notification.extras ?: return emptyList()
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0

        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val messages = extractMessagingStyleEntries(extras)

        val snapshot = NotificationExtrasSnapshot(
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty(),
            titleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim().orEmpty(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty(),
            summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim().orEmpty(),
            textLines = textLines,
            messages = messages,
            isGroupSummary = isGroupSummary,
            postTime = postTime
        )
        return extractCandidates(snapshot)
    }

    @Suppress("DEPRECATION")
    private fun extractMessagingStyleEntries(extras: Bundle): List<MessagingStyleEntry> {
        val parcelables = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        val result = ArrayList<MessagingStyleEntry>(parcelables.size)
        for (item in parcelables) {
            val bundle = item as? Bundle ?: continue
            val text = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
            if (text.isEmpty()) continue
            val sender = extractMessageSender(bundle)
            val time = bundle.getLong("time", 0L)
            result.add(MessagingStyleEntry(sender = sender, text = text, timestamp = time))
        }
        return result
    }

    @Suppress("DEPRECATION")
    private fun extractMessageSender(bundle: Bundle): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val person = bundle.getParcelable<Person>("sender_person")
            val personName = person?.name?.toString()?.trim()
            if (!personName.isNullOrBlank()) return personName
        }
        return bundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
    }

    /**
     * Pure Kotlin extraction entry point. Produces zero or more normalized candidates
     * from a single notification snapshot (handling BigText, InboxStyle, MessagingStyle,
     * group summaries, and Android 15 sensitive-content redaction).
     */
    fun extractCandidates(snapshot: NotificationExtrasSnapshot): List<ExtractedNotificationCandidate> {
        val title = snapshot.title.trim()
        val titleBig = snapshot.titleBig.trim()
        val subText = snapshot.subText.trim()
        val text = snapshot.text.trim()
        val bigText = snapshot.bigText.trim()
        val textLines = snapshot.textLines.map { it.trim() }.filter { it.isNotEmpty() }
        val messages = snapshot.messages.filter { it.text.isNotBlank() }
        val effectiveTime = if (snapshot.postTime > 0L) snapshot.postTime else System.currentTimeMillis()

        val primarySender = selectBestSender(title, titleBig, subText)

        // 1. MessagingStyle bundles (emit one candidate per message)
        if (messages.isNotEmpty()) {
            return messages.mapNotNull { entry ->
                val msgText = entry.text.trim()
                if (msgText.isEmpty()) return@mapNotNull null
                val msgSender = entry.sender.trim().ifBlank { primarySender }
                val msgTime = if (entry.timestamp > 0L) entry.timestamp else effectiveTime

                if (isRedactedPlaceholder(msgText)) {
                    return@mapNotNull buildRedactedCandidate(
                        sender = msgSender,
                        timestamp = msgTime,
                        reason = "Android sensitive-content redaction"
                    )
                }

                val extraParts = buildList {
                    if (subText.isNotBlank() && !isPersonalEmailAddress(subText)) add(subText)
                    if (text.isNotBlank() && !containsNormalized(msgText, text)) add(text)
                    add(msgText)
                }
                val mergedBody = mergeUniqueParts(extraParts)
                val subject = firstNonBlankLine(text.ifBlank { msgText }) ?: msgSender
                buildCandidate(
                    sender = msgSender,
                    subject = subject,
                    body = mergedBody,
                    timestamp = msgTime,
                    styleTag = "MESSAGING"
                )
            }
        }

        // 2. Group summary or multi-line InboxStyle notifications (emit one candidate per line)
        val shouldSplitLines = textLines.isNotEmpty() &&
            (snapshot.isGroupSummary || (textLines.size > 1 && bigText.isBlank()))
        if (shouldSplitLines) {
            val candidates = mutableListOf<ExtractedNotificationCandidate>()
            for (line in textLines) {
                if (isSummaryFooterLine(line)) continue

                if (isRedactedPlaceholder(line)) {
                    candidates.add(
                        buildRedactedCandidate(
                            sender = primarySender,
                            timestamp = effectiveTime,
                            reason = "Android sensitive-content redaction"
                        )
                    )
                    continue
                }

                val (lineSender, lineContent) = splitInboxSummaryLine(line, fallbackSender = primarySender)
                val mergedBody = mergeUniqueParts(
                    buildList {
                        if (subText.isNotBlank() && !isPersonalEmailAddress(subText)) add(subText)
                        add(lineContent)
                    }
                )
                val subject = firstNonBlankLine(lineContent) ?: lineSender
                candidates.add(
                    buildCandidate(
                        sender = lineSender,
                        subject = subject,
                        body = mergedBody.ifBlank { line },
                        timestamp = effectiveTime,
                        styleTag = if (snapshot.isGroupSummary) "GROUP_LINE" else "INBOX_LINE"
                    )
                )
            }
            return candidates
        }

        // 3. Empty group summary container (no lines, no messages) — nothing actionable
        if (snapshot.isGroupSummary && bigText.isBlank() && text.isBlank()) {
            return emptyList()
        }

        // 4. Detect Android 15 sensitive-content redaction on non-summary alerts
        val explicitRedaction = isRedactedPlaceholder(text) ||
            isRedactedPlaceholder(bigText) ||
            isRedactedPlaceholder(title) ||
            isRedactedPlaceholder(titleBig)
        if (explicitRedaction) {
            return listOf(
                buildRedactedCandidate(
                    sender = primarySender,
                    timestamp = effectiveTime,
                    reason = "Android sensitive-content redaction"
                )
            )
        }

        val hasAnyBody = text.isNotBlank() || bigText.isNotBlank() || textLines.isNotEmpty()
        if (!hasAnyBody) {
            if (title.isBlank() && titleBig.isBlank()) return emptyList()
            // Ignore plain container summaries like "Gmail" / "3 new messages"
            if (isGenericGmailTitle(title) && titleBig.isBlank()) return emptyList()
            return listOf(
                buildRedactedCandidate(
                    sender = primarySender,
                    timestamp = effectiveTime,
                    reason = "Blank notification body"
                )
            )
        }

        // 5. Standard single notification: merge ALL non-duplicate parts (never drop subject when bigText is set)
        val mergedParts = buildList {
            if (title.isNotBlank() && !isGenericGmailTitle(title)) add(title)
            if (titleBig.isNotBlank() && !isGenericGmailTitle(titleBig)) add(titleBig)
            if (subText.isNotBlank() && !isPersonalEmailAddress(subText)) add(subText)
            if (text.isNotBlank()) add(text)
            if (bigText.isNotBlank()) add(bigText)
            addAll(textLines)
        }
        val mergedBody = mergeUniqueParts(mergedParts)

        val subject = firstNonBlankLine(text)
            ?: firstNonBlankLine(bigText)
            ?: firstNonBlankLine(textLines.firstOrNull().orEmpty())
            ?: primarySender

        val styleTag = when {
            bigText.isNotBlank() && text.isNotBlank() -> "BIG_TEXT"
            bigText.isNotBlank() -> "BIG_TEXT_ONLY"
            textLines.isNotEmpty() -> "INBOX_LINE"
            else -> "STANDARD"
        }

        return listOf(
            buildCandidate(
                sender = primarySender,
                subject = subject,
                body = mergedBody.ifBlank { subject },
                timestamp = effectiveTime,
                styleTag = styleTag
            )
        )
    }

    /**
     * Classifies a candidate against bank sender lists, bank display names, RBI domains,
     * subject keywords, and INR debit/credit alert patterns.
     */
    fun classify(
        candidate: ExtractedNotificationCandidate,
        customSenders: Set<String> = emptySet(),
        scanAllSenders: Boolean = false
    ): CandidateClassification {
        if (candidate.isRedacted) {
            return CandidateClassification(
                outcome = CandidateFilterOutcome.REDACTED,
                detectedBank = null,
                detail = candidate.redactionReason ?: "Redacted notification"
            )
        }

        val combined = "${candidate.sender}\n${candidate.subject}\n${candidate.body}"
        val subjectAndBody = "${candidate.subject}\n${candidate.body}"

        val displayNameBank = detectBankDisplayName(candidate.sender)
            ?: detectBankDisplayName(subjectAndBody)
        val detectedBank = displayNameBank
            ?: CampusSmsParser.detectBankName(subjectAndBody, candidate.sender)

        val senderLooksLikeBank = BankEmailSyncConfig.isBankSender(candidate.sender, customSenders) ||
            BankEmailSyncConfig.isBankSender(combined, customSenders) ||
            displayNameBank != null ||
            CampusSmsParser.detectBankName(subjectAndBody, candidate.sender) != null

        val subjectLooksLikeBank = BankEmailSyncConfig.isBankSubject(combined) ||
            hasInrTransactionPattern(subjectAndBody)

        return if (!scanAllSenders) {
            when {
                !senderLooksLikeBank -> CandidateClassification(
                    outcome = CandidateFilterOutcome.FILTERED_SENDER,
                    detectedBank = null,
                    detail = "non-bank sender (${candidate.styleTag})"
                )
                !subjectLooksLikeBank -> CandidateClassification(
                    outcome = CandidateFilterOutcome.FILTERED_SUBJECT,
                    detectedBank = detectedBank,
                    detail = "${detectedBank ?: "Bank"}: non-txn (${candidate.styleTag})"
                )
                else -> CandidateClassification(
                    outcome = CandidateFilterOutcome.ACCEPTED,
                    detectedBank = detectedBank ?: "Bank",
                    detail = "${detectedBank ?: "Bank"} (${candidate.styleTag})"
                )
            }
        } else {
            if (!senderLooksLikeBank && !subjectLooksLikeBank) {
                CandidateClassification(
                    outcome = CandidateFilterOutcome.FILTERED_SUBJECT,
                    detectedBank = null,
                    detail = "non-txn (${candidate.styleTag})"
                )
            } else {
                CandidateClassification(
                    outcome = CandidateFilterOutcome.ACCEPTED,
                    detectedBank = detectedBank ?: "Keyword",
                    detail = "${detectedBank ?: "Keyword"} (${candidate.styleTag})"
                )
            }
        }
    }

    /**
     * Computes a deterministic content-based dedup key (SHA-256 hex) from normalized
     * sender + subject + body, ignoring volatile `postTime` drift.
     */
    fun computeDedupKey(sender: String, subject: String, body: String): String {
        val payload = "${normalizeForHash(sender)}|${normalizeForHash(subject)}|${normalizeForHash(body)}"
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(payload.toByteArray(StandardCharsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Builds a deterministic `sourceId` from the normalized content hash.
     */
    fun computeSourceId(dedupKey: String): String = "gmail_notif_${dedupKey.take(16)}"

    /**
     * Merges ordered text fragments without dropping unique lines or duplicating identical prefixes.
     */
    internal fun mergeUniqueParts(parts: List<String>): String {
        val uniqueLines = mutableListOf<String>()
        for (part in parts) {
            for (rawLine in part.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                val normLine = normalizeForHash(line)

                val duplicateOrSupersetIndex = uniqueLines.indexOfFirst { existing ->
                    val normExisting = normalizeForHash(existing)
                    normExisting == normLine || normExisting.startsWith(normLine)
                }
                if (duplicateOrSupersetIndex >= 0) {
                    continue
                }

                val prefixIndex = uniqueLines.indexOfFirst { existing ->
                    val normExisting = normalizeForHash(existing)
                    normLine.startsWith(normExisting)
                }
                if (prefixIndex >= 0) {
                    uniqueLines[prefixIndex] = line
                } else {
                    uniqueLines.add(line)
                }
            }
        }
        return uniqueLines.joinToString("\n")
    }

    internal fun isRedactedPlaceholder(value: String): Boolean {
        val normalized = normalizeForHash(value)
        if (normalized.isEmpty()) return false
        return REDACTION_PHRASES.any { phrase -> normalized.contains(phrase) }
    }

    internal fun detectBankDisplayName(text: String): String? {
        val lower = text.lowercase(Locale.ROOT)
        for ((pattern, bankName) in BANK_DISPLAY_NAME_PATTERNS) {
            if (lower.contains(pattern)) return bankName
        }
        return null
    }

    internal fun hasInrTransactionPattern(text: String): Boolean {
        return INR_AMOUNT_REGEX.containsMatchIn(text) && TRANSACTION_ACTION_REGEX.containsMatchIn(text)
    }

    private fun buildCandidate(
        sender: String,
        subject: String,
        body: String,
        timestamp: Long,
        styleTag: String
    ): ExtractedNotificationCandidate {
        val cleanSender = sender.trim().ifBlank { "Gmail" }
        val cleanSubject = subject.trim().ifBlank { cleanSender }
        val cleanBody = body.trim().ifBlank { cleanSubject }
        val dedupKey = computeDedupKey(cleanSender, cleanSubject, cleanBody)
        return ExtractedNotificationCandidate(
            sender = cleanSender,
            subject = cleanSubject,
            body = cleanBody,
            timestamp = timestamp,
            dedupKey = dedupKey,
            sourceId = computeSourceId(dedupKey),
            styleTag = styleTag
        )
    }

    private fun buildRedactedCandidate(
        sender: String,
        timestamp: Long,
        reason: String
    ): ExtractedNotificationCandidate {
        val cleanSender = sender.trim().ifBlank { "Gmail" }
        val dedupKey = computeDedupKey(cleanSender, "REDACTED", reason)
        return ExtractedNotificationCandidate(
            sender = cleanSender,
            subject = "REDACTED",
            body = "",
            timestamp = timestamp,
            dedupKey = dedupKey,
            sourceId = computeSourceId(dedupKey),
            styleTag = "REDACTED",
            isRedacted = true,
            redactionReason = reason
        )
    }

    private fun selectBestSender(title: String, titleBig: String, subText: String): String {
        val candidates = listOf(titleBig, title).filter { it.isNotBlank() && !isGenericGmailTitle(it) }
        val withEmail = candidates.firstOrNull { it.contains("@") }
        if (withEmail != null) return withEmail
        val longest = candidates.maxByOrNull { it.length }
        if (longest != null) return longest
        if (subText.isNotBlank() && !isPersonalEmailAddress(subText)) return subText
        return titleBig.ifBlank { title }.ifBlank { "Gmail" }
    }

    private fun splitInboxSummaryLine(line: String, fallbackSender: String): Pair<String, String> {
        val multiSpaceMatch = Regex("""^(.{2,45}?)(?:\s{2,}|\t|\s[•·|]\s)(.+)$""").find(line)
        if (multiSpaceMatch != null) {
            val left = multiSpaceMatch.groupValues[1].trim()
            val right = multiSpaceMatch.groupValues[2].trim()
            if (left.isNotBlank() && right.isNotBlank()) {
                return left to right
            }
        }

        val colonIndex = line.indexOf(':')
        if (colonIndex in 2..45) {
            val left = line.substring(0, colonIndex).trim()
            val right = line.substring(colonIndex + 1).trim()
            val leftLooksLikeSender = left.contains("@") ||
                detectBankDisplayName(left) != null ||
                left.split(Regex("\\s+")).size <= 4
            val leftIsAlertPrefix = left.equals("alert", ignoreCase = true) ||
                left.equals("transaction alert", ignoreCase = true) ||
                left.equals("txn alert", ignoreCase = true)
            if (leftLooksLikeSender && !leftIsAlertPrefix && right.isNotBlank()) {
                return left to right
            }
        }

        val bankInLine = detectBankDisplayName(line)
        val sender = if (isGenericGmailTitle(fallbackSender) && bankInLine != null) {
            bankInLine
        } else {
            fallbackSender
        }
        return sender to line
    }

    private fun isGenericGmailTitle(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        return GENERIC_GMAIL_TITLE_PATTERNS.any { it.matches(trimmed) }
    }

    private fun isSummaryFooterLine(line: String): Boolean {
        val trimmed = line.trim()
        return SUMMARY_FOOTER_PATTERNS.any { it.matches(trimmed) }
    }

    private fun isPersonalEmailAddress(value: String): Boolean {
        val lower = value.lowercase(Locale.ROOT).trim()
        return PERSONAL_EMAIL_DOMAINS.any { lower.endsWith(it) || lower.contains("$it>") || lower.contains("$it ") }
    }

    private fun firstNonBlankLine(text: String): String? {
        return text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    }

    private fun containsNormalized(haystack: String, needle: String): Boolean {
        val h = normalizeForHash(haystack)
        val n = normalizeForHash(needle)
        return n.isNotEmpty() && h.contains(n)
    }

    private fun normalizeForHash(value: String): String {
        return value.lowercase(Locale.ROOT)
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
