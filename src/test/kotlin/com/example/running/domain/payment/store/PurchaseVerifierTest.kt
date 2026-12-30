package com.example.running.domain.payment.store

import com.apple.itunes.storekit.client.AppStoreServerAPIClient
import com.apple.itunes.storekit.model.Environment
import com.apple.itunes.storekit.model.InAppOwnershipType
import com.apple.itunes.storekit.model.JWSTransactionDecodedPayload
import com.apple.itunes.storekit.model.Type
import com.example.running.domain.payment.config.PaymentProperties
import com.example.running.domain.payment.config.StoreContext
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.service.PaymentTokenCipher
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.google.api.services.androidpublisher.model.*
import java.math.BigDecimal
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.mock.env.MockEnvironment

class PurchaseVerifierTest {
    private val properties = PaymentProperties(appId = "test.app")
    private val store = StoreContext(properties, MockEnvironment())
    private val apple = ApplePurchaseVerifier(properties, store)
    private val mapper = jacksonObjectMapper()
    private val google = GooglePurchaseVerifier(properties, store, mapper)
    private val uuid = UUID.randomUUID()

    private fun transaction() = JWSTransactionDecodedPayload()
        .bundleId("test.app").environment(Environment.SANDBOX).appAccountToken(uuid)
        .quantity(1).type(Type.NON_CONSUMABLE).inAppOwnershipType(InAppOwnershipType.PURCHASED)
        .transactionId("2").originalTransactionId("1").productId("sku").purchaseDate(123L)
        .currency("USD").price(1990L)

    @Test
    fun `Apple binds app environment type and account to the original transaction`() {
        val result = apple.decode(transaction(), "2")
        assertEquals("1", result.key)
        assertEquals(uuid.toString(), result.accountUuid)
        assertEquals(BigDecimal("1.990"), result.amount)
        assertEquals(PurchaseStatus.REVOKED, apple.decode(transaction().revocationDate(234L), "2").status)
        assertFailsWith<InvalidPurchaseException> { apple.decode(transaction().environment(Environment.PRODUCTION), "2") }
        assertFailsWith<InvalidPurchaseException> { apple.decode(transaction().bundleId("wrong"), "2") }
        val consumable = apple.decode(transaction().type(Type.CONSUMABLE), "2")
        assertEquals(true, consumable.isConsumable)
        assertEquals("2", consumable.key)
        assertFailsWith<InvalidPurchaseException> { apple.decode(transaction().type(null), "2") }
        assertFailsWith<InvalidPurchaseException> { apple.decode(transaction().appAccountToken(null), "2") }
        assertFailsWith<InvalidPurchaseException> { apple.decode(transaction(), "1") }
    }

    @Test
    fun `bad request and missing store purchase are invalid but throttling and server errors can retry`() {
        assertIs<InvalidPurchaseException>(purchaseLookupFailure(400))
        assertIs<InvalidPurchaseException>(purchaseLookupFailure(404))
        assertIs<StoreUnavailableException>(purchaseLookupFailure(429))
        assertIs<StoreUnavailableException>(purchaseLookupFailure(503))
    }

    private fun purchase(state: String) = ProductPurchaseV2()
        .setProductLineItem(listOf(ProductLineItem().setProductId("sku")))
        .setTestPurchaseContext(TestPurchaseContext()).setObfuscatedExternalAccountId(uuid.toString())
        .setPurchaseCompletionTime("2026-01-01T00:00:00Z")
        .setPurchaseStateContext(PurchaseStateContext().setPurchaseState(state))

    @Test
    fun `Play separates license tests and production and checks state and quantity`() {
        val prod = GooglePurchaseVerifier(properties,
            StoreContext(properties, MockEnvironment().apply { setActiveProfiles("production") }), mapper)
        assertFailsWith<InvalidPurchaseException> { prod.decode(purchase("PURCHASED"), "token") }
        assertFailsWith<InvalidPurchaseException> { google.decode(purchase("PURCHASED").setTestPurchaseContext(null), "token") }
        assertEquals(PurchaseStatus.PENDING, google.decode(purchase("PENDING"), "token").status)
        assertEquals(PurchaseStatus.CANCELED, google.decode(purchase("CANCELLED"), "token").status)
        val confirmed = google.decode(purchase("PURCHASED").setOrderId("order"), "token")
        assertEquals("token", confirmed.key)
        assertEquals("order", confirmed.orderId)
        assertFailsWith<InvalidPurchaseException> { google.decode(purchase("UNKNOWN"), "token") }
        assertFailsWith<InvalidPurchaseException> { google.decode(purchase("PURCHASED").setObfuscatedExternalAccountId(null), "token") }
        val multiple = purchase("PURCHASED")
        multiple.productLineItem.single().productOfferDetails = ProductOfferDetails().setQuantity(2)
        assertFailsWith<InvalidPurchaseException> { google.decode(multiple, "token") }
    }

    @Test
    fun `notification rejects wrong package and missing credentials and handles voided one time orders`() {
        fun message(app: String) = mapper.valueToTree<com.fasterxml.jackson.databind.JsonNode>(mapOf(
            "messageId" to "123", "data" to Base64.getEncoder().encodeToString(
                """{"packageName":"$app","eventTimeMillis":"1","voidedPurchaseNotification":{"productType":2,"purchaseToken":"proof"}}""".toByteArray())))
        assertEquals("proof", google.decodeMessage(message("test.app")).proof)
        assertFailsWith<InvalidPurchaseException> { google.decodeMessage(message("wrong")) }
        assertFailsWith<InvalidPurchaseException> { google.verifyNotification(null, message("test.app")) }
    }

    @Test
    fun `encrypted purchase keys cannot be moved between rows`() {
        val cipher = PaymentTokenCipher(PaymentProperties(
            encryptionKey = Base64.getEncoder().encodeToString(ByteArray(32))))
        val sealed = cipher.encrypt("token", "purchase:1")
        assertNotEquals(sealed, cipher.encrypt("token", "purchase:1"))
        assertEquals(43, cipher.hash("token").length)
        assertEquals("token", cipher.decrypt(sealed, "purchase:1"))
        assertFails { cipher.decrypt(sealed, "purchase:2") }
    }

    @Test
    fun `Apple SDK loads and rejects a forged notification without contacting the store`(@TempDir dir: java.nio.file.Path) {
        AppStoreServerAPIClient({ "unused" }, Environment.SANDBOX)
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        trust.init(null as java.security.KeyStore?)
        val certificate = trust.trustManagers.filterIsInstance<X509TrustManager>().first().acceptedIssuers.first()
        val path = Files.write(dir.resolve("test.cer"), certificate.encoded)
        val config = PaymentProperties(appId = "test.app",
            apple = PaymentProperties.Apple(rootCertificatePaths = listOf(path.toString())))
        val verifier = ApplePurchaseVerifier(config, store)
        assertFailsWith<InvalidPurchaseException> { verifier.verifyNotification(null, mapper.createObjectNode().put("signedPayload", "eyJhbGciOiJub25lIn0.e30.")) }
    }
}
