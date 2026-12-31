package com.example.running.domain.payment.service

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.controller.dto.ItemOwnership
import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.service.AvatarEquipmentDatabaseTest
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.avatar.service.ItemPurchaseService
import com.example.running.domain.avatar.service.ItemService
import com.example.running.domain.avatar.controller.dto.ItemPaymentRequest
import com.example.running.domain.avatar.enums.ItemPaymentMethod
import com.example.running.domain.wallet.service.PaidCurrencyService
import com.example.running.domain.payment.adapter.LocalPaidCurrencyGrant
import com.example.running.domain.payment.adapter.LocalAvatarInventory
import com.example.running.domain.payment.adapter.LocalPaymentProductCatalog
import com.example.running.domain.payment.adapter.LocalPaymentUserAdapter
import com.example.running.domain.payment.config.PaymentProperties
import com.example.running.domain.payment.config.StoreContext
import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.PurchaseStatus.*
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.enums.StorePlatformCode.GOOGLE_PLAY
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.model.StoreEvent
import com.example.running.domain.payment.model.VerifiedPurchase
import com.example.running.domain.payment.port.PaymentProductCatalog
import com.example.running.domain.payment.port.PaymentUserPort
import com.example.running.domain.payment.repository.BillingAccountRepository
import com.example.running.domain.payment.repository.BillingPurchaseRepository
import com.example.running.domain.payment.scheduler.PurchaseReconciliationScheduler
import com.example.running.domain.payment.service.dto.AvailableStoreProductDto
import com.example.running.domain.payment.store.ApplePurchaseVerifier
import com.example.running.domain.payment.store.GooglePurchaseVerifier
import com.example.running.domain.payment.store.StoreVerifierRegistry
import com.example.running.domain.product.repository.ProductRepository
import com.example.running.domain.user.entity.User
import com.example.running.exception.ApiException
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import java.time.Instant
import java.time.LocalDateTime
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.*
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.jdbc.JdbcClientAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate

@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:[0-9]+/test_avatar")
@SpringJUnitConfig(PurchaseDatabaseTest.Config::class)
class PurchaseDatabaseTest @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val items: ItemService,
    private val currency: PaidCurrencyService,
    private val pointPurchase: ItemPurchaseService,
    private val avatars: AvatarService,
    private val accounts: PaymentAccountService,
    private val ledger: PurchaseLedgerService,
    private val service: PurchaseService,
    private val purchases: BillingPurchaseRepository,
    private val inbox: PaymentWebhookInboxService,
    private val cipher: PaymentTokenCipher,
    private val apple: ApplePurchaseVerifier,
    private val google: GooglePurchaseVerifier,
    private val job: PurchaseReconciliationScheduler,
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [ProductRepository::class, BillingPurchaseRepository::class])
    @ImportAutoConfiguration(JdbcClientAutoConfiguration::class)
    @Import(AvatarEquipmentDatabaseTest.Config::class, PaymentAccountService::class,
        BillingAccountRepository::class, LocalPaymentUserAdapter::class,
        LocalPaidCurrencyGrant::class, LocalPaymentProductCatalog::class, LocalAvatarInventory::class, StoreVerifierRegistry::class, PaymentNotificationService::class,
        PurchaseGrantService::class, PurchaseLedgerService::class, PaymentWebhookInboxService::class,
        PurchaseService::class, PurchaseReconciliationScheduler::class)
    class Config {
        @Bean fun store() = StoreContext(PaymentProperties(appId = "test.app"), MockEnvironment())
        @Bean fun cipher() = PaymentTokenCipher(PaymentProperties(
            encryptionKey = Base64.getEncoder().encodeToString(ByteArray(32))))
        @Bean fun apple(): ApplePurchaseVerifier = mock(ApplePurchaseVerifier::class.java).also {
            `when`(it.platform).thenReturn(StorePlatformCode.APP_STORE)
            `when`(it.hasCredentials).thenReturn(true)
        }
        @Bean fun google(): GooglePurchaseVerifier = mock(GooglePurchaseVerifier::class.java).also {
            `when`(it.platform).thenReturn(GOOGLE_PLAY)
            `when`(it.hasCredentials).thenReturn(true)
        }
    }

    @PersistenceContext private lateinit var em: EntityManager
    private val user = User(0)
    private val sku = UUID.randomUUID().toString()
    private val token = UUID.randomUUID().toString()
    private lateinit var uuid: String
    private var item = 0L
    private var product = 0L

    private fun number(sql: String, vararg args: Any) = jdbc.queryForObject(sql, Long::class.java, *args)!!

    @BeforeEach
    fun setup() {
        reset(apple, google)
        `when`(apple.platform).thenReturn(StorePlatformCode.APP_STORE)
        `when`(google.platform).thenReturn(GOOGLE_PLAY)
        tx.executeWithoutResult { em.persist(user) }
        uuid = accounts.getOrCreateAccount(user.id).accountUuid
        item = number("SELECT MIN(id) FROM item WHERE is_active = 1 AND is_default = 0 AND is_free = 1")
        jdbc.update("UPDATE item SET purchase_method = 'CASH', is_free = 0 WHERE id = ?", item)
        jdbc.update("INSERT INTO product (product_code, name, is_enabled) VALUES (?, 'test', 1)", sku)
        product = number("SELECT id FROM product WHERE product_code = ?", sku)
        jdbc.update("INSERT INTO product_item (product_id, item_id) VALUES (?, ?)", product, item)
        jdbc.update("INSERT INTO store_product (product_id, platform_id, app_id, store_sku, is_enabled) VALUES (?, 2, 'test.app', ?, 1)", product, sku)
    }

    @AfterEach
    fun cleanup() {
        tx.executeWithoutResult {
            jdbc.update("UPDATE item SET purchase_method = NULL, paid_currency_price = NULL, is_free = 1 WHERE id = ?", item)
            jdbc.update("DELETE FROM paid_currency_history WHERE user_id = ?", user.id)
            jdbc.update("DELETE FROM billing_webhook_inbox WHERE event_scope = ?", sku)
            jdbc.update("DELETE FROM billing_purchase_grant WHERE purchase_id IN (SELECT id FROM billing_purchase WHERE user_id = ?)", user.id)
            jdbc.update("DELETE FROM billing_purchase_status_history WHERE purchase_id IN (SELECT id FROM billing_purchase WHERE user_id = ?)", user.id)
            jdbc.update("DELETE FROM billing_purchase WHERE user_id = ?", user.id)
            jdbc.update("DELETE FROM billing_account WHERE user_id = ?", user.id)
            jdbc.update("DELETE FROM store_product WHERE product_id = ?", product)
            jdbc.update("DELETE FROM product_item WHERE product_id = ?", product)
            jdbc.update("DELETE FROM product WHERE id = ?", product)
            jdbc.update("DELETE FROM avatar_user_item WHERE avatar_id IN (SELECT id FROM avatar WHERE user_id = ?)", user.id)
            jdbc.update("DELETE FROM avatar WHERE user_id = ?", user.id)
            jdbc.update("DELETE FROM user_point_history WHERE user_id = ?", user.id)
            jdbc.update("DELETE FROM user_point WHERE user_id = ?", user.id)
            jdbc.update("DELETE FROM user_item WHERE user_id = ?", user.id)
            jdbc.update("DELETE FROM user WHERE id = ?", user.id)
        }
    }

    private fun verified(status: PurchaseStatus, key: String = token) =
        VerifiedPurchase(uuid, sku, key, status, Instant.now(), acknowledged = false)

    private fun apply(status: PurchaseStatus, key: String = token) =
        ledger.recordVerifiedPurchase(user.id, GOOGLE_PLAY, verified(status, key), ChangeSource.PURCHASE, ledger.findVersion(GOOGLE_PLAY, key), requiresAcknowledgement = true)

    private fun configureTopUp() {
        jdbc.update("DELETE FROM product_item WHERE product_id = ?", product)
        jdbc.update("UPDATE product SET paid_currency_amount = 100 WHERE id = ?", product)
        jdbc.update("UPDATE item SET purchase_method = 'PAID_CURRENCY', paid_currency_price = 70 WHERE id = ?", item)
    }

    @Test
    fun `top ups are repeatable and a full refund can leave a negative paid balance without revoking items`() {
        configureTopUp()
        assertEquals(100, accounts.getOrCreateAccount(user.id).products.single().paidCurrencyAmount)
        `when`(google.verify(token)).thenReturn(verified(GRANTED), verified(GRANTED).copy(consumed = true))
        repeat(2) { service.verifyAndRecord(user.id, GOOGLE_PLAY, token, sku, ChangeSource.PURCHASE) }
        verify(google, times(1)).consume(sku, token)
        verify(google, never()).acknowledge(sku, token)
        assertEquals(100L, currency.balance(user.id))
        assertTrue(accounts.getOrCreateAccount(user.id).ownedProductCodes.isEmpty())
        val price = ItemPaymentRequest(item, ItemPaymentMethod.PAID_CURRENCY, 70)
        assertFailsWith<ApiException> { pointPurchase.purchase(user.id, listOf(item)) }
        assertFailsWith<ApiException> { pointPurchase.checkout(user.id, listOf(price.copy(price = 1))) }
        assertFailsWith<ApiException> { pointPurchase.checkout(user.id, listOf(price, price)) }
        pointPurchase.checkout(user.id, listOf(price))
        assertEquals(30L, currency.balance(user.id))
        jdbc.update("UPDATE product SET paid_currency_amount = 120 WHERE id = ?", product)
        `when`(google.verify(token)).thenReturn(verified(CANCELED).copy(consumed = true))
        repeat(2) { service.verifyAndRecord(null, GOOGLE_PLAY, token, sku, ChangeSource.NOTIFICATION) }
        assertEquals(-70L, currency.balance(user.id))
        assertEquals(1L, owned())
        tx.executeWithoutResult {
            it.setRollbackOnly()
            val shirt = number("SELECT id FROM item WHERE name = 'New_Cloth_08'")
            jdbc.update("UPDATE item SET purchase_method = 'POINT_OR_PAID_CURRENCY', paid_currency_price = 5 WHERE id = ?", shirt)
            jdbc.update("INSERT INTO user_point(user_id, point) VALUES (?, 5000)", user.id)
            assertTrue(pointPurchase.purchase(user.id, listOf(shirt)))
            assertEquals(-70L, currency.balance(user.id))
        }
        assertEquals(0L, number("SELECT COUNT(*) FROM user_point_history WHERE user_id = ?", user.id))
        apply(GRANTED, "next-$token")
        assertEquals(50L, currency.balance(user.id))
        repeat(2) { apply(GRANTED) }
        assertEquals(150L, currency.balance(user.id))
        assertEquals(5L, number("SELECT COUNT(*) FROM paid_currency_history WHERE user_id = ?", user.id))
    }

    @Test
    fun `unrecognized consumption and incorrect store product types cannot credit a wallet`() {
        configureTopUp()
        `when`(google.verify(token)).thenReturn(verified(GRANTED).copy(consumed = true))
        assertFailsWith<InvalidPurchaseException> {
            service.verifyAndRecord(user.id, GOOGLE_PLAY, token, sku, ChangeSource.PURCHASE)
        }
        jdbc.update("INSERT INTO store_product (product_id, platform_id, app_id, store_sku) VALUES (?, 1, 'test.app', ?)", product, sku)
        `when`(apple.verify(token)).thenReturn(verified(GRANTED), verified(GRANTED).copy(isConsumable = true))
        assertFailsWith<InvalidPurchaseException> {
            service.verifyAndRecord(user.id, StorePlatformCode.APP_STORE, token, sku, ChangeSource.PURCHASE)
        }
        assertEquals(0L, currency.balance(user.id))
        val result = service.verifyAndRecord(user.id, StorePlatformCode.APP_STORE, token, sku, ChangeSource.PURCHASE)
        assertTrue(result.result.isConsumable)
        assertEquals(100L, currency.balance(user.id))
    }

    @Test
    fun `a mixed cart commits both charges or neither`() {
        configureTopUp()
        val shirt = number("SELECT id FROM item WHERE name = 'New_Cloth_08'")
        val points = number("SELECT point FROM item WHERE id = ?", shirt).toInt()
        jdbc.update("INSERT INTO user_point(user_id, point) VALUES (?, ?)", user.id, points)
        val cart = listOf(ItemPaymentRequest(shirt, ItemPaymentMethod.POINT, points),
            ItemPaymentRequest(item, ItemPaymentMethod.PAID_CURRENCY, 70))
        assertFailsWith<ApiException> { pointPurchase.checkout(user.id, cart) }
        assertEquals(0L, owned())
        assertEquals(points.toLong(), number("SELECT point FROM user_point WHERE user_id = ?", user.id))
        apply(GRANTED)
        assertFailsWith<ApiException> { pointPurchase.checkout(user.id, listOf(cart.first().copy(paymentMethod = ItemPaymentMethod.PAID_CURRENCY))) }
        pointPurchase.checkout(user.id, cart)
        assertEquals(2L, owned())
        assertEquals(0L, number("SELECT point FROM user_point WHERE user_id = ?", user.id))
        assertEquals(30L, currency.balance(user.id))
    }

    private fun owned() = number("SELECT COUNT(*) FROM user_item WHERE user_id = ? AND is_enabled = 1", user.id)

    @Test
    fun `concurrent enrollment returns the same account UUID`() {
        jdbc.update("DELETE FROM billing_account WHERE user_id = ?", user.id)
        val workers = Executors.newFixedThreadPool(4)
        val start = CyclicBarrier(4)
        try {
            val requests = List(4) {
                workers.submit<String> {
                    start.await(5, TimeUnit.SECONDS)
                    accounts.getOrCreateAccount(user.id).accountUuid
                }
            }
            val assigned = requests.map { it.get(10, TimeUnit.SECONDS) }.distinct().single()
            assertEquals(assigned, accounts.getOrCreateAccount(user.id).accountUuid)
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun `existing account lookup does not wait on a profile write`() {
        val reader = Executors.newSingleThreadExecutor()
        try {
            tx.executeWithoutResult {
                number("SELECT id FROM user WHERE id = ? FOR UPDATE", user.id)
                val response = reader.submit<String> { accounts.getOrCreateAccount(user.id).accountUuid }
                assertEquals(uuid, response.get(5, TimeUnit.SECONDS))
            }
        } finally {
            reader.shutdownNow()
        }
        jdbc.update("UPDATE user SET is_deleted = 1 WHERE id = ?", user.id)
        assertFailsWith<InvalidPurchaseException> { accounts.getOrCreateAccount(user.id) }
    }

    @Test
    fun `only the launch products map to both development stores and only packs grant golden clothes`() {
        val products = jdbc.query("""
            SELECT p.product_code, p.paid_currency_amount, COUNT(DISTINCT sp.platform_id) AS stores
            FROM product p JOIN store_product sp ON sp.product_id = p.id
            WHERE p.is_enabled AND sp.is_enabled AND sp.app_id = 'com.runtaeho.runtaeho.dev'
            GROUP BY p.id ORDER BY p.product_code
        """) { row, _ ->
            assertEquals(2, row.getInt("stores"))
            row.getString("product_code") to row.getInt("paid_currency_amount")
        }
        assertEquals(listOf("AD_REMOVAL" to 0, "BACKGROUND_HAN_NIGHT" to 0, "STAR_120" to 120,
            "STAR_270" to 270, "STAR_30" to 30, "STAR_810" to 810, "SUPPORTER_PACK" to 0,
            "SUPPORTER_PACK_UPGRADE" to 0), products)
        assertEquals(16L, number("SELECT COUNT(*) FROM store_product WHERE product_id <> ?", product))
        val mappings = jdbc.query("""
            SELECT p.product_code, i.name FROM product_item pi
            JOIN product p ON p.id = pi.product_id JOIN item i ON i.id = pi.item_id
            WHERE p.id <> ? AND i.purchase_method = 'CASH' ORDER BY p.product_code, i.item_type_id
        """, { row, _ -> row.getString(1) to row.getString(2) }, product)
        val clothes = listOf("golden-top", "golden-bottom", "golden-shoes")
        assertEquals(mapOf("BACKGROUND_HAN_NIGHT" to listOf("han-night"),
            "SUPPORTER_PACK" to clothes, "SUPPORTER_PACK_UPGRADE" to clothes),
            mappings.groupBy({ it.first }, { it.second }))
        val backgrounds = items.getCatalogItemPage(user.id, ItemSearchRequest(itemTypeId = 5, language = "ja")).content
        assertEquals(listOf("黄金の漢江", "朝の運動場", "雪の丘", "桜の散歩道", "いちごの配達路", "ヒーローシティ",
            "漢江の夜景", "月明かりの波紋"), backgrounds.map { it.displayName })
        assertEquals((1..8).map { "BG$it" }, backgrounds.map { it.catalogNumber })
        assertTrue(backgrounds.none { it.isFree || it.isOwnedByUser })
        assertEquals(13L, number("SELECT COUNT(*) FROM item WHERE paid_currency_price = 30"))
    }

    private fun mapSupporterProducts() {
        jdbc.update("""
            INSERT INTO store_product (product_id, platform_id, app_id, store_sku, is_enabled)
            SELECT id, 2, 'test.app', product_code, 1 FROM product
            WHERE product_code IN ('AD_REMOVAL', 'SUPPORTER_PACK', 'SUPPORTER_PACK_UPGRADE')
        """)
    }

    private fun recordProduct(code: String, status: PurchaseStatus) {
        val purchase = verified(status, code).copy(sku = code)
        ledger.recordVerifiedPurchase(user.id, GOOGLE_PLAY, purchase, ChangeSource.RESTORE,
            ledger.findVersion(GOOGLE_PLAY, code), requiresAcknowledgement = true)
    }

    private fun supporterOffers() = accounts.getOrCreateAccount(user.id).products
        .filterNot { it.storeSku == sku }.map { it.productCode }.toSet()

    @Test
    fun `ad removal requires a grant for this user and store environment`() {
        tx.executeWithoutResult {
            it.setRollbackOnly()
            mapSupporterProducts()
            recordProduct("AD_REMOVAL", PENDING)
            assertFalse(accounts.getEntitlements(user.id).isAdFree)
            recordProduct("AD_REMOVAL", GRANTED)
            assertTrue(accounts.getEntitlements(user.id).isAdFree)
            assertFalse(accounts.getEntitlements(user.id + 1).isAdFree)
            jdbc.update("UPDATE billing_purchase SET environment = 'PRODUCTION' WHERE user_id = ?", user.id)
            assertFalse(accounts.getEntitlements(user.id).isAdFree)
        }
    }

    @Test
    fun `ad removal switches to upgrade and each refund revokes only its own benefit`() {
        tx.executeWithoutResult {
            it.setRollbackOnly()
            mapSupporterProducts()
            assertEquals(setOf("AD_REMOVAL", "SUPPORTER_PACK"), supporterOffers())
            assertFalse(accounts.getEntitlements(user.id).isAdFree)
            recordProduct("AD_REMOVAL", GRANTED)
            assertTrue(accounts.getEntitlements(user.id).isAdFree)
            assertTrue(accounts.getOrCreateAccount(user.id).isAdFree)
            assertEquals(setOf("SUPPORTER_PACK_UPGRADE"), supporterOffers())
            assertEquals(0L, owned())
            recordProduct("SUPPORTER_PACK_UPGRADE", GRANTED)
            assertTrue(supporterOffers().isEmpty())
            assertEquals(3L, owned())
            recordProduct("SUPPORTER_PACK_UPGRADE", CANCELED)
            assertEquals(0L, owned())
            assertEquals(setOf("SUPPORTER_PACK_UPGRADE"), supporterOffers())
            recordProduct("SUPPORTER_PACK_UPGRADE", GRANTED)
            recordProduct("AD_REMOVAL", CANCELED)
            assertFalse(accounts.getEntitlements(user.id).isAdFree)
            assertEquals(setOf("AD_REMOVAL"), supporterOffers())
            recordProduct("SUPPORTER_PACK_UPGRADE", CANCELED)
            assertEquals(0L, owned())
            recordProduct("SUPPORTER_PACK_UPGRADE", GRANTED)
            assertEquals(3L, owned())
            recordProduct("AD_REMOVAL", GRANTED)
            assertTrue(supporterOffers().isEmpty())
        }
    }

    @Test
    fun `direct upgrade proof without a paid ad removal never issues clothes`() {
        tx.executeWithoutResult {
            it.setRollbackOnly()
            mapSupporterProducts()
            assertEquals(setOf("AD_REMOVAL", "SUPPORTER_PACK"), supporterOffers())
            assertFailsWith<InvalidPurchaseException> { recordProduct("SUPPORTER_PACK_UPGRADE", GRANTED) }
            assertEquals(0L, owned())
        }
    }

    @Test
    fun `a later ad removal cannot validate an earlier upgrade`() {
        tx.executeWithoutResult {
            it.setRollbackOnly()
            mapSupporterProducts()
            recordProduct("AD_REMOVAL", GRANTED)
            val earlier = verified(GRANTED).copy(sku = "SUPPORTER_PACK_UPGRADE", purchasedAt = Instant.now().minusSeconds(60))
            assertFailsWith<InvalidPurchaseException> {
                ledger.recordVerifiedPurchase(user.id, GOOGLE_PLAY, earlier, ChangeSource.PURCHASE, null, true)
            }
        }
    }

    @Test
    fun `each store listing contains only its own ordered items and a disabled draft stays hidden`() {
        tx.executeWithoutResult {
            it.setRollbackOnly()
            val other = number("SELECT MAX(id) FROM item WHERE item_type_id BETWEEN 1 AND 4 AND is_active = 1")
            jdbc.update("INSERT INTO product_item (product_id, item_id) VALUES (?, ?)", product, other)
            jdbc.update("UPDATE item SET purchase_method = 'CASH', is_free = 0 WHERE id = ?", other)
            val pack = number("SELECT id FROM product WHERE product_code = 'SUPPORTER_PACK'")
            jdbc.update("""
                INSERT INTO store_product (product_id, platform_id, app_id, store_sku, is_enabled)
                VALUES (?, 2, 'test.app', 'test.pack', 1)
            """, pack)
            jdbc.update("UPDATE product SET is_enabled = 0 WHERE id = ?", pack)
            assertEquals(listOf(item, other), accounts.getOrCreateAccount(user.id).products.single().itemIds)
            jdbc.update("UPDATE product SET is_enabled = 1 WHERE id = ?", pack)
            assertEquals(listOf(
                AvailableStoreProductDto(GOOGLE_PLAY, "test.pack", "SUPPORTER_PACK", "태호군 서포터 팩",
                    listOf("golden-top", "golden-bottom", "golden-shoes").map { name ->
                        number("SELECT id FROM item WHERE name = ?", name)
                    }),
                AvailableStoreProductDto(GOOGLE_PLAY, sku, sku, "test", listOf(item, other)),
            ), accounts.getOrCreateAccount(user.id).products)
        }
    }

    @Test
    fun `cash and dual price backgrounds use separate purchase paths`() {
        val cash = number("SELECT id FROM item WHERE name = 'han-night'")
        val either = number("SELECT id FROM item WHERE name = 'hero-city'")
        val available = items.getPurchasableItems(listOf(either)).single()
        assertEquals(1000, available.point)
        assertEquals(30, available.paidCurrencyPrice)
        assertFailsWith<ApiException> { items.getPurchasableItems(listOf(cash)) }
    }

    @Test
    fun `the full pack hides both alternatives and refunds independently of the night background`() {
        val pack = "SUPPORTER_PACK"
        val background = "BACKGROUND_HAN_NIGHT"
        tx.executeWithoutResult {
            it.setRollbackOnly()
            mapSupporterProducts()
            jdbc.update("""
                INSERT INTO store_product (product_id, platform_id, app_id, store_sku)
                SELECT id, 2, 'test.app', product_code FROM product WHERE product_code = ?
            """, background)
            val backgroundId = number("SELECT id FROM item WHERE name = 'han-night'")
            fun ownedBackgrounds() = items.getCatalogItemPage(user.id,
                ItemSearchRequest(itemTypeId = 5, ownership = ItemOwnership.OWNED)).content.map { it.id }
            recordProduct(pack, GRANTED)
            assertTrue(accounts.getEntitlements(user.id).isAdFree)
            assertTrue(supporterOffers().isEmpty())
            assertTrue(ownedBackgrounds().isEmpty())
            assertEquals(3L, owned())
            val progress = items.getCatalogProgress(user.id)
            recordProduct(background, GRANTED)
            assertEquals(listOf(backgroundId), ownedBackgrounds())
            val after = items.getCatalogProgress(user.id)
            assertEquals(progress.totalCount, after.totalCount)
            assertEquals(progress.ownedCount, after.ownedCount)
            assertTrue(items.getDressingItemPage(user.id, ItemSearchRequest(size = 100)).content.none { it.id == backgroundId })
            recordProduct(pack, CANCELED)
            assertFalse(accounts.getEntitlements(user.id).isAdFree)
            assertEquals(listOf(background), accounts.getOrCreateAccount(user.id).ownedProductCodes)
            assertEquals(setOf("AD_REMOVAL", pack), supporterOffers())
            assertEquals(1L, owned())
            recordProduct(background, CANCELED)
            assertTrue(ownedBackgrounds().isEmpty())
            assertEquals(0L, owned())
            recordProduct(background, GRANTED)
            assertEquals(listOf(backgroundId), ownedBackgrounds())
            assertEquals(4L, number("SELECT COUNT(*) FROM user_item WHERE user_id = ?", user.id))
        }
    }

    @Test
    fun `a cash background cannot be bought or saved as a clothing slot`() {
        val background = number("SELECT id FROM item WHERE name = 'han-night'")
        assertFailsWith<ApiException> { items.getPurchasableItems(listOf(background)) }
        jdbc.update("INSERT INTO user_item (user_id, item_id, is_enabled) VALUES (?, ?, 1)", user.id, background)
        jdbc.update("INSERT INTO avatar (user_id, is_main, order_index) VALUES (?, 1, 0)", user.id)
        val avatar = number("SELECT id FROM avatar WHERE user_id = ?", user.id)
        assertFailsWith<ApiException> { avatars.put(user.id, avatar, listOf(background), null) }
        assertEquals(0L, number("SELECT COUNT(*) FROM avatar_user_item WHERE avatar_id = ?", avatar))
    }

    @Test
    fun `account is stable and sale windows never block existing ownership`() {
        val me = accounts.getOrCreateAccount(user.id)
        assertEquals(uuid, me.accountUuid)
        assertEquals(listOf(AvailableStoreProductDto(GOOGLE_PLAY, sku, sku, "test", listOf(item))), me.products)
        assertFailsWith<ApiException> { items.getPurchasableItems(listOf(item)) }
        jdbc.update("UPDATE product SET end_datetime = UTC_TIMESTAMP(3) WHERE id = ?", product)
        assertTrue(accounts.getOrCreateAccount(user.id).products.isEmpty())
        apply(GRANTED)
        jdbc.update("UPDATE store_product SET is_enabled = 0 WHERE product_id = ?", product)
        apply(GRANTED)
        assertEquals(listOf(sku), accounts.getOrCreateAccount(user.id).ownedProductCodes)
        assertEquals(1L, owned())
        assertEquals(0L, number("SELECT COUNT(*) FROM user_point_history WHERE user_id = ?", user.id))
    }

    @Test
    fun `dressing shows product items only while owned and keeps catalog progress intact`() {
        val all = ItemSearchRequest(size = 100)
        val progress = items.getCatalogProgress(user.id)
        val entries = items.getCatalogItemPage(user.id, all).content
        val catalog = entries.filterNot { it.name in setOf("golden-top", "golden-bottom", "golden-shoes") }.map { it.id }
        assertTrue(item in catalog)
        fun dressing(request: ItemSearchRequest) = items.getDressingItemPage(user.id, request).content.map { it.id }

        assertEquals(catalog - item, dressing(all))
        assertEquals(catalog - item, dressing(ItemSearchRequest(size = 100, excludeMyItems = true)))
        assertEquals(catalog - item, dressing(ItemSearchRequest(size = 100, ownership = ItemOwnership.UNOWNED)))
        val before = catalog.indexOf(item)
        val page = items.getDressingItemPage(user.id, ItemSearchRequest(size = before + 1))
        assertEquals((catalog - item).take(before + 1), page.content.map { it.id })
        assertTrue(page.hasNext)
        assertEquals(catalog[before + 1], page.cursor)

        apply(GRANTED)
        assertEquals(catalog, dressing(all))
        assertEquals(listOf(item), dressing(ItemSearchRequest(ownership = ItemOwnership.OWNED)))
        assertEquals(progress.ownedCount + 1, items.getCatalogProgress(user.id).ownedCount)
        apply(CANCELED)
        assertEquals(catalog - item, dressing(all))
        val refunded = items.getCatalogProgress(user.id)
        assertEquals(progress.totalCount, refunded.totalCount)
        assertEquals(progress.ownedCount, refunded.ownedCount)
        assertEquals(entries.map { it.id }, items.getCatalogItemPage(user.id, all).content.map { it.id })
    }

    @Test
    fun `a mixed points checkout cannot buy a product item even after delisting`() {
        jdbc.update("UPDATE product SET is_enabled = 0 WHERE id = ?", product)
        jdbc.update("INSERT INTO user_point (user_id, point) VALUES (?, 100000)", user.id)
        val other = number("SELECT MIN(id) FROM item WHERE is_active = 1 AND point > 0 AND id <> ?", item)
        assertFailsWith<ApiException> { pointPurchase.purchase(user.id, listOf(other, item)) }
        assertEquals(100000L, number("SELECT point FROM user_point WHERE user_id = ?", user.id))
        assertEquals(0L, number("SELECT COUNT(*) FROM user_point_history WHERE user_id = ?", user.id))
        assertEquals(0L, owned())
    }

    @Test
    fun `one unsupported or inactive item hides a bundle without blocking existing ownership`() {
        apply(GRANTED)
        val previous = RequestContextHolder.getRequestAttributes()
        try {
            tx.executeWithoutResult { txStatus ->
                txStatus.setRollbackOnly()
                val shoe = number("SELECT COALESCE(MAX(id), 0) FROM item WHERE name = ?", AvatarAssets.DEFAULT_SHOE)
                val second = if (shoe != 0L) shoe else {
                    val id = number("SELECT MAX(id) FROM item WHERE item_type_id BETWEEN 1 AND 4 AND is_active = 1")
                    jdbc.update("UPDATE item SET name = ? WHERE id = ?", AvatarAssets.DEFAULT_SHOE, id)
                    id
                }
                jdbc.update("INSERT INTO product_item (product_id, item_id) VALUES (?, ?)", product, second)
                jdbc.update("UPDATE item SET purchase_method = 'CASH', is_free = 0 WHERE id = ?", second)
                fun accountFor(assets: String) = MockHttpServletRequest().run {
                    addHeader("X-Avatar-Assets", assets)
                    RequestContextHolder.setRequestAttributes(ServletRequestAttributes(this))
                    accounts.getOrCreateAccount(user.id)
                }
                val legacy = accountFor("sprout-11")
                assertTrue(legacy.products.isEmpty())
                assertEquals(listOf(sku), legacy.ownedProductCodes)
                assertEquals(sku, accountFor("sprout-11-shoes").products.single().storeSku)
                jdbc.update("UPDATE item SET is_active = 0 WHERE id = ?", second)
                assertTrue(accountFor("sprout-11-shoes").products.isEmpty())
            }
        } finally {
            RequestContextHolder.setRequestAttributes(previous)
        }
    }

    @Test
    fun `missing store credentials preserve ownership without enrolling new members`(
        @Autowired users: PaymentUserPort,
        @Autowired repository: BillingAccountRepository,
        @Autowired products: PaymentProductCatalog,
    ) {
        val offline = PaymentAccountService(users, repository, products, StoreVerifierRegistry(emptyList()))
        apply(GRANTED)
        tx.executeWithoutResult { transaction ->
            val me = offline.getOrCreateAccount(user.id)
            assertTrue(me.products.isEmpty())
            assertEquals(listOf(sku), me.ownedProductCodes)

            val other = User(0)
            em.persist(other)
            em.flush()
            assertFailsWith<StoreUnavailableException> { offline.getOrCreateAccount(other.id) }
            assertNull(repository.findAccountUuid(other.id))
            transaction.setRollbackOnly()
        }
    }

    @Test
    fun `duplicate requests grant once and stale verified data cannot undo a refund`() {
        val workers = Executors.newFixedThreadPool(4)
        val barrier = CyclicBarrier(4)
        val ids = try {
            List(4) {
                workers.submit<Long> {
                    barrier.await(5, TimeUnit.SECONDS)
                    ledger.recordVerifiedPurchase(user.id, GOOGLE_PLAY, verified(GRANTED), ChangeSource.RESTORE, null, requiresAcknowledgement = true).id
                }
            }.map { it.get(10, TimeUnit.SECONDS) }.distinct()
        } finally { workers.shutdownNow() }
        val id = ids.single()
        assertEquals(1L, owned())
        assertEquals(1L, number("SELECT COUNT(*) FROM billing_purchase_grant WHERE purchase_id = ?", id))
        val version = purchases.findByKeyHash(GOOGLE_PLAY, cipher.hash(token))!!.version
        assertEquals(REVOKED, apply(CANCELED).result.status)
        assertFailsWith<StoreUnavailableException> { ledger.recordVerifiedPurchase(user.id, GOOGLE_PLAY, verified(GRANTED), ChangeSource.RESTORE, version, requiresAcknowledgement = true) }
        assertEquals(0L, owned())
        assertEquals(listOf("GRANTED", "REVOKED"), jdbc.queryForList(
            "SELECT status FROM billing_purchase_status_history WHERE purchase_id = ? ORDER BY id", String::class.java, id))
    }

    @Test
    fun `pending is not granted and withdrawing or changing user cannot transfer a purchase`() {
        apply(PENDING)
        assertEquals(0L, owned())
        assertFailsWith<InvalidPurchaseException> { ledger.recordVerifiedPurchase(user.id + 1, GOOGLE_PLAY, verified(GRANTED), ChangeSource.PURCHASE, 1, requiresAcknowledgement = true) }
        jdbc.update("UPDATE user SET is_deleted = 1 WHERE id = ?", user.id)
        assertFailsWith<InvalidPurchaseException> { apply(GRANTED) }
        assertEquals(PENDING, purchases.findByKeyHash(GOOGLE_PLAY, cipher.hash(token))!!.status)
    }

    @Test
    fun `refund never removes prior nonbilling ownership`() {
        jdbc.update("INSERT INTO user_item (user_id, item_id, is_enabled) VALUES (?, ?, 1)", user.id, item)
        val id = apply(GRANTED).id
        assertEquals(1L, number("SELECT COUNT(*) FROM billing_purchase_grant WHERE purchase_id = ? AND user_item_id IS NULL", id))
        apply(CANCELED)
        assertEquals(1L, owned())
    }

    @Test
    fun `a permanent purchase and an unexpired grant equip once and survive a refund until expiry`() {
        jdbc.update("INSERT INTO avatar (user_id, is_main, order_index) VALUES (?, 1, 1)", user.id)
        val avatar = number("SELECT id FROM avatar WHERE user_id = ?", user.id)
        jdbc.update("""
            INSERT INTO user_item (user_id, item_id, is_enabled, expire_datetime)
            VALUES (?, ?, 1, CURRENT_TIMESTAMP + INTERVAL 1 DAY)
        """, user.id, item)

        avatars.put(user.id, avatar, listOf(item), null)
        apply(GRANTED)
        assertEquals(2L, owned())
        assertNull(avatars.getMainAvatar(user.id).nextExpiryInMs)
        assertEquals(1, avatars.put(user.id, avatar, listOf(item), null).avatarItemDtoList.size)
        assertNull(avatars.getMainAvatar(user.id).nextExpiryInMs)
        apply(CANCELED)
        val remaining = avatars.getMainAvatar(user.id)
        assertEquals(listOf(item), remaining.avatarItemDtoList.map { it.itemId })
        assertTrue(requireNotNull(remaining.nextExpiryInMs) > 0)
        assertEquals(1L, owned())
        assertEquals(1L, items.getCatalogProgress(user.id).ownedCount)
    }

    @Test
    fun `last refund removes equipment and reversal uses original snapshot`() {
        apply(GRANTED)
        apply(GRANTED, "other-$token")
        jdbc.update("INSERT INTO avatar (user_id, is_main, order_index) VALUES (?, 1, 1)", user.id)
        val avatar = number("SELECT id FROM avatar WHERE user_id = ?", user.id)
        avatars.put(user.id, avatar, listOf(item), null)
        apply(CANCELED)
        assertEquals(1L, owned())
        assertEquals(1L, number("SELECT COUNT(*) FROM avatar_user_item WHERE avatar_id = ?", avatar))
        apply(CANCELED, "other-$token")
        assertEquals(0L, owned())
        assertTrue(avatars.getMainAvatar(user.id).avatarItemDtoList.isEmpty())
        assertFailsWith<ApiException> { avatars.put(user.id, avatar, listOf(item), null) }
        jdbc.update("DELETE FROM product_item WHERE product_id = ?", product)
        apply(GRANTED)
        assertEquals(1L, owned())
        assertEquals(1, avatars.put(user.id, avatar, listOf(item), null).avatarItemDtoList.size)
    }

    @Test
    fun `a second verification cannot take over an outstanding acknowledgement`() {
        val first = apply(GRANTED)
        val replay = apply(GRANTED)
        assertTrue(first.needsAcknowledgement)
        assertFalse(replay.needsAcknowledgement)
        assertEquals(first.version, replay.version)

        ledger.markAcknowledged(first)
        assertNotNull(purchases.findByKeyHash(GOOGLE_PLAY, cipher.hash(token))!!.acknowledgedDatetime)
        assertEquals(1L, owned())
    }

    @Test
    fun `server notifications are deduplicated retried and approved outside the grant transaction`() {
        val event = StoreEvent(GOOGLE_PLAY, sku, "1", "ONE_TIME_PRODUCT", Instant.now(), token)
        inbox.receive(event)
        inbox.receive(event)
        assertEquals(1L, number("SELECT COUNT(*) FROM billing_webhook_inbox WHERE event_scope = ? AND payload_encrypted <> ?", sku, token))
        `when`(google.verify(token)).thenThrow(IllegalStateException()).thenReturn(verified(GRANTED))
        doAnswer {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
            assertEquals(1L, owned())
            throw IllegalStateException()
        }.`when`(google).acknowledge(sku, token)
        job.processNotifications()
        assertEquals(0L, owned())
        jdbc.update("UPDATE billing_webhook_inbox SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE event_scope = ?", sku)
        job.processNotifications()
        assertEquals(1L, number("SELECT COUNT(*) FROM billing_webhook_inbox WHERE event_scope = ? AND processing_status = 'COMPLETED' AND payload_encrypted IS NULL", sku))
        assertNull(purchases.findByKeyHash(GOOGLE_PLAY, cipher.hash(token))!!.acknowledgedDatetime)
        assertEquals(1L, purchases.findPendingAcknowledgements(GOOGLE_PLAY).count)
        assertEquals(1L, number("SELECT retry_count FROM billing_purchase WHERE user_id = ?", user.id))
        doNothing().`when`(google).acknowledge(sku, token)
        jdbc.update("UPDATE billing_purchase SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE user_id = ?", user.id)
        job.reconcilePurchases()
        assertNotNull(purchases.findByKeyHash(GOOGLE_PLAY, cipher.hash(token))!!.acknowledgedDatetime)
        assertEquals(0L, purchases.findPendingAcknowledgements(GOOGLE_PLAY).count)
        verify(google, times(2)).acknowledge(sku, token)
        assertEquals(1L, owned())
    }

    @Test
    fun `monitoring uses store purchase time and only counts notifications still failing`() {
        val purchasedAt = Instant.parse("2026-01-01T04:05:06Z")
        ledger.recordVerifiedPurchase(user.id, GOOGLE_PLAY, verified(GRANTED).copy(purchasedAt = purchasedAt),
            ChangeSource.PURCHASE, null, requiresAcknowledgement = true)
        inbox.receive(StoreEvent(GOOGLE_PLAY, sku, "1", "ONE_TIME_PRODUCT", Instant.now(), token))
        `when`(google.verify(token)).thenThrow(IllegalStateException(token)).thenReturn(verified(GRANTED))
        job.processNotifications()

        val logger = LoggerFactory.getLogger(PurchaseReconciliationScheduler::class.java) as Logger
        val events = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(events)
        try {
            job.reportProcessingDelays()
            val messages = events.list.map { it.formattedMessage }
            assertTrue(messages.any { "GOOGLE_PLAY" in it && "oldestPurchase=$purchasedAt" in it })
            assertTrue(messages.any { "GOOGLE_PLAY" in it && "failedWebhooks=1" in it })
            assertTrue(messages.none { token in it || sku in it || "APP_STORE" in it })

            jdbc.update("UPDATE billing_webhook_inbox SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE event_scope = ?", sku)
            job.processNotifications()
            events.list.clear()
            job.reportProcessingDelays()
            assertTrue(events.list.any { "pendingAcknowledgements=1" in it.formattedMessage })
            assertTrue(events.list.none { "failedWebhooks" in it.formattedMessage })
            verify(google, never()).acknowledge(sku, token)

            jdbc.update("UPDATE billing_purchase SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE user_id = ?", user.id)
            job.reconcilePurchases()
            verify(google, times(1)).acknowledge(sku, token)
            events.list.clear()
            job.reportProcessingDelays()
            assertTrue(events.list.isEmpty())
        } finally {
            logger.detachAppender(events)
            events.stop()
        }
    }

    @Test
    fun `a failed grant rolls back purchase status history and ownership together`() {
        assertFailsWith<IllegalStateException> {
            tx.executeWithoutResult {
                apply(GRANTED)
                assertEquals(1L, owned())
                error("failed before commit")
            }
        }
        assertNull(purchases.findByKeyHash(GOOGLE_PLAY, cipher.hash(token)))
        assertEquals(0L, owned())
    }

    @Test
    fun `wrong store sku cannot authorize a payment`() {
        `when`(google.verify(token)).thenReturn(verified(GRANTED))
        assertFailsWith<InvalidPurchaseException> { service.verifyAndRecord(user.id, GOOGLE_PLAY, token, "wrong", ChangeSource.PURCHASE) }
        assertNull(purchases.findByKeyHash(GOOGLE_PLAY, cipher.hash(token)))
        verify(google, never()).acknowledge(sku, token)
    }

    @Test
    fun `Apple restoration verifies original transaction and keeps its own grant alongside Play`() {
        jdbc.update("INSERT INTO store_product (product_id, platform_id, app_id, store_sku) VALUES (?, 1, 'test.app', ?)", product, sku)
        val platform = StorePlatformCode.APP_STORE
        fun applePurchase(id: String, status: PurchaseStatus) =
            VerifiedPurchase(uuid, sku, "123", status, Instant.now(), transactionId = id)
        `when`(apple.verify("456")).thenReturn(applePurchase("456", GRANTED))
        `when`(apple.verify("123")).thenReturn(applePurchase("123", GRANTED), applePurchase("123", REVOKED))
        val id = service.verifyAndRecord(user.id, platform, "456", sku, ChangeSource.RESTORE).id
        assertEquals("456", jdbc.queryForObject("SELECT store_transaction_id FROM billing_purchase WHERE id = ?", String::class.java, id))
        apply(GRANTED, "123")
        assertEquals(1L, owned())
        assertEquals(id, service.verifyAndRecord(null, platform, "123", null, ChangeSource.NOTIFICATION).id)
        assertEquals(1L, owned())
        apply(CANCELED, "123")
        assertEquals(0L, owned())
    }

    @Test
    fun `two workers verify an overdue purchase only once without holding a transaction`() {
        val id = apply(GRANTED).id
        jdbc.update("UPDATE billing_purchase SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE id = ?", id)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        `when`(google.verify(token)).thenAnswer {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
            started.countDown()
            assertTrue(release.await(10, TimeUnit.SECONDS))
            verified(GRANTED)
        }
        val workers = Executors.newFixedThreadPool(2)
        try {
            val first = workers.submit { job.reconcilePurchases() }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val second = workers.submit { job.reconcilePurchases() }
            try {
                second.get(5, TimeUnit.SECONDS)
            } finally {
                release.countDown()
                first.get(5, TimeUnit.SECONDS)
            }
            verify(google, times(1)).verify(token)
            assertEquals(1L, owned())
        } finally {
            release.countDown()
            workers.shutdownNow()
        }
    }

    @Test
    fun `expired purchase claim cannot postpone its successor or undo a refund`() {
        val id = apply(GRANTED).id
        val expire = "UPDATE billing_purchase SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE id = ?"
        jdbc.update(expire, id)
        val first = assertNotNull(ledger.claimNextPurchase(GOOGLE_PLAY))
        assertNull(ledger.claimNextPurchase(GOOGLE_PLAY))
        jdbc.update(expire, id)
        val next = assertNotNull(ledger.claimNextPurchase(GOOGLE_PLAY))
        assertTrue(next.version > first.version)
        purchases.rescheduleAfterFailure(id, first.version, delaySeconds = 0)
        assertNull(ledger.claimNextPurchase(GOOGLE_PLAY))
        apply(CANCELED)
        assertFailsWith<StoreUnavailableException> {
            ledger.recordVerifiedPurchase(null, GOOGLE_PLAY, verified(GRANTED), ChangeSource.RECONCILIATION,
                first.version, requiresAcknowledgement = true)
        }
        assertEquals(0L, owned())
    }

    @Test
    fun `an Apple worker leaves Play notifications and overdue purchases untouched`() {
        inbox.receive(StoreEvent(GOOGLE_PLAY, sku, "3", "ONE_TIME_PRODUCT", Instant.now(), token))
        val id = apply(GRANTED).id
        jdbc.update("UPDATE billing_purchase SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE id = ?", id)
        assertNull(inbox.claimNextEvent(StorePlatformCode.APP_STORE))
        assertNull(ledger.claimNextPurchase(StorePlatformCode.APP_STORE))
        assertEquals(1, inbox.claimNextEvent(GOOGLE_PLAY)?.retryCount)
        assertEquals(id, ledger.claimNextPurchase(GOOGLE_PLAY)?.id)
    }

    @Test
    fun `locked purchases and webhook events do not block the next worker`() {
        val first = apply(GRANTED).id
        val second = apply(GRANTED, "other-$token").id
        jdbc.update("UPDATE billing_purchase SET next_retry_datetime = UTC_TIMESTAMP(3) WHERE user_id = ?", user.id)
        for (id in listOf("1", "2")) {
            inbox.receive(StoreEvent(GOOGLE_PLAY, sku, id, "ONE_TIME_PRODUCT", Instant.now(), token))
        }

        val firstEvent = number("SELECT MIN(id) FROM billing_webhook_inbox WHERE event_scope = ?", sku)
        val worker = Executors.newSingleThreadExecutor()
        try {
            tx.executeWithoutResult {
                number("SELECT id FROM billing_purchase WHERE id = ? FOR UPDATE", first)
                number("SELECT id FROM billing_webhook_inbox WHERE id = ? FOR UPDATE", firstEvent)
                val purchase = worker.submit<Long?> { ledger.claimNextPurchase(GOOGLE_PLAY)?.id }
                assertEquals(second, purchase.get(5, TimeUnit.SECONDS))
                val event = worker.submit<String?> { inbox.claimNextEvent(GOOGLE_PLAY)?.externalEventId }
                assertEquals("2", event.get(5, TimeUnit.SECONDS))
            }
            assertEquals(first, ledger.claimNextPurchase(GOOGLE_PLAY)?.id)
            assertEquals("1", inbox.claimNextEvent(GOOGLE_PLAY)?.externalEventId)
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun `ignored notifications retain the original UTC event time and cannot be requeued by duplicates`() {
        val time = Instant.parse("2026-01-01T08:01:02.123Z")
        inbox.receive(StoreEvent(GOOGLE_PLAY, sku, "1", "IGNORED", time, null))
        inbox.receive(StoreEvent(GOOGLE_PLAY, sku, "1", "ONE_TIME_PRODUCT", Instant.now(), token))
        assertNull(inbox.claimNextEvent(GOOGLE_PLAY))
        val stored = jdbc.queryForObject("""
            SELECT event_datetime FROM billing_webhook_inbox
            WHERE event_scope = ? AND processing_status = 'IGNORED' AND payload_encrypted IS NULL
                AND processed_datetime IS NOT NULL AND next_retry_datetime IS NULL
        """, LocalDateTime::class.java, sku)
        assertEquals(LocalDateTime.parse("2026-01-01T08:01:02.123"), stored)
    }

    @Test
    fun `an expired webhook lease is reclaimed and a delayed worker cannot change its result`() {
        inbox.receive(StoreEvent(GOOGLE_PLAY, sku, "2", "ONE_TIME_PRODUCT", Instant.now(), token))
        val first = inbox.claimNextEvent(GOOGLE_PLAY)!!
        assertNull(inbox.claimNextEvent(GOOGLE_PLAY))
        jdbc.update("UPDATE billing_webhook_inbox SET lock_expire_datetime = UTC_TIMESTAMP(3) WHERE id = ?", first.id)
        val second = inbox.claimNextEvent(GOOGLE_PLAY)!!
        val id = apply(GRANTED).id
        inbox.complete(second, id)
        inbox.reschedule(first)
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT processing_status FROM billing_webhook_inbox WHERE id = ?", String::class.java, first.id))
    }

    @Test
    fun `all new items in a bundle are linked to their own grant and revoked together`() {
        val other = number("SELECT MAX(id) FROM item WHERE item_type_id BETWEEN 1 AND 4 AND is_active = 1 AND is_default = 0")
        jdbc.update("INSERT INTO product_item (product_id, item_id) VALUES (?, ?)", product, other)
        val id = apply(GRANTED).id
        assertEquals(2L, number("""
            SELECT COUNT(*) FROM billing_purchase_grant g
            JOIN user_item ui ON ui.id = g.user_item_id AND ui.item_id = g.item_id
            WHERE g.purchase_id = ? AND ui.user_id = ? AND ui.is_enabled = 1
        """, id, user.id))
        apply(CANCELED)
        assertEquals(0L, owned())
    }

    @Test
    fun `mixed bundle reuses the paid item and never revokes the independently owned item`() {
        val other = number("SELECT MAX(id) FROM item WHERE item_type_id BETWEEN 1 AND 4 AND is_active = 1 AND is_default = 0")
        jdbc.update("INSERT INTO product_item (product_id, item_id) VALUES (?, ?)", product, other)
        jdbc.update("INSERT INTO user_item (user_id, item_id, is_enabled) VALUES (?, ?, 1)", user.id, other)
        apply(GRANTED)
        assertEquals(2L, owned())
        apply(CANCELED)
        assertEquals(1L, owned())
        apply(GRANTED, "again-$token")
        assertEquals(2L, owned())
        assertEquals(2L, number("SELECT COUNT(*) FROM user_item WHERE user_id = ?", user.id))
    }
}
