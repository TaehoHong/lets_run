package com.example.running.domain.payment.store

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.StoreUnavailableException
import org.springframework.stereotype.Component

@Component
class StoreVerifierRegistry(verifiers: List<StoreVerifier>) {
    private val byPlatform = verifiers.associateBy { it.platform }
        .also { require(it.size == verifiers.size) { "Duplicate store verifier" } }
        .filterValues { it.hasCredentials }

    val platforms = byPlatform.keys
    val acknowledgementPlatforms = byPlatform.filterValues { it is PurchaseAcknowledger }.keys

    fun get(platform: StorePlatformCode): StoreVerifier =
        byPlatform[platform] ?: throw StoreUnavailableException()
}
