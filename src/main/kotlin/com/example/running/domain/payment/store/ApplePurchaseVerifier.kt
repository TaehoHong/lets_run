package com.example.running.domain.payment.store

import com.apple.itunes.storekit.client.APIException
import com.apple.itunes.storekit.client.AppStoreServerAPIClient
import com.apple.itunes.storekit.model.*
import com.apple.itunes.storekit.verification.SignedDataVerifier
import com.apple.itunes.storekit.verification.VerificationException
import com.apple.itunes.storekit.verification.VerificationStatus
import com.example.running.domain.payment.config.PaymentProperties
import com.example.running.domain.payment.config.StoreContext
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.model.StoreEvent
import com.example.running.domain.payment.model.VerifiedPurchase
import com.fasterxml.jackson.databind.JsonNode
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import org.springframework.stereotype.Component

private const val APPLE_PRICE_SCALE = 3
private val purchaseNotifications = setOf(
    NotificationTypeV2.ONE_TIME_CHARGE, NotificationTypeV2.REFUND,
    NotificationTypeV2.REFUND_REVERSED, NotificationTypeV2.REVOKE
)

@Component
class ApplePurchaseVerifier(properties: PaymentProperties, private val store: StoreContext) : StoreVerifier {
    private val config = properties.apple
    override val platform = StorePlatformCode.APP_STORE
    private val environment = if (store.production) Environment.PRODUCTION else Environment.SANDBOX
    private val client by lazy {
        AppStoreServerAPIClient(File(config.signingKeyPath).readText(), config.keyId,
            config.issuerId, store.appId, environment)
    }
    private val verifier by lazy {
        val roots = config.rootCertificatePaths.map { File(it).readBytes().inputStream() }.toSet()
        SignedDataVerifier(roots, store.appId, config.appAppleId, environment, true)
    }

    override val hasCredentials = store.hasCredentials && config.issuerId.isNotBlank() &&
        config.keyId.isNotBlank() && File(config.signingKeyPath).isFile &&
        config.rootCertificatePaths.isNotEmpty() && config.rootCertificatePaths.all { File(it).isFile } &&
        (!store.production || config.appAppleId != null) &&
        platform.canInitialize {
            client
            verifier
        }

    override fun verify(proof: String): VerifiedPurchase {
        val transactionId = proof
        if (!transactionId.matches(numericStoreIdPattern)) throw InvalidPurchaseException()
        val signed = try {
            client.getTransactionInfo(transactionId).signedTransactionInfo
        } catch (e: APIException) {
            throw purchaseLookupFailure(e.httpStatusCode)
        }
        return decode(verifier.verifyAndDecodeTransaction(signed), transactionId)
    }

    internal fun decode(tx: JWSTransactionDecodedPayload, requestedId: String): VerifiedPurchase {
        val consumable = tx.type == Type.CONSUMABLE
        if (tx.bundleId != store.appId || tx.environment != environment || tx.transactionId != requestedId ||
            (!consumable && tx.type != Type.NON_CONSUMABLE) || tx.inAppOwnershipType != InAppOwnershipType.PURCHASED ||
            tx.quantity != 1 || tx.originalTransactionId.isNullOrBlank() || tx.productId.isNullOrBlank()
        ) throw InvalidPurchaseException()
        val amount = tx.price?.takeIf { tx.currency != null }?.let { BigDecimal.valueOf(it, APPLE_PRICE_SCALE) }
        return VerifiedPurchase(
            accountUuid = tx.appAccountToken?.toString() ?: throw InvalidPurchaseException(),
            sku = tx.productId,
            key = if (consumable) tx.transactionId else tx.originalTransactionId,
            isConsumable = consumable,
            transactionId = tx.transactionId,
            status = if (tx.revocationDate == null) PurchaseStatus.GRANTED else PurchaseStatus.REVOKED,
            purchasedAt = Instant.ofEpochMilli(tx.originalPurchaseDate ?: tx.purchaseDate ?: throw InvalidPurchaseException()),
            amount = amount,
            currency = if (amount != null) tx.currency else null
        )
    }

    override fun verifyNotification(authorization: String?, body: JsonNode): StoreEvent {
        val signedPayload = body.get("signedPayload")?.textValue()?.takeIf { it.isNotBlank() }
            ?: throw InvalidPurchaseException()
        try {
            val event = verifier.verifyAndDecodeNotification(signedPayload)
            val type = event.rawNotificationType ?: throw InvalidPurchaseException()
            val proof = if (event.notificationType in purchaseNotifications) {
                val signed = event.data?.signedTransactionInfo ?: throw InvalidPurchaseException()
                verifier.verifyAndDecodeTransaction(signed).transactionId ?: throw InvalidPurchaseException()
            } else null
            return StoreEvent(platform, "${store.appId}:$environment",
                event.notificationUUID ?: throw InvalidPurchaseException(), type,
                Instant.ofEpochMilli(event.signedDate ?: throw InvalidPurchaseException()), proof)
        } catch (e: VerificationException) {
            if (e.status == VerificationStatus.RETRYABLE_VERIFICATION_FAILURE) throw StoreUnavailableException()
            throw InvalidPurchaseException()
        }
    }
}
