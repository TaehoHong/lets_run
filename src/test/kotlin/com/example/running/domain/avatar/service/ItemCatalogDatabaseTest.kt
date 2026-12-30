package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.controller.dto.ItemOwnership
import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.controller.dto.ItemSort
import com.example.running.domain.avatar.controller.dto.ItemTier
import com.example.running.domain.avatar.controller.dto.SortDirection
import com.example.running.domain.avatar.repository.ItemCatalogRepository
import com.example.running.domain.avatar.repository.ItemRepository
import com.example.running.exception.ApiException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.mock
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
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
    private var split = false
    private var expanded = false
    private lateinit var service: ItemService
    private lateinit var transaction: TransactionTemplate

    private val previousRequest = RequestContextHolder.getRequestAttributes()

    @AfterEach
    fun restoreRequest() = RequestContextHolder.setRequestAttributes(previousRequest)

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
        // Exercise the released catalog including its original pagination and progress.
        val request = MockHttpServletRequest().apply { addHeader("X-Avatar-Assets", "sprout-11-shoes") }
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
        transaction.executeWithoutResult {
            val jdbc = JdbcTemplate(source)
            val count = service.getCatalogProgress(unknownUser).totalCount.toInt()
            split = count == 86
            expanded = split || count == 68
            assertTrue(count == 56 || expanded)
            if (source.url?.contains(":3395/") == true) assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1.13.2' AND success = 1",
                Int::class.java,
            ))
        }
    }

    @Test
    fun `default pages preserve the deleted number gap and include every catalog number once`() =
        transaction.executeWithoutResult {
            val first = service.getCatalogItemPage(unknownUser, ItemSearchRequest())
            val next = service.getCatalogItemPage(unknownUser, ItemSearchRequest(cursor = first.cursor))
            assertEquals((1L..30).toList(), first.content.map { it.id })
            assertEquals(30L, first.cursor)
            assertTrue(first.hasNext)
            assertEquals(expanded, next.hasNext)
            assertEquals(next.content.last().id, next.cursor)
            val last = if (expanded) service.getCatalogItemPage(unknownUser, ItemSearchRequest(cursor = next.cursor)) else next
            assertFalse(last.hasNext)
            assertEquals(last.content.last().id, last.cursor)
            val all = first.content + next.content + (if (expanded) last.content else emptyList())
            val extra = if (expanded) 4 else 0
            val restored = if (split) 1 else 0
            val numbers = (1..32 + extra + restored).map { "HR$it" } +
                (1..13 + extra + restored).filter { it != 4 }.map { "CL$it" } + (1..12 + extra).map { "PT$it" } +
                (if (split) (1..16).map { "SH$it" } else emptyList())
            assertEquals(numbers, all.map { it.catalogNumber })
            assertEquals((1L..57).filter { it != 36L }, all.map { it.id }.filter { it <= 57 })
        }

    @Test
    fun `price cursor advances through ties even when the following IDs are smaller`() =
        transaction.executeWithoutResult {
            val first = service.getCatalogItemPage(unknownUser, ItemSearchRequest(itemTypeId = 1, sort = ItemSort.PRICE, size = 4))
            val second = service.getCatalogItemPage(unknownUser, ItemSearchRequest(
                cursor = first.cursor, itemTypeId = 1, sort = ItemSort.PRICE, size = 4,
            ))
            val third = service.getCatalogItemPage(unknownUser, ItemSearchRequest(
                cursor = second.cursor, itemTypeId = 1, sort = ItemSort.PRICE, size = 4,
            ))
            assertEquals(listOf(1L, 8L, 12L, 17L), first.content.map { it.id })
            assertEquals(listOf(20L, 24L, 27L, 28L), second.content.map { it.id })
            assertEquals(if (split) listOf(3L, 4L, 5L, 7L) else listOf(2L, 3L, 4L, 5L), third.content.map { it.id })

            val descending = service.getCatalogItemPage(unknownUser, ItemSearchRequest(
                itemTypeId = 1, sort = ItemSort.PRICE, direction = SortDirection.DESC, size = 4,
            ))
            if (split) assertEquals(listOf(8000, 4000, 4000, 2000), descending.content.map { it.point })
            else assertEquals(listOf(2L, 3L, 4L, 5L), descending.content.map { it.id })
        }

    @Test
    fun `old numeric itemType aliases the category and itemTypeId wins when both are supplied`() =
        transaction.executeWithoutResult {
            val legacy = service.getCatalogItemPage(unknownUser, ItemSearchRequest(itemType = 2, excludeMyItems = true))
            val shirts = (1..(if (split) 18 else if (expanded) 17 else 13)).filter { it != 4 }.map { "CL$it" }
            assertEquals(shirts, legacy.content.map { it.catalogNumber })

            val after = service.getCatalogItemPage(unknownUser, ItemSearchRequest(
                itemTypeId = 3, itemType = 2, direction = SortDirection.DESC, tier = ItemTier.COMMON,
            ))
            val pants = (12 downTo 1).filterNot { split && it in listOf(3,12) }.map { "PT$it" }
            assertEquals(if (expanded) listOf("PT16") + pants else pants, after.content.map { it.catalogNumber })
        }

    @Test
    fun `translated name is selected per language and unresolved language uses the resource name`() =
        transaction.executeWithoutResult {
            val ko = service.getCatalogItemPage(unknownUser, ItemSearchRequest(language = "ko", size = 1)).content.single()
            val ja = service.getCatalogItemPage(unknownUser, ItemSearchRequest(language = "ja", size = 1)).content.single()
            val legacy = service.getCatalogItemPage(unknownUser, ItemSearchRequest(size = 1)).content.single()
            assertEquals("리젠트 컷", ko.displayName)
            assertEquals("リーゼント", ja.displayName)
            assertEquals("New_Hair_01", ko.name)
            assertEquals("New_Hair_01", legacy.displayName)
            assertNull(ja.description)
            assertTrue(ko.isFree)
            assertEquals(0, ko.point)
            assertEquals(if (split) ItemTier.RARE else ItemTier.COMMON, ja.tier)
        }

    @Test
    fun `ownership and rare filters are independent of catalog totals`() =
        transaction.executeWithoutResult {
            val owned = service.getCatalogItemPage(unknownUser, ItemSearchRequest(ownership = ItemOwnership.OWNED))
            val rare = service.getCatalogItemPage(unknownUser, ItemSearchRequest(tier = ItemTier.RARE))
            assertTrue(owned.content.isEmpty())
            val expected = if (expanded) listOf("rally-hair", "rally-top", "rally-bottom") else emptyList()
            if (split) {
                assertEquals(21, rare.content.size)
                assertTrue(rare.content.map { it.name }.containsAll(expected + "rally-shoes"))
            } else assertEquals(expected, rare.content.map { it.name })
            assertNull(owned.cursor)
            assertFalse(owned.hasNext)
            assertEquals(rare.content.lastOrNull()?.id, rare.cursor)
            assertFalse(rare.hasNext)

            val progress = service.getCatalogProgress(unknownUser)
            val extra = if (expanded) 4L else 0L
            assertEquals(if (split) 86L else 56L + 3 * extra, progress.totalCount)
            assertEquals(0L, progress.ownedCount)
            assertEquals(if (split) mapOf("HAIR" to 37L, "CLOTH" to 17L, "PANT" to 16L, "SHOE" to 16L)
                else mapOf("HAIR" to 32L + extra, "CLOTH" to 12L + extra, "PANT" to 12L + extra),
                progress.byItemType.associate { it.itemType.name to it.totalCount })
            assertEquals(List(if (split) 4 else 3) { 0L }, progress.byItemType.map { it.ownedCount })
        }

    @Test
    fun `a missing cursor returns bad request instead of repeating the first page`() =
        transaction.executeWithoutResult {
            val error = assertFailsWith<ApiException> {
                service.getCatalogItemPage(unknownUser, ItemSearchRequest(cursor = 36))
            }
            assertEquals(HttpStatus.BAD_REQUEST, error.status)
        }

    private companion object {
        const val unknownUser = Long.MAX_VALUE
    }
}
