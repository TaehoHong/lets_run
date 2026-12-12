package com.example.running.domain.avatar.service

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
import com.example.running.exception.ControllerAdvice
import com.example.running.security.vo.AuthenticationVo
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.PersistenceContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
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
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [AvatarRepository::class, UserPointRepository::class])
    @EnableTransactionManagement
    @Import(UserItemController::class, ItemPurchaseService::class, UserPointService::class,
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
    private val mvc = MockMvcBuilders.standaloneSetup(controller, purchases).setControllerAdvice(ControllerAdvice()).build()
    private val me = User(0)
    private val other = User(0)
    private var avatar = 0L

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
            assertEquals(listOf("Normal_Hair1", "New_Cloth_10", "New_Pant_02"), equipped(signup.id))
            assertEquals(listOf("Normal_Hair9", "New_Cloth_10", "New_Pant_02"), equipped(me.id))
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
            "SELECT ui.user_id FROM avatar_user_item a JOIN user_item ui ON ui.id=a.user_item_id WHERE a.avatar_id=?",
            Long::class.java, avatar))
        assertEquals(3, service.getMainAvatar(other.id).avatarItemDtoList.size)
        val login = QUserRepositoryImpl(queries).getUserDataDtoById(me.id)
        assertEquals("#AABBCC", login.hairColor)
        assertEquals(listOf(hair), login.equippedItems.map { it.id })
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
        assertEquals(setOf("Normal_Hair9", "New_Cloth_10", "New_Pant_02"), restored.avatarItemDtoList.map { it.name }.toSet())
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
        assertEquals(3, restored.avatarItemDtoList.size)
        assertEquals("#000000", restored.hairColor)
    }

    @Test
    fun `partial change retains the other slots and full replacement can clear all slots`() {
        val shirt = item("New_Cloth_01")
        jdbc.update("INSERT INTO user_item(user_id,item_id,is_enabled) VALUES (?,?,1)", me.id, shirt)
        mvc.perform(post("/api/v1/avatars/$avatar/items").contentType("application/json")
            .content("""{"itemIds":[$shirt],"hairColor":"#AABBCC"}"""))
            .andExpect(status().isOk)
        assertEquals(setOf("Normal_Hair9", "New_Cloth_01", "New_Pant_02"),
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
        assertEquals(3, service.getMainAvatar(me.id).avatarItemDtoList.size)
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
    fun `concurrent purchases of the same shirt create one entitlement and charge`() {
        fund()
        val shirt = item("New_Cloth_08")
        val buy = { purchase.purchase(me.id, listOf(shirt)) }
        assertEquals(1, concurrent(buy, buy).count { it })
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_item WHERE user_id=? AND item_id=?",
            Int::class.java, me.id, shirt))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_point_history WHERE user_id=? AND item_id=?",
            Int::class.java, me.id, shirt))
        assertEquals(-price(shirt), ledger())
        assertEquals(100000 + ledger(), balance())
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
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM user_item WHERE user_id=?", Int::class.java, me.id))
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
