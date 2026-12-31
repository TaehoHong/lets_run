package com.example.running.domain.avatar.service

import com.example.running.domain.app.repository.AppVersionRepository
import com.example.running.domain.app.service.AppVersionService
import com.example.running.domain.avatar.controller.ItemCatalogController
import com.example.running.domain.avatar.controller.ItemController
import com.example.running.domain.avatar.controller.AvatarController
import com.example.running.domain.avatar.controller.UserItemController
import com.example.running.domain.avatar.repository.AvatarRepository
import com.example.running.domain.avatar.repository.AvatarUserItemQueryRepository
import com.example.running.domain.avatar.repository.ItemCatalogRepository
import com.example.running.domain.point.repository.UserPointRepository
import com.example.running.domain.point.service.UserPointHistoryService
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.point.service.dto.PointUsageDto
import com.example.running.domain.point.enums.PointTypeName
import com.example.running.exception.ApiException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertFailsWith
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.entity.UserAccount
import com.example.running.domain.user.repository.QUserRepositoryImpl
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.wallet.repository.PaidCurrencyHistoryRepository
import com.example.running.domain.avatar.controller.dto.ItemPaymentRequest
import com.example.running.domain.avatar.enums.ItemPaymentMethod
import com.example.running.domain.wallet.controller.PaidCurrencyController
import com.example.running.domain.wallet.service.PaidCurrencyService
import com.example.running.exception.ControllerAdvice
import com.example.running.security.vo.AuthenticationVo
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.PersistenceContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.TransactionTemplate

// Opt in only against an isolated, disposable copy of the local catalog.
@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:[0-9]+/test_avatar")
@SpringJUnitConfig(AvatarEquipmentDatabaseTest.Config::class)
class AvatarEquipmentDatabaseTest @Autowired constructor(
    private val queries: JPAQueryFactory,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val service: AvatarService,
    private val purchase: ItemPurchaseService,
    private val points: UserPointService,
    controller: AvatarController,
    purchases: UserItemController,
    currency: PaidCurrencyService,
    items: ItemService,
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [AvatarRepository::class, UserPointRepository::class, AppVersionRepository::class,
        PaidCurrencyHistoryRepository::class, UserRepository::class])
    @EnableTransactionManagement
    @Import(PaidCurrencyService::class, AppVersionService::class, UserItemController::class, ItemPurchaseService::class, UserPointService::class,
        UserPointHistoryService::class, AvatarController::class, AvatarService::class, AvatarUserItemService::class, UserItemService::class,
        ItemService::class, AvatarUserItemQueryRepository::class, ItemCatalogRepository::class)
    class Config {
        @Bean fun source() = IsolatedCatalogDatabase.source
        @Bean fun jdbc() = JdbcTemplate(source())
        @Bean fun named() = NamedParameterJdbcTemplate(source())
        @Bean fun entityManagerFactory() = LocalContainerEntityManagerFactoryBean().apply {
            dataSource = source()
            setPackagesToScan("com.example.running.domain")
            jpaVendorAdapter = HibernateJpaVendorAdapter()
            setJpaPropertyMap(mapOf("hibernate.hbm2ddl.auto" to "none", "hibernate.jdbc.time_zone" to "UTC",
                "hibernate.physical_naming_strategy" to "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"))
        }
        @Bean fun transactionManager(factory: EntityManagerFactory) = JpaTransactionManager(factory)
        @Bean fun transaction(manager: JpaTransactionManager) = TransactionTemplate(manager)
        @Bean fun queries(em: EntityManager) = JPAQueryFactory(em)
    }

    @PersistenceContext private lateinit var em: EntityManager
    private val mvc = MockMvcBuilders.standaloneSetup(controller, purchases, PaidCurrencyController(currency),
        ItemController(items), ItemCatalogController(items))
        .defaultRequest<StandaloneMockMvcBuilder>(get("/").header("X-App-Platform", "IOS").header("X-App-Version", "1.17.0"))
        .setControllerAdvice(ControllerAdvice()).build()
    private val me = User(0)
    private val other = User(0)
    private var avatar = 0L
    private val split by lazy { jdbc.queryForObject("SELECT COUNT(*) FROM item WHERE name = 'New_Shoe_02'", Int::class.java) == 1 }
    private val defaults get() = if (split) 4 else 3
    private val shoes get() = if (split) setOf("New_Shoe_02") else emptySet()
    private val client get() = if (split) "sprout-11-shoes" else "sprout-11"

    @BeforeEach
    fun setup() {
        tx.executeWithoutResult {
            em.persist(other)
            em.persist(me)
            service.createDefault(me.id)
            service.createDefault(other.id)
        }
        avatar = service.getMainAvatar(me.id).id
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken("runner", null).apply {
            details = AuthenticationVo(me.id)
        }
    }

    @AfterEach
    fun cleanup() {
        SecurityContextHolder.clearContext()
        tx.executeWithoutResult {
            jdbc.update("DELETE FROM avatar_user_item WHERE avatar_id IN (SELECT id FROM avatar WHERE user_id IN (?, ?))", me.id, other.id)
            jdbc.update("DELETE FROM avatar WHERE user_id IN (?, ?)", me.id, other.id)
            jdbc.update("DELETE FROM paid_currency_history WHERE user_id=?", me.id)
            jdbc.update("DELETE FROM user_item WHERE user_id IN (?, ?)", me.id, other.id)
            jdbc.update("DELETE FROM user_point_history WHERE user_id=?", me.id)
            jdbc.update("DELETE FROM user_point WHERE user_id=?", me.id)
            jdbc.update("DELETE FROM user_account WHERE user_id=?", me.id)
            jdbc.update("DELETE FROM user WHERE id IN (?, ?)", me.id, other.id)
        }
    }

    private fun item(name: String) = jdbc.queryForObject("SELECT id FROM item WHERE name = ?", Long::class.java, name)!!

    @Test
    fun `new avatars follow active defaults while existing gear and unambiguous legacy choices stay put`() {
        tx.executeWithoutResult { transaction ->
            transaction.setRollbackOnly()
            jdbc.update("UPDATE item SET is_active=0 WHERE name='Normal_Hair9'")
            jdbc.update("UPDATE item SET is_default=1 WHERE name IN ('Normal_Hair1','New_Cloth_01')")
            val signup = User(0)
            em.persist(signup)
            service.createDefault(signup.id)
            em.flush()
            fun equipped(userId: Long) = jdbc.queryForList("""
                SELECT i.name FROM item i JOIN user_item ui ON ui.item_id=i.id
                JOIN avatar_user_item ai ON ai.user_item_id=ui.id WHERE ui.user_id=? ORDER BY i.item_type_id
            """.trimIndent(), String::class.java, userId)
            assertEquals(listOf("Normal_Hair1", "New_Cloth_10", "New_Pant_02") + shoes, equipped(signup.id))
            assertEquals(listOf("Normal_Hair9", "New_Cloth_10", "New_Pant_02") + shoes, equipped(me.id))
        }
    }

    @Test
    fun `replace keeps only my copy of a shared item and the dye survives a fresh read`() {
        tx.executeWithoutResult {
            em.persist(UserAccount(me, AccountTypeName.GOOGLE.id, "runner-${me.id}@example.test", null))
            jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,0)", me.id)
        }
        val hair = item("Normal_Hair9")
        mvc.perform(put("/api/v1/avatars/$avatar").contentType("application/json")
            .content("""{"itemIds":[$hair],"hairColor":"#AABBCC"}"""))
            .andExpect(status().isOk)
        mvc.perform(get("/api/v1/avatars/main"))
            .andExpect(jsonPath("$.userId").value(me.id))
            .andExpect(jsonPath("$.hairColor").value("#AABBCC"))
            .andExpect(jsonPath("$.avatarItems.length()").value(1))
            .andExpect(jsonPath("$.avatarItems[0].id").value(hair))
        assertEquals(me.id, jdbc.queryForObject(
            "SELECT ui.user_id FROM avatar_user_item a JOIN user_item ui ON ui.id=a.user_item_id WHERE a.avatar_id=? AND ui.item_id=$hair",
            Long::class.java, avatar))
        assertEquals(defaults, service.getMainAvatar(other.id).avatarItemDtoList.size)
        val login = QUserRepositoryImpl(queries).getUserDataDtoById(me.id)
        assertEquals("#AABBCC", login.hairColor)
        assertEquals(setOf(hair) + shoes.map { item(it) }, login.equippedItems.map { it.id }.toSet())
    }

    @ParameterizedTest
    @CsvSource("is_enabled=0", "is_expired=1", "expire_datetime='2020-01-01 00:00:00'")
    fun `invalid equipped ownership disappears and remaining items and dye are saved`(reason: String) {
        tx.executeWithoutResult {
            em.persist(UserAccount(me, AccountTypeName.GOOGLE.id, "runner-${me.id}@example.test", null))
            jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,0)", me.id)
        }
        val shirt = item("New_Cloth_10")
        val hair = item("Normal_Hair9")
        jdbc.update("UPDATE user_item SET $reason WHERE user_id=? AND item_id=?", me.id, shirt)
        jdbc.update("UPDATE user_item SET expire_datetime='2099-01-01' WHERE user_id=? AND item_id=?", me.id, hair)
        assertEquals(defaults - 1, service.getMainAvatar(me.id).avatarItemDtoList.size)
        val login = QUserRepositoryImpl(queries).getUserDataDtoById(me.id)
        assertEquals(setOf(hair, item("New_Pant_02")) + shoes.map { item(it) }, login.equippedItems.map { it.id }.toSet())

        fun replace(ids: String) = mvc.perform(put("/api/v1/avatars/$avatar").header("X-Avatar-Assets", client)
            .contentType("application/json").content("""{"itemIds":[$ids],"hairColor":"#AABBCC"}"""))
        replace("$shirt,$hair,${item("New_Cloth_01")}").andExpect(status().isBadRequest)
        assertEquals("#000000", service.getMainAvatar(me.id).hairColor)
        replace("$shirt,$hair").andExpect(status().isOk)
            .andExpect(jsonPath("$.expiredItemIds.length()").value(1))
            .andExpect(jsonPath("$.expiredItemIds[0]").value(shirt))
            .andExpect(jsonPath("$.avatarItems.length()").value(1))
            .andExpect(jsonPath("$.avatarItems[0].id").value(hair))
        assertEquals("#AABBCC", service.getMainAvatar(me.id).hairColor)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM avatar_user_item WHERE avatar_id=?", Int::class.java, avatar))
        replace("$shirt,$hair").andExpect(status().isBadRequest)
    }

    @Test
    fun `expired equipment uses the first valid owned catalog entry without changing other slots`() {
        val old = item("New_Cloth_10")
        val eligible = jdbc.queryForList(
            "SELECT id FROM item WHERE item_type_id=2 AND is_active=1 AND id<>? AND name NOT IN ('New_Cloth_04') ORDER BY catalog_no",
            Long::class.java, old)
        eligible.take(4).reversed().forEach {
            jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled) VALUES (?,?,1)", me.id, it)
        }
        jdbc.update("UPDATE user_item SET is_enabled=0 WHERE user_id=? AND item_id=?", me.id, eligible[0])
        jdbc.update("UPDATE user_item SET is_expired=1 WHERE user_id=? AND item_id=?", me.id, eligible[1])
        jdbc.update("UPDATE user_item SET expire_datetime='2020-01-01' WHERE user_id=? AND item_id=?", me.id, old)
        val path = "/api/v1/avatars/$avatar/replace-expired"
        mvc.perform(get("/api/v1/avatars/main").header("X-Avatar-Assets", client))
            .andExpect(jsonPath("$.nextExpiryInMs").value(0))
        mvc.perform(post(path).header("X-Avatar-Assets", client)).andExpect(status().isOk)
            .andExpect(jsonPath("$.expiredItemIds[0]").value(old))
            .andExpect(jsonPath("$.replacements[0].replacementItemId").value(eligible[2]))
            .andExpect(jsonPath("$.replacements[0].expiredNames.ko").isNotEmpty)
            .andExpect(jsonPath("$.replacements[0].replacementNames.ja").isNotEmpty)
            .andExpect(jsonPath("$.avatarItems.length()").value(defaults))
        mvc.perform(post(path).header("X-Avatar-Assets", client)).andExpect(status().isOk)
            .andExpect(jsonPath("$.expiredItemIds.length()").value(0))
        assertEquals(eligible[2], service.getMainAvatar(me.id).avatarItemDtoList.single { it.itemTypeDto.id.toInt() == 2 }.itemId)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM user_point_history WHERE user_id=?", Int::class.java, me.id))
    }

    @Test
    fun `full outfit save replaces expired shirt while keeping dye and explicitly removed slots empty`() {
        val old = item("New_Cloth_10")
        val next = item("New_Cloth_01")
        jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled) VALUES (?,?,1)", me.id, next)
        jdbc.update("UPDATE user_item SET is_expired=1 WHERE user_id=? AND item_id=?", me.id, old)
        mvc.perform(put("/api/v1/avatars/$avatar").header("X-Avatar-Assets", client)
            .contentType("application/json").content("""{"itemIds":[$old],"hairColor":"#AABBCC"}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.avatarItems.length()").value(1))
            .andExpect(jsonPath("$.avatarItems[0].id").value(next))
            .andExpect(jsonPath("$.hairColor").value("#AABBCC"))
            .andExpect(jsonPath("$.replacements[0].expiredItemId").value(old))
        assertEquals(listOf(next), service.getMainAvatar(me.id).avatarItemDtoList.map { it.itemId })
    }

    @Test
    fun `concurrent shoe expiry equips the default once and removes a second slot with no alternative`() {
        assumeTrue(split)
        val red = item("New_Shoe_07")
        val pants = item("New_Pant_02")
        jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled) VALUES (?,?,1)", me.id, red)
        service.addOrChangeItems(me.id, avatar, listOf(red), "#9370DB")
        jdbc.update("UPDATE user_item SET expire_datetime='2099-01-01' WHERE user_id=? AND item_id=?", me.id, red)
        assertEquals(true, service.getMainAvatar(me.id).nextExpiryInMs!! > 0L)
        jdbc.update("UPDATE user_item SET is_expired=1 WHERE user_id=? AND item_id IN (?,?)", me.id, red, pants)
        assertFailsWith<ApiException> { service.replaceExpired(other.id, avatar) }
        val pool = Executors.newFixedThreadPool(2)
        try {
            val barrier = CyclicBarrier(2)
            val calls = List(2) {
                pool.submit<Int> {
                    barrier.await(5, TimeUnit.SECONDS)
                    service.replaceExpired(me.id, avatar).replacements.size
                }
            }
            assertEquals(listOf(0, 2), calls.map { it.get(10, TimeUnit.SECONDS) }.sorted())
        } finally {
            pool.shutdownNow()
        }
        val saved = service.getMainAvatar(me.id)
        assertEquals("#9370DB", saved.hairColor)
        assertEquals(setOf("Normal_Hair9", "New_Cloth_10", "New_Shoe_02"), saved.avatarItemDtoList.map { it.name }.toSet())
        assertEquals(null, saved.nextExpiryInMs)
    }

    @Test
    fun `a shirt owned only by another runner cannot replace my shirt or dye`() {
        val shirt = item("New_Cloth_01")
        jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled) VALUES (?,?,1)", other.id, shirt)
        mvc.perform(post("/api/v1/avatars/$avatar/items").contentType("application/json")
            .content("""{"itemIds":[$shirt],"hairColor":"#AABBCC"}"""))
            .andExpect(status().is4xxClientError)
        val restored = service.getMainAvatar(me.id)
        assertEquals("#000000", restored.hairColor)
        assertEquals(setOf("Normal_Hair9", "New_Cloth_10", "New_Pant_02") + shoes, restored.avatarItemDtoList.map { it.name }.toSet())
    }

    @ParameterizedTest
    @CsvSource("0,0", "1,1")
    fun `disabled or expired ownership cannot be equipped`(enabled: Int, expired: Int) {
        val shirt = item("New_Cloth_01")
        jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled,is_expired) VALUES (?,?,?,?)",
            me.id, shirt, enabled, expired)
        mvc.perform(put("/api/v1/avatars/$avatar").contentType("application/json")
            .content("""{"itemIds":[$shirt],"hairColor":"#AABBCC"}"""))
            .andExpect(status().isBadRequest)
        val restored = service.getMainAvatar(me.id)
        assertEquals(defaults, restored.avatarItemDtoList.size)
        assertEquals("#000000", restored.hairColor)
    }

    @Test
    fun `partial change retains the other slots and full replacement can clear all slots`() {
        val shirt = item("New_Cloth_01")
        jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled) VALUES (?,?,1)", me.id, shirt)
        mvc.perform(post("/api/v1/avatars/$avatar/items").contentType("application/json")
            .content("""{"itemIds":[$shirt],"hairColor":"#AABBCC"}"""))
            .andExpect(status().isOk)
        assertEquals(setOf("Normal_Hair9", "New_Cloth_01", "New_Pant_02") + shoes,
            service.getMainAvatar(me.id).avatarItemDtoList.map { it.name }.toSet())
        mvc.perform(put("/api/v1/avatars/$avatar").contentType("application/json")
            .content("""{"itemIds":[]}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.avatarItems.length()").value(0))
            .andExpect(jsonPath("$.hairColor").value("#AABBCC"))
    }

    @Test
    fun `two owned shirts cannot occupy one slot`() {
        val shirt = item("New_Cloth_01")
        jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled) VALUES (?,?,1)", me.id, shirt)
        mvc.perform(put("/api/v1/avatars/$avatar").contentType("application/json")
            .content("""{"itemIds":[$shirt,${item("New_Cloth_10")}]}"""))
            .andExpect(status().isBadRequest)
        assertEquals(defaults, service.getMainAvatar(me.id).avatarItemDtoList.size)
    }

    @ParameterizedTest
    @CsvSource("solar,#FFFFFF", "aurora,#9370DB", "rally,#000000", "morning,#8B4513")
    fun `new items can be purchased and equipped independently`(theme: String, dye: String) {
        assumeTrue(jdbc.queryForObject("SELECT COUNT(*) FROM item WHERE name = 'solar-top'", Int::class.java) == 1)
        val names = listOf("$theme-hair", "$theme-top", "$theme-bottom") + if (split) listOf("$theme-shoes") else emptyList()
        val ids = names.map { item(it) }
        jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,30000)", me.id)
        ids.forEach { id ->
            mvc.perform(post("/api/v1/user-items").header("X-Avatar-Assets", client).contentType("application/json")
                .content("""{"itemIds":[$id]}"""))
                .andExpect(status().isOk)
            mvc.perform(post("/api/v1/avatars/$avatar/items").header("X-Avatar-Assets", client).contentType("application/json")
                .content("""{"itemIds":[$id],"hairColor":"$dye"}"""))
                .andExpect(status().isOk)
        }
        val restored = service.getMainAvatar(me.id)
        assertEquals(names.toSet(), restored.avatarItemDtoList.map { it.name }.toSet())
        assertEquals(dye, restored.hairColor)
        val total = if (split) when (theme) {
            "solar" -> 28000
            "aurora" -> 14000
            "rally" -> 7000
            else -> 3500
        } else 3000
        assertEquals(30000 - total, jdbc.queryForObject("SELECT point FROM user_point WHERE user_id=?", Int::class.java, me.id))
    }

    @Test
    fun `legacy catalog and avatar never expose or silently erase sprout slots`() {
        assumeTrue(jdbc.queryForObject("SELECT COUNT(*) FROM item WHERE name = 'solar-top'", Int::class.java) == 1)
        val shirt = item("solar-top")
        jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,8000)", me.id)
        for (route in listOf("/api/v1/items", "/api/v1/item-catalog/items")) {
            mvc.perform(get(route).param("tier", "LEGENDARY"))
                .andExpect(jsonPath("$.content.length()").value(0))
            mvc.perform(get(route).header("X-Avatar-Assets", "sprout-11").param("tier", "LEGENDARY"))
                .andExpect(jsonPath("$.content.length()").value(3))
            mvc.perform(get(route).param("cursor", shirt.toString())).andExpect(status().isBadRequest)
        }
        mvc.perform(get("/api/v1/item-catalog/progress")).andExpect(jsonPath("$.totalCount").value(56))
        mvc.perform(get("/api/v1/item-catalog/progress").header("X-Avatar-Assets", "sprout-11"))
            .andExpect(jsonPath("$.totalCount").value(68))
        mvc.perform(post("/api/v1/user-items").contentType("application/json")
            .content("""{"itemIds":[$shirt]}""")).andExpect(status().isBadRequest)
        purchase.purchase(me.id, listOf(shirt))
        service.addOrChangeItems(me.id, avatar, listOf(shirt))
        mvc.perform(get("/api/v1/avatars/main")).andExpect(jsonPath("$.avatarItems.length()").value(2))
        mvc.perform(get("/api/v1/avatars/main").header("X-Avatar-Assets", "sprout-11"))
            .andExpect(jsonPath("$.avatarItems.length()").value(3))
        mvc.perform(put("/api/v1/avatars/$avatar").contentType("application/json")
            .content("""{"itemIds":[${item("Normal_Hair9")}]}""")).andExpect(status().isOk)
        mvc.perform(post("/api/v1/avatars/$avatar/items").contentType("application/json")
            .content("""{"itemIds":[${item("Normal_Hair9")}]}""")).andExpect(status().isOk)
        assertEquals(setOf("Normal_Hair9", "solar-top") + shoes,
            service.getMainAvatar(me.id).avatarItemDtoList.map { it.name }.toSet())
        mvc.perform(post("/api/v1/avatars/$avatar/items").contentType("application/json")
            .content("""{"itemIds":[${item("New_Cloth_10")}]}""")).andExpect(status().isConflict)
        mvc.perform(delete("/api/v1/avatars/$avatar/items/$shirt")).andExpect(status().isOk)
        mvc.perform(delete("/api/v1/avatars/$avatar/items")).andExpect(status().isOk)
        assertEquals(setOf(shirt) + shoes.map { item(it) }, service.getMainAvatar(me.id).avatarItemDtoList.map { it.itemId }.toSet())
    }

    @Test
    fun `only the split client sees and buys shoes and legacy replacement preserves them`() {
        assumeTrue(split)
        val shoe = item("New_Shoe_03")
        val pant = item("New_Pant_04")
        jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,1500)", me.id)
        mvc.perform(get("/api/v1/item-catalog/progress").header("X-Avatar-Assets", client))
            .andExpect(jsonPath("$.totalCount").value(86)).andExpect(jsonPath("$.ownedCount").value(4))
        mvc.perform(get("/api/v1/item-catalog/progress").header("X-Avatar-Assets", "sprout-12-store"))
            .andExpect(jsonPath("$.totalCount").value(97)).andExpect(jsonPath("$.ownedCount").value(4))
        for (old in listOf("unknown", "sprout-11")) {
            for (id in listOf(shoe, pant, item("New_Hair_15"), item("New_Cloth_04"))) {
                mvc.perform(post("/api/v1/user-items").header("X-Avatar-Assets", old)
                    .contentType("application/json").content("""{"itemIds":[$id]}"""))
                    .andExpect(status().is4xxClientError)
            }
        }
        assertEquals(1500, jdbc.queryForObject("SELECT point FROM user_point WHERE user_id=?", Int::class.java, me.id))
        mvc.perform(post("/api/v1/user-items").header("X-Avatar-Assets", client)
            .contentType("application/json").content("""{"itemIds":[$shoe,$pant]}""")).andExpect(status().isOk)
        mvc.perform(post("/api/v1/avatars/$avatar/items").header("X-Avatar-Assets", client)
            .contentType("application/json").content("""{"itemIds":[$shoe]}""")).andExpect(status().isOk)
        mvc.perform(put("/api/v1/avatars/$avatar").header("X-Avatar-Assets", "sprout-11")
            .contentType("application/json").content("""{"itemIds":[$pant]}""")).andExpect(status().isOk)
        assertEquals(setOf(pant, shoe), service.getMainAvatar(me.id).avatarItemDtoList.map { it.itemId }.toSet())
        assertEquals(0, jdbc.queryForObject("SELECT point FROM user_point WHERE user_id=?", Int::class.java, me.id))
    }

    @Test
    fun `each item can use its own price and legacy requests never spend paid currency`() {
        val shirt = item("New_Cloth_08")
        val second = item("New_Cloth_02")
        val cost = price(shirt)
        jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,?)", me.id, cost)
        jdbc.update("""INSERT INTO paid_currency_history (user_id, change_type, amount, balance, purchase_id)
            VALUES (?, 'CHARGE', 80, 80, 1)""", me.id)
        try {
            jdbc.update("""UPDATE item SET purchase_method='POINT_OR_PAID_CURRENCY', paid_currency_price=50
                WHERE id IN (?, ?)""", shirt, second)
            fun checkout(body: String) = mvc.perform(post("/api/v1/user-items").header("X-Avatar-Assets", client)
                .contentType("application/json").content(body))
            checkout("""{"itemIds":[$shirt]}""").andExpect(status().isOk)
            checkout("""{"itemIds":[$second]}""").andExpect(status().is4xxClientError)
            mvc.perform(get("/api/v1/paid-currency")).andExpect(jsonPath("$.balance").value(80))
            checkout("""{"items":[{"itemId":$second,"paymentMethod":"PAID_CURRENCY","price":50}]}""")
                .andExpect(status().isOk)
            mvc.perform(get("/api/v1/paid-currency")).andExpect(jsonPath("$.balance").value(30))
            assertEquals(0L, balance().toLong())
        } finally {
            jdbc.update("UPDATE item SET purchase_method='POINT', paid_currency_price=NULL WHERE id IN (?, ?)", shirt, second)
        }
    }

    @Test
    fun `invalid checkouts cannot charge for a subset of the request`() {
        val shirt = item("New_Cloth_08")
        jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,4000)", me.id)
        for (ids in listOf("", "$shirt,9223372036854775807")) {
            mvc.perform(post("/api/v1/user-items").contentType("application/json")
                .content("""{"itemIds":[$ids]}""")).andExpect(status().isBadRequest)
        }
        assertEquals(4000, jdbc.queryForObject("SELECT point FROM user_point WHERE user_id=?", Int::class.java, me.id))
        assertEquals(defaults, jdbc.queryForObject("SELECT COUNT(*) FROM user_item WHERE user_id=?", Int::class.java, me.id))
    }

    @ParameterizedTest
    @CsvSource("New_Cloth_08,2000", "New_Cloth_02,1000")
    fun `parallel checkouts serialize ownership and available balance`(second: String, balance: Int) {
        jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,?)", me.id, balance)
        val ids = listOf(item("New_Cloth_08"), item(second))
        val pool = Executors.newFixedThreadPool(2)
        val start = CyclicBarrier(2)
        try {
            val results = ids.map { id ->
                pool.submit<Boolean> {
                    start.await(5, TimeUnit.SECONDS)
                    try {
                        purchase.purchase(me.id, listOf(id))
                        true
                    } catch (e: ApiException) {
                        assertEquals(400, e.status.value())
                        false
                    }
                }
            }
            assertEquals(1, results.count { it.get(10, TimeUnit.SECONDS) })
        } finally {
            pool.shutdownNow()
        }
        assertEquals(balance - 1000, jdbc.queryForObject("SELECT point FROM user_point WHERE user_id=?", Int::class.java, me.id))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_point_history WHERE user_id=?", Int::class.java, me.id))
        assertEquals(defaults + 1, jdbc.queryForObject("SELECT COUNT(*) FROM user_item WHERE user_id=?", Int::class.java, me.id))
    }

    @Test
    fun `duplicate IDs charge once and a second purchase returns 400 without another charge`() {
        fund()
        val shirt = item("New_Cloth_08")
        fun checkout() = mvc.perform(post("/api/v1/user-items").contentType("application/json")
            .content("""{"itemIds":[$shirt,$shirt]}"""))
        checkout().andExpect(status().isOk)
        checkout().andExpect(status().isBadRequest)
        assertEquals(-price(shirt), ledger())
        assertEquals(100000 + ledger(), balance())
    }

    @Test
    fun `retrying equipment after purchase keeps one charge and one ownership`() {
        val shirt = item("New_Cloth_08")
        val price = jdbc.queryForObject("SELECT point FROM item WHERE id=?", Int::class.java, shirt)!!
        check(price > 0)
        jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,?)", me.id, price * 2)
        mvc.perform(post("/api/v1/user-items").contentType("application/json")
            .content("""{"itemIds":[$shirt]}"""))
            .andExpect(status().isOk)
        mvc.perform(put("/api/v1/avatars/$avatar").contentType("application/json")
            .content("""{"itemIds":[$shirt],"hairColor":"bad"}"""))
            .andExpect(status().isBadRequest)
        mvc.perform(put("/api/v1/avatars/$avatar").contentType("application/json")
            .content("""{"itemIds":[$shirt],"hairColor":"#000000"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.avatarItems[0].id").value(shirt))
        assertEquals(price, jdbc.queryForObject("SELECT point FROM user_point WHERE user_id=?", Int::class.java, me.id))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_item WHERE user_id=? AND item_id=?",
            Int::class.java, me.id, shirt))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_point_history WHERE user_id=? AND item_id=?",
            Int::class.java, me.id, shirt))
    }

    private fun concurrent(first: () -> Unit, second: () -> Unit): List<Boolean> {
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = listOf(first, second).map { action ->
                executor.submit<Boolean> {
                    barrier.await(5, TimeUnit.SECONDS)
                    try {
                        action()
                        true
                    } catch (_: ApiException) {
                        false
                    }
                }
            }
            return futures.map { it.get(10, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun fund() = jdbc.update("INSERT INTO user_point(user_id,point) VALUES (?,100000)", me.id)
    private fun balance() = jdbc.queryForObject("SELECT point FROM user_point WHERE user_id=?", Int::class.java, me.id)
    private fun ledger() = jdbc.queryForObject(
        "SELECT COALESCE(SUM(point),0) FROM user_point_history WHERE user_id=?", Int::class.java, me.id)!!
    private fun price(id: Long) = jdbc.queryForObject("SELECT point FROM item WHERE id=?", Int::class.java, id)!!

    @Test
    fun `concurrent paid purchases cannot spend the same balance or fall back to points`() {
        fund()
        val first = item("golden-han")
        val second = item("spring-bank")
        jdbc.update("""INSERT INTO paid_currency_history (user_id, change_type, amount, balance, purchase_id)
            VALUES (?, 'CHARGE', 50, 50, 1)""", me.id)
        fun buy(id: Long) = purchase.checkout(me.id, listOf(ItemPaymentRequest(id, ItemPaymentMethod.PAID_CURRENCY, 30)))
        assertEquals(1, concurrent({ buy(first) }, { buy(second) }).count { it })
        mvc.perform(get("/api/v1/paid-currency")).andExpect(jsonPath("$.balance").value(20))
        assertEquals(100000, balance())
        assertEquals(0, ledger())
    }

    @Test
    fun `concurrent purchases of the same shirt create one entitlement and charge`() {
        fund()
        val shirt = item("New_Cloth_08")
        val buy: () -> Unit = { purchase.purchase(me.id, listOf(shirt)) }
        assertEquals(1, concurrent(buy, buy).count { it })
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_item WHERE user_id=? AND item_id=?",
            Int::class.java, me.id, shirt))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_point_history WHERE user_id=? AND item_id=?",
            Int::class.java, me.id, shirt))
        assertEquals(-price(shirt), ledger())
        assertEquals(100000 + ledger(), balance())
    }

    @Test
    fun `one purchase deducts the total and records each point item once`() {
        fund()
        val shirts = listOf(item("New_Cloth_05"), item("New_Cloth_06"), item("New_Cloth_08"))
        purchase.purchase(me.id, shirts)
        assertEquals(100000 - shirts.sumOf(::price), balance())
        assertEquals(100000 + ledger(), balance())
        val entries = jdbc.queryForList("SELECT item_id FROM user_point_history WHERE user_id=?", Long::class.java, me.id)
        assertEquals(shirts.sorted(), entries.sorted())
    }

    @Test
    fun `concurrent purchases and a running reward preserve both ledger and balance`() {
        fund()
        val shirt = item("New_Cloth_08")
        val second = item("New_Cloth_05")
        val third = item("New_Cloth_06")
        check(price(shirt) > 0 && price(second) > 0 && price(third) > 0)
        assertEquals(listOf(true, true), concurrent(
            { purchase.purchase(me.id, listOf(shirt)) },
            { purchase.purchase(me.id, listOf(second)) }))
        assertEquals(100000 - price(shirt) - price(second), balance())
        assertEquals(listOf(true, true), concurrent(
            { purchase.purchase(me.id, listOf(third)) },
            { points.updatePoint(PointUsageDto(me.id, PointTypeName.RUNNING.id, 50)) }))
        assertEquals(50 - price(shirt) - price(second) - price(third), ledger())
        assertEquals(100000 + ledger(), balance())
    }

    @Test
    fun `unavailable items cancel the entire purchase`() {
        fund()
        val shirt = item("New_Cloth_08")
        assertFailsWith<ApiException> { purchase.purchase(me.id, listOf(shirt, -1L)) }
        assertFailsWith<ApiException> { purchase.purchase(me.id, listOf(-1L)) }
        tx.executeWithoutResult { status ->
            status.setRollbackOnly()
            jdbc.update("UPDATE item SET is_active=0 WHERE id=?", shirt)
            assertFailsWith<ApiException> { purchase.purchase(me.id, listOf(shirt)) }
        }
        assertEquals(100000, balance())
        assertEquals(0, ledger())
        assertEquals(defaults, jdbc.queryForObject("SELECT COUNT(*) FROM user_item WHERE user_id=?", Int::class.java, me.id))
    }

    @Test
    fun `history insert failure rolls back debit and credit`() {
        fund()
        assertFailsWith<org.springframework.dao.DataIntegrityViolationException> {
            points.updatePoint(PointUsageDto(me.id, PointTypeName.RUNNING.id, 50, runningRecordId = 999999999))
        }
        assertFailsWith<org.springframework.dao.DataIntegrityViolationException> {
            points.updatePoint(PointUsageDto(me.id, PointTypeName.PURCHASE_ITEM.id, -50, itemId = 999999999))
        }
        assertEquals(100000, balance())
        assertEquals(0, ledger())
    }
}
