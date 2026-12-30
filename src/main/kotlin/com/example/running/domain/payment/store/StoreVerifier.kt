package com.example.running.domain.payment.store

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.model.StoreEvent
import com.example.running.domain.payment.model.VerifiedPurchase
import com.fasterxml.jackson.databind.JsonNode
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.http.HttpStatus

interface StoreVerifier {
    val platform: StorePlatformCode
    val hasCredentials: Boolean

    fun verify(proof: String): VerifiedPurchase
    fun verifyNotification(authorization: String?, body: JsonNode): StoreEvent
}

interface PurchaseAcknowledger {
    fun consume(sku: String, token: String)
    fun acknowledge(sku: String, token: String)
}

internal val numericStoreIdPattern = Regex("[0-9]{1,64}")

internal fun purchaseLookupFailure(statusCode: Int) = when (HttpStatus.resolve(statusCode)) {
    HttpStatus.BAD_REQUEST, HttpStatus.NOT_FOUND -> InvalidPurchaseException()
    else -> StoreUnavailableException()
}

internal fun StorePlatformCode.canInitialize(initialize: () -> Unit): Boolean = try {
    initialize()
    true
} catch (error: Exception) {
    KotlinLogging.logger {}.warn { "Store credentials rejected, platform=$this, type=${error.javaClass.simpleName}" }
    false
}
