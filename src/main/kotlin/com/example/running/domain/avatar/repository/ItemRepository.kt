package com.example.running.domain.avatar.repository

import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.entity.QItem.Companion.item
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

interface ItemRepository: JpaRepository<Item, Long>, QItemRepository {
    @Query(value = "SELECT * FROM item WHERE id IN (:ids) AND is_active = 1 LOCK IN SHARE MODE", nativeQuery = true)
    fun findActiveForPurchase(@Param("ids") ids: Set<Long>): List<Item>

    @Query(value = "SELECT * FROM item WHERE is_active = 1 AND is_default = 1 LOCK IN SHARE MODE", nativeQuery = true)
    fun findActiveDefaults(): List<Item>

    @Query("SELECT i FROM Item i WHERE i.active = true AND i.itemType.id IN (1, 2, 3, 4)")
    fun findActiveEquipment(): List<Item>
}


interface QItemRepository {
    fun findAllItemTypeIdByIdIn(ids: List<Long>): List<Short>
}

@Repository
class QItemRepositoryImpl(
    private val queryFactory: JPAQueryFactory
) : QItemRepository {

    override fun findAllItemTypeIdByIdIn(ids: List<Long>): List<Short> {
        return queryFactory.select(item.itemType.id)
            .from(item)
            .where(item.id.`in`(ids))
            .fetch()
    }
}
