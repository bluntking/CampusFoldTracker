package com.campusfold.tracker.data.resolver

import com.campusfold.tracker.data.entity.AccountType

data class FallbackAccountIdentification(
    val bankName: String,
    val accountLast4: String,
    val accountType: AccountType,
    val confidence: Float = 0.70f
)

interface EntityFallbackAdvisor {
    val modelConfidenceCap: Float
    fun isAiAvailable(): Boolean
    suspend fun identifyAccount(rawText: String): FallbackAccountIdentification?
    suspend fun categorizeVendor(merchant: String, existingCategories: List<String>): String?
}
