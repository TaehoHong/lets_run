package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.controller.dto.ItemOwnership
import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.controller.dto.ItemSort
import com.example.running.domain.avatar.controller.dto.ItemTier
import com.example.running.domain.avatar.controller.dto.SortDirection
import com.example.running.domain.avatar.repository.ItemCatalogRepository
import com.example.running.domain.avatar.repository.ItemRepository
import com.example.running.exception.ApiException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.mock
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reads the V1.13.2 catalog. The existing local fixture is always read-only. */
@EnabledIfEnvironmentVariable(
    named = "ITEM_CATALOG_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:(3395/running|[0-9]+/test_avatar)",
)
class ItemCatalogDatabaseTest {
    private lateinit var service: ItemService
    private lateinit var transaction: TransactionTemplate

    @BeforeEach
    fun setup() {
        val source = if (System.getenv("ITEM_CATALOG_TEST_DB_URL").endsWith("/test_avatar")) {
            require(System.getenv("ITEM_CATALOG_TEST_DB_URL") == System.getenv("AVATAR_EQUIPMENT_TEST_DB_URL"))
            IsolatedCatalogDatabase.source
        } else DriverManagerDataSource(
            System.getenv("ITEM_CATALOG_TEST_DB_URL"),
            System.getenv("ITEM_CATALOG_TEST_DB_USERNAME") ?: "local",
            System.getenv("ITEM_CATALOG_TEST_DB_PASSWORD") ?: "",
        )
        transaction = TransactionTemplate(DataSourceTransactionManager(source).apply { setEnforceReadOnly(true) })
            .apply { isReadOnly = true }
        service = ItemService(mock(ItemRepository::class.java), ItemCatalogRepository(NamedParameterJdbcTemplate(source)))
        transaction.executeWithoutResult {
            val jdbc = JdbcTemplate(source)
            assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1.13.2' AND success = 1",
                Int::class.java,
            ))
        }
    }

    @Test
    fun `defaults split the 56 items into two pages and preserve the deleted catalog number gap`() =
        transaction.executeWithoutResult {
            val first = service.getItemDtoPage(unknownUser, ItemSearchRequest())
            val next = service.getItemDtoPage(unknownUser, ItemSearchRequest(cursor = first.cursor))
            assertEquals((1L..30).toList(), first.content.map { it.id })
            assertEquals(30L, first.cursor)
            assertTrue(first.hasNext)
            assertEquals((31L..35).toList() + (37L..57), next.content.map { it.id })
            assertEquals(57L, next.cursor)
            assertFalse(next.hasNext)
            assertEquals(listOf("CL3", "CL5"), next.content.filter { it.id in 35L..37 }.map { it.catalogNumber })
        }

    @Test
    fun `price cursor advances through ties even when the following IDs are smaller`() =
        transaction.executeWithoutResult {
            val first = service.getItemDtoPage(unknownUser, ItemSearchRequest(itemTypeId = 1, sort = ItemSort.PRICE, size = 4))
            val second = service.getItemDtoPage(unknownUser, ItemSearchRequest(
                cursor = first.cursor, itemTypeId = 1, sort = ItemSort.PRICE, size = 4,
            ))
            val third = service.getItemDtoPage(unknownUser, ItemSearchRequest(
                cursor = second.cursor, itemTypeId = 1, sort = ItemSort.PRICE, size = 4,
            ))
            assertEquals(listOf(1L, 8L, 12L, 17L), first.content.map { it.id })
            assertEquals(listOf(20L, 24L, 27L, 28L), second.content.map { it.id })
            assertEquals(listOf(2L, 3L, 4L, 5L), third.content.map { it.id })

            val descending = service.getItemDtoPage(unknownUser, ItemSearchRequest(
                itemTypeId = 1, sort = ItemSort.PRICE, direction = SortDirection.DESC, size = 4,
            ))
            assertEquals(listOf(2L, 3L, 4L, 5L), descending.content.map { it.id })
        }

    @Test
    fun `old numeric itemType aliases the category and itemTypeId wins when both are supplied`() =
        transaction.executeWithoutResult {
            val legacy = service.getItemDtoPage(unknownUser, ItemSearchRequest(itemType = 2, excludeMyItems = true))
            assertEquals(listOf(33L, 34L, 35L) + (37L..45), legacy.content.map { it.id })

            val after = service.getItemDtoPage(unknownUser, ItemSearchRequest(
                itemTypeId = 3, itemType = 2, direction = SortDirection.DESC, tier = ItemTier.COMMON,
            ))
            assertEquals((57L downTo 46).toList(), after.content.map { it.id })
        }

    @Test
    fun `translated name is selected per language and unresolved language uses the resource name`() =
        transaction.executeWithoutResult {
            val ko = service.getItemDtoPage(unknownUser, ItemSearchRequest(language = "ko", size = 1)).content.single()
            val ja = service.getItemDtoPage(unknownUser, ItemSearchRequest(language = "ja", size = 1)).content.single()
            val legacy = service.getItemDtoPage(unknownUser, ItemSearchRequest(size = 1)).content.single()
            assertEquals("리젠트 컷", ko.displayName)
            assertEquals("リーゼント", ja.displayName)
            assertEquals("New_Hair_01", ko.name)
            assertEquals("New_Hair_01", legacy.displayName)
            assertNull(ja.description)
            assertTrue(ko.isFree)
            assertEquals(0, ko.point)
            assertEquals(ItemTier.COMMON, ja.tier)
        }

    @Test
    fun `empty owned and tier-filtered results are terminal and independent of catalog totals`() =
        transaction.executeWithoutResult {
            val owned = service.getItemDtoPage(unknownUser, ItemSearchRequest(ownership = ItemOwnership.OWNED))
            val rare = service.getItemDtoPage(unknownUser, ItemSearchRequest(tier = ItemTier.RARE))
            assertTrue(owned.content.isEmpty())
            assertTrue(rare.content.isEmpty())
            assertNull(owned.cursor)
            assertFalse(owned.hasNext)
            assertNull(rare.cursor)
            assertFalse(rare.hasNext)

            val progress = service.getCatalogProgress(unknownUser)
            assertEquals(56L, progress.totalCount)
            assertEquals(0L, progress.ownedCount)
            assertEquals(mapOf("HAIR" to 32L, "CLOTH" to 12L, "PANT" to 12L),
                progress.byItemType.associate { it.itemType.name to it.totalCount })
            assertEquals(listOf(0L, 0L, 0L), progress.byItemType.map { it.ownedCount })
        }

    @Test
    fun `a missing cursor returns bad request instead of repeating the first page`() =
        transaction.executeWithoutResult {
            val error = assertFailsWith<ApiException> {
                service.getItemDtoPage(unknownUser, ItemSearchRequest(cursor = 36))
            }
            assertEquals(HttpStatus.BAD_REQUEST, error.status)
        }

    private companion object {
        const val unknownUser = Long.MAX_VALUE
    }
}
