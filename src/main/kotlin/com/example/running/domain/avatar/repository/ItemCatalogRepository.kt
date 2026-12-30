package com.example.running.domain.avatar.repository

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.controller.dto.ItemCatalogTypeProgressResponse
import com.example.running.domain.avatar.controller.dto.ItemOwnership
import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.controller.dto.ItemSort
import com.example.running.domain.avatar.controller.dto.ItemTier
import com.example.running.domain.avatar.controller.dto.ItemTypeResponse
import com.example.running.domain.avatar.controller.dto.SortDirection
import com.example.running.domain.avatar.entity.ItemType
import com.example.running.domain.avatar.enums.ItemPurchaseMethod
import com.example.running.domain.avatar.service.dto.ItemDto
import com.example.running.domain.avatar.service.dto.ItemTypeDto
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Types

@Repository
class ItemCatalogRepository(private val jdbc: NamedParameterJdbcTemplate) {

    fun findItems(userId: Long, request: ItemSearchRequest, forDressing: Boolean = false): List<ItemDto> {
        val typeId = request.itemTypeId ?: request.itemType
        val params = visibilityParams(includeBackground = !forDressing && typeId == ItemType.BACKGROUND_ID)
            .addValue("userId", userId)
            .addValue("language", request.language, Types.VARCHAR)
            .addValue("limit", request.size.toLong() + 1)
        val conditions = mutableListOf(IS_VISIBLE)
        typeId?.let {
            conditions += "i.item_type_id = :typeId"
            params.addValue("typeId", it)
        }
        request.tier?.let {
            conditions += "i.tier = :tier"
            params.addValue("tier", it.name)
        }
        val ownership = request.ownership ?: if (request.excludeMyItems) ItemOwnership.UNOWNED else ItemOwnership.ALL
        when (ownership) {
            ItemOwnership.OWNED -> conditions += IS_OWNED
            ItemOwnership.UNOWNED -> {
                conditions += "NOT $IS_OWNED"
                if (forDressing) conditions += AVAILABLE_IN_APP
            }
            ItemOwnership.ALL -> if (forDressing) conditions += "($AVAILABLE_IN_APP OR $IS_OWNED)"
        }

        val order = orderFor(request)
        request.cursor?.let { cursor ->
            conditions += afterCursor(cursor, order, params)
        }
        val orderBy = order.joinToString { "${it.expression} ${it.direction.name}" }

        return jdbc.query(
            """
            SELECT i.id, i.name, i.file_path, i.unity_file_path, i.point, i.tier, i.is_free, i.purchase_method, i.paid_currency_price,
                   t.id AS type_id, t.name AS type_name,
                   CONCAT(t.catalog_code, i.catalog_no) AS catalog_number,
                   COALESCE(tr.display_name, i.name) AS display_name, tr.description,
                   $IS_OWNED AS is_owned
            FROM item i
            JOIN item_type t ON t.id = i.item_type_id
            LEFT JOIN language l ON l.is_enabled = 1 AND l.code = COALESCE(
                :language, (SELECT c.language FROM user_configuration c WHERE c.user_id = :userId)
            )
            LEFT JOIN item_translation tr ON tr.item_id = i.id AND tr.language_id = l.id
            WHERE ${conditions.joinToString(" AND ")}
            ORDER BY $orderBy
            LIMIT :limit
            """.trimIndent(),
            params,
        ) { rs, _ ->
            ItemDto(
                id = rs.getLong("id"),
                itemTypeDto = ItemTypeDto(rs.getShort("type_id"), rs.getString("type_name")),
                name = rs.getString("name"),
                filePath = rs.getString("file_path"),
                unityFilePath = rs.getString("unity_file_path"),
                point = rs.getInt("point"),
                isOwnedByUser = rs.getBoolean("is_owned"),
                displayName = rs.getString("display_name"),
                description = rs.getString("description"),
                tier = ItemTier.valueOf(rs.getString("tier")),
                catalogNumber = rs.getString("catalog_number"),
                isFree = rs.getBoolean("is_free"),
                purchaseMethod = rs.getString("purchase_method")?.let(ItemPurchaseMethod::valueOf),
                paidCurrencyPrice = rs.getInt("paid_currency_price").takeUnless { rs.wasNull() },
            )
        }
    }

    fun displayNames(itemId: Long): Map<String, String> = jdbc.query(
        """SELECT l.code, tr.display_name FROM item_translation tr
           JOIN language l ON l.id = tr.language_id
           WHERE tr.item_id = :id AND l.is_enabled = 1 AND l.code IN ('ko','ja')""",
        mapOf("id" to itemId)
    ) { rs, _ -> rs.getString("code") to rs.getString("display_name") }.toMap()

    fun countByItemType(userId: Long): List<ItemCatalogTypeProgressResponse> = jdbc.query(
        """
        SELECT t.id, t.name, COUNT(i.id) AS total_count, SUM($IS_OWNED) AS owned_count
        FROM item i
        JOIN item_type t ON t.id = i.item_type_id
        WHERE $IS_VISIBLE
        GROUP BY t.id, t.name
        ORDER BY t.id
        """.trimIndent(),
        visibilityParams().addValue("userId", userId),
    ) { rs, _ ->
        ItemCatalogTypeProgressResponse(
            itemType = ItemTypeResponse(rs.getShort("id"), rs.getString("name")),
            totalCount = rs.getLong("total_count"),
            ownedCount = rs.getLong("owned_count"),
        )
    }

    private fun orderFor(request: ItemSearchRequest): List<OrderColumn> {
        val defaultOrder = listOf(
            OrderColumn("i.item_type_id"),
            OrderColumn("i.catalog_no", if (request.sort == ItemSort.DEFAULT) request.direction else SortDirection.ASC),
            OrderColumn("i.id"),
        )
        return when (request.sort) {
            ItemSort.DEFAULT -> defaultOrder
            ItemSort.TIER -> listOf(OrderColumn(TIER_ORDER, request.direction)) + defaultOrder
            ItemSort.PRICE -> listOf(OrderColumn("i.point", request.direction)) + defaultOrder
        }
    }

    private fun afterCursor(cursor: Long, order: List<OrderColumn>, params: MapSqlParameterSource): String {
        val columns = order.joinToString { it.expression }
        val anchor = jdbc.query(
            "SELECT $columns FROM item i WHERE i.id = :cursor AND $IS_VISIBLE",
            params.addValue("cursor", cursor),
        ) { rs, _ -> order.indices.map { rs.getLong(it + 1) } }.singleOrNull()
            ?: throw ApiException("Item cursor is no longer valid. Start from the first page.", HttpStatus.BAD_REQUEST)
        anchor.forEachIndexed { index, value -> params.addValue("anchor$index", value) }

        // Match the ORDER BY columns, including equality on each preceding tie breaker.
        return order.indices.joinToString(" OR ", prefix = "(", postfix = ")") { index ->
            val equals = order.take(index).mapIndexed { previous, column -> "${column.expression} = :anchor$previous" }
            val comparison = if (order[index].direction == SortDirection.ASC) ">" else "<"
            (equals + "${order[index].expression} $comparison :anchor$index")
                .joinToString(" AND ", prefix = "(", postfix = ")")
        }
    }

    private data class OrderColumn(val expression: String, val direction: SortDirection = SortDirection.ASC)

    private fun visibilityParams(includeBackground: Boolean = false) = MapSqlParameterSource("legacy", AvatarAssets.legacy)
        .addValue("includeBackground", includeBackground)
        .addValue("backgroundId", ItemType.BACKGROUND_ID)
        .addValue("sproutKeys", AvatarAssets.hiddenKeys.ifEmpty { setOf("") })

    private companion object {
        const val IS_VISIBLE = """i.is_active = 1 AND (:legacy = 0 OR i.name NOT IN (:sproutKeys))
            AND (:includeBackground = 1 OR i.item_type_id <> :backgroundId)"""
        const val AVAILABLE_IN_APP = """(
            (i.purchase_method IN ('POINT', 'POINT_OR_PAID_CURRENCY') AND i.point > 0)
            OR (i.purchase_method IN ('PAID_CURRENCY', 'POINT_OR_PAID_CURRENCY') AND i.paid_currency_price > 0)
            OR (i.purchase_method IS NULL AND i.is_free = 1 AND i.point = 0)
        )"""
        const val IS_OWNED = """EXISTS (
            SELECT 1 FROM user_item ui
            WHERE ui.item_id = i.id AND ui.user_id = :userId AND ui.is_enabled = 1 AND ui.is_expired = 0
              AND (ui.expire_datetime IS NULL OR ui.expire_datetime > CURRENT_TIMESTAMP)
        )"""
        const val TIER_ORDER = "CASE i.tier WHEN 'COMMON' THEN 1 WHEN 'RARE' THEN 2 WHEN 'EPIC' THEN 3 WHEN 'LEGENDARY' THEN 4 END"
    }
}
