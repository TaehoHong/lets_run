package com.example.running.domain.payment.store

import com.example.running.domain.payment.config.PaymentProperties
import com.example.running.domain.payment.config.StoreContext
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.model.StoreEvent
import com.example.running.domain.payment.model.VerifiedPurchase
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier
import com.google.api.client.http.HttpResponseException
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.androidpublisher.AndroidPublisher
import com.google.api.services.androidpublisher.AndroidPublisherScopes
import com.google.api.services.androidpublisher.model.ProductPurchaseV2
import com.google.api.services.androidpublisher.model.ProductPurchasesAcknowledgeRequest
import com.google.auth.http.HttpCredentialsAdapter
import com.google.auth.oauth2.ServiceAccountCredentials
import java.io.File
import java.time.Instant
import java.util.Base64
import org.springframework.stereotype.Component

private const val CONNECT_TIMEOUT_MS = 5_000
private const val READ_TIMEOUT_MS = 10_000
private const val ONE_TIME_PRODUCT_TYPE = 2
private const val BEARER_PREFIX = "Bearer "

@Component
class GooglePurchaseVerifier(
    properties: PaymentProperties,
    private val store: StoreContext,
    private val mapper: ObjectMapper,
) : StoreVerifier, PurchaseAcknowledger {
    private val config = properties.google
    override val platform = StorePlatformCode.GOOGLE_PLAY
    private val transport = NetHttpTransport()
    private val json = GsonFactory.getDefaultInstance()
    private val publisher by lazy {
        val credentials = File(config.credentialsPath).inputStream().use { ServiceAccountCredentials.fromStream(it) }
            .createScoped(listOf(AndroidPublisherScopes.ANDROIDPUBLISHER))
        val auth = HttpCredentialsAdapter(credentials)
        AndroidPublisher.Builder(transport, json) { request ->
            auth.initialize(request)
            request.isLoggingEnabled = false
            request.connectTimeout = CONNECT_TIMEOUT_MS
            request.readTimeout = READ_TIMEOUT_MS
        }.setApplicationName("RunTaeho").build()
    }
    private val tokens by lazy {
        GoogleIdTokenVerifier.Builder(transport, json).setAudience(listOf(config.audience)).build()
    }

    override val hasCredentials = store.hasCredentials && File(config.credentialsPath).isFile &&
        platform.canInitialize {
            publisher
        }

    override fun verify(proof: String): VerifiedPurchase {
        val token = proof
        val purchase = try {
            publisher.purchases().productsv2().getproductpurchasev2(store.appId, token).execute()
        } catch (e: HttpResponseException) {
            throw purchaseLookupFailure(e.statusCode)
        }
        return decode(purchase, token)
    }

    internal fun decode(purchase: ProductPurchaseV2, token: String): VerifiedPurchase {
        if ((purchase.testPurchaseContext != null) == store.production) throw InvalidPurchaseException()
        val line = purchase.productLineItem?.singleOrNull() ?: throw InvalidPurchaseException()
        val offer = line.productOfferDetails
        if ((offer?.quantity ?: 1) != 1 || offer?.rentOfferDetails != null) throw InvalidPurchaseException()
        val status = when (purchase.purchaseStateContext?.purchaseState) {
            "PURCHASED" -> PurchaseStatus.GRANTED
            "PENDING" -> PurchaseStatus.PENDING
            "CANCELLED" -> PurchaseStatus.CANCELED
            else -> throw InvalidPurchaseException()
        }
        val purchasedAt = purchase.purchaseCompletionTime?.let(Instant::parse)
        if (status == PurchaseStatus.GRANTED && purchasedAt == null) throw InvalidPurchaseException()
        return VerifiedPurchase(
            accountUuid = purchase.obfuscatedExternalAccountId ?: throw InvalidPurchaseException(),
            sku = line.productId ?: throw InvalidPurchaseException(),
            key = token,
            orderId = purchase.orderId,
            status = status,
            purchasedAt = purchasedAt,
            consumed = offer?.consumptionState == "CONSUMPTION_STATE_CONSUMED",
            acknowledged = purchase.acknowledgementState == "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"
        )
    }

    override fun consume(sku: String, token: String) {
        publisher.purchases().products().consume(store.appId, sku, token).execute()
    }

    override fun acknowledge(sku: String, token: String) {
        publisher.purchases().products().acknowledge(store.appId, sku, token,
            ProductPurchasesAcknowledgeRequest()).execute()
    }

    override fun verifyNotification(authorization: String?, body: JsonNode): StoreEvent {
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) throw InvalidPurchaseException()
        if (config.audience.isBlank() || config.serviceAccountEmail.isBlank() ||
            config.topic.isBlank() || config.subscription.isBlank()
        ) throw StoreUnavailableException()
        val identity = try {
            tokens.verify(authorization.removePrefix(BEARER_PREFIX))?.payload
        } catch (_: IllegalArgumentException) {
            throw InvalidPurchaseException()
        }
        if (identity?.email != config.serviceAccountEmail || identity.emailVerified != true ||
            body.path("subscription").asText() != config.subscription) throw InvalidPurchaseException()
        return decodeMessage(body.path("message"))
    }

    internal fun decodeMessage(message: JsonNode): StoreEvent {
        val id = message.path("messageId").asText().takeIf(numericStoreIdPattern::matches)
            ?: throw InvalidPurchaseException()
        val data = mapper.readTree(Base64.getDecoder().decode(message.path("data").asText()))
        if (data.path("packageName").asText() != store.appId) throw InvalidPurchaseException()
        val oneTime = data.get("oneTimeProductNotification")
        val voided = data.get("voidedPurchaseNotification")?.takeIf { it.path("productType").asInt() == ONE_TIME_PRODUCT_TYPE }
        val type = when {
            voided != null -> "VOIDED_PURCHASE"
            oneTime != null -> "ONE_TIME_PRODUCT"
            else -> "IGNORED"
        }
        val proof = (oneTime ?: voided)?.let { it.get("purchaseToken")?.textValue() ?: throw InvalidPurchaseException() }
        val time = data.path("eventTimeMillis").asText().toLongOrNull() ?: throw InvalidPurchaseException()
        return StoreEvent(platform, config.topic, id, type, Instant.ofEpochMilli(time), proof)
    }
}
