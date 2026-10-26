package com.munshi_ai.data.seed

import com.munshi_ai.data.repository.MunshiRepository

object DataSeeder {
    /** Set to false to disable all sample-data seeding. */
    const val ENABLED = true

    fun seedAll(repo: MunshiRepository) {
        if (!ENABLED) return
        CustomerSeeder.seedIfEmpty(repo)
        ProductSeeder.seedIfEmpty(repo)
        TransactionSeeder.seedIfEmpty(repo)
    }
}