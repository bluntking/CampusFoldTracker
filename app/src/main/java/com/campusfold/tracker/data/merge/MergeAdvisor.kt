package com.campusfold.tracker.data.merge

interface MergeAdvisor {
    fun isAiAvailable(): Boolean
    suspend fun judgeDuplicateAccounts(
        nameA: String,
        bankA: String,
        last4A: String,
        nameB: String,
        bankB: String,
        last4B: String
    ): Boolean
}
