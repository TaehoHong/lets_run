package com.example.running.domain.avatar.repository

import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.entity.QItem.Companion.item
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface ItemRepository: JpaRepository<Item, Long>, QItemRepository {
    fun findAllByNameIn(names: List<String>): List<Item>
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
