package com.campusfold.tracker.statement

/**
 * RFC-4180-safe CSV/TSV/semicolon-separated tokenizer.
 *
 * Handles:
 * - UTF-8 BOM stripping (\uFEFF)
 * - CRLF, LF, and CR line endings
 * - Quoted fields containing embedded delimiters or newlines
 * - Escaped double quotes ("")
 * - Automatic delimiter detection (comma vs tab vs semicolon), including files
 *   with single-column preamble metadata rows before the actual header table.
 */
object CsvTokenizer {

    private const val BOM = '\uFEFF'
    private val CANDIDATE_DELIMITERS = charArrayOf(',', '\t', ';')

    fun stripBom(content: String): String =
        if (content.startsWith(BOM)) content.substring(1) else content

    fun detectDelimiter(content: String): Char {
        val cleaned = stripBom(content)
        val sampleLines = cleaned
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .filter { it.isNotBlank() }
            .take(40)

        if (sampleLines.isEmpty()) return ','

        var bestDelimiter = ','
        var bestScore = -1

        for (delimiter in CANDIDATE_DELIMITERS) {
            val counts = sampleLines.map { countUnquotedOccurrences(it, delimiter) }
            val multiColCounts = counts.filter { it >= 2 }
            if (multiColCounts.isEmpty()) {
                val singleColHits = counts.count { it == 1 }
                if (singleColHits > 0 && bestScore < singleColHits) {
                    bestScore = singleColHits
                    bestDelimiter = delimiter
                }
                continue
            }
            // Prefer the delimiter that yields the most consistent multi-column rows.
            val mostCommon = multiColCounts.groupingBy { it }.eachCount().maxByOrNull { it.value }
            val consistency = mostCommon?.value ?: 0
            val colBonus = (mostCommon?.key ?: 0).coerceAtMost(12)
            val score = consistency * 100 + multiColCounts.size * 10 + colBonus
            if (score > bestScore) {
                bestScore = score
                bestDelimiter = delimiter
            }
        }
        return bestDelimiter
    }

    fun parse(content: String, delimiter: Char? = null): List<List<String>> {
        val cleaned = stripBom(content)
        if (cleaned.isBlank()) return emptyList()
        val resolvedDelimiter = delimiter ?: detectDelimiter(cleaned)
        return parseWithDelimiter(cleaned, resolvedDelimiter)
    }

    fun parseWithDelimiter(content: String, delimiter: Char): List<List<String>> {
        val cleaned = stripBom(content)
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val currentField = StringBuilder()

        var inQuotes = false
        var fieldWasQuoted = false
        var i = 0
        val len = cleaned.length

        while (i < len) {
            val ch = cleaned[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && cleaned[i + 1] == '"') {
                        currentField.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                        i++
                        continue
                    }
                } else {
                    currentField.append(ch)
                    i++
                    continue
                }
            } else {
                when (ch) {
                    '"' -> {
                        if (currentField.isEmpty() || currentField.all { it == ' ' || it == '\t' }) {
                            currentField.clear()
                            inQuotes = true
                            fieldWasQuoted = true
                        } else {
                            currentField.append(ch)
                        }
                    }
                    delimiter -> {
                        currentRow.add(currentField.toString().trim())
                        currentField.clear()
                        fieldWasQuoted = false
                    }
                    '\r' -> {
                        if (i + 1 < len && cleaned[i + 1] == '\n') {
                            i++
                        }
                        currentRow.add(currentField.toString().trim())
                        currentField.clear()
                        if (currentRow.any { it.isNotEmpty() } || fieldWasQuoted) {
                            rows.add(currentRow.toList())
                        }
                        currentRow.clear()
                        fieldWasQuoted = false
                    }
                    '\n' -> {
                        currentRow.add(currentField.toString().trim())
                        currentField.clear()
                        if (currentRow.any { it.isNotEmpty() } || fieldWasQuoted) {
                            rows.add(currentRow.toList())
                        }
                        currentRow.clear()
                        fieldWasQuoted = false
                    }
                    else -> {
                        currentField.append(ch)
                    }
                }
                i++
            }
        }

        // Flush final field / row
        if (currentField.isNotEmpty() || currentRow.isNotEmpty() || fieldWasQuoted) {
            currentRow.add(currentField.toString().trim())
            if (currentRow.any { it.isNotEmpty() } || fieldWasQuoted) {
                rows.add(currentRow.toList())
            }
        }

        return rows
    }

    private fun countUnquotedOccurrences(line: String, target: Char): Int {
        var inQuotes = false
        var count = 0
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    i += 2
                    continue
                }
                inQuotes = !inQuotes
            } else if (!inQuotes && ch == target) {
                count++
            }
            i++
        }
        return count
    }
}
