package com.example.running.domain.avatar.repository

import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.entity.QItem.Companion.item
import com.example.running.domain.avatar.enums.ItemPurchaseMethod.*
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

interface ItemRepository: JpaRepository<Item, Long>, QItemRepository {
    @Query(value = "SELECT * FROM item WHERE is_active = 1 AND is_default = 1 LOCK IN SHARE MODE", nativeQuery = true)
    fun findActiveDefaults(): List<Item>

    @Query("SELECT i FROM Item i WHERE i.active = true AND i.itemType.id IN (1, 2, 3, 4)")
    fun findActiveEquipment(): List<Item>
}


interface QItemRepository {
    fun findActiveForPurchase(ids: Set<Long>): List<Item>
    fun findAllItemTypeIdByIdIn(ids: List<Long>): List<Short>
}

@Repository
class QItemRepositoryImpl(
    private val queryFactory: JPAQueryFactory
) : QItemRepository {

    override fun findActiveForPurchase(ids: Set<Long>): List<Item> {
        val point = item.purchaseMethod.`in`(POINT, POINT_OR_PAID_CURRENCY).and(item.point.gt(0))
        val paid = item.purchaseMethod.`in`(PAID_CURRENCY, POINT_OR_PAID_CURRENCY).and(item.paidCurrencyPrice.gt(0))
        val free = item.purchaseMethod.isNull.and(item.isFree.isTrue).and(item.point.eq(0))
        return queryFactory.selectFrom(item)
            .where(item.id.`in`(ids), item.active.isTrue, point.or(paid).or(free))
            .setLockMode(LockModeType.PESSIMISTIC_READ)
            .fetch()
    }

    override fun findAllItemTypeIdByIdIn(ids: List<Long>): List<Short> {
        return queryFactory.select(item.itemType.id)
            .from(item)
            .where(item.id.`in`(ids))
            .fetch()
    }
}
