package com.example.running.domain.avatar.repository

import com.example.running.domain.avatar.entity.QUserItem.Companion.userItem
import com.example.running.domain.avatar.entity.UserItem
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

interface UserItemRepository: JpaRepository<UserItem, Long>, QUserItemRepository

interface QUserItemRepository {
    fun findAllItemIdByUserIdAndItemIds(userId: Long, itemIds: List<Long>): List<Long>
    fun findOwnedItems(userId: Long, itemIds: List<Long>): List<UserItem>
    fun findPermanentItemIds(userId: Long, itemIds: List<Long>): Set<Long>
}


@Repository
class QUserItemRepositoryImpl(private val queryFactory: JPAQueryFactory): QUserItemRepository {

    override fun findAllItemIdByUserIdAndItemIds(userId: Long, itemIds: List<Long>): List<Long> {
        return queryFactory.select(userItem.item.id)
            .from(userItem)
            .where(ownedItems(userId, itemIds))
            .fetch()
    }

    override fun findOwnedItems(userId: Long, itemIds: List<Long>): List<UserItem> {
        return queryFactory.selectFrom(userItem)
            .innerJoin(userItem.item).fetchJoin()
            .where(ownedItems(userId, itemIds))
            // 같은 아이템은 영구 보유, 만료가 늦은 기간제 순으로 하나만 착용한다.
            .orderBy(userItem.expireDateTime.desc().nullsFirst(), userItem.id.asc())
            .fetch().distinctBy { it.item.id }
    }

    override fun findPermanentItemIds(userId: Long, itemIds: List<Long>): Set<Long> =
        queryFactory.select(userItem.item.id)
            .from(userItem)
            .where(ownedItems(userId, itemIds), userItem.expireDateTime.isNull)
            .fetch().toSet()

    private fun ownedItems(userId: Long, itemIds: List<Long>) =
        userItem.user.id.eq(userId)
            .and(userItem.item.id.`in`(itemIds))
            .and(validOwnership())
}

internal fun validOwnership() = userItem.isEnabled.isTrue
    .and(userItem.isExpired.isFalse)
    .and(userItem.expireDateTime.isNull.or(userItem.expireDateTime.gt(OffsetDateTime.now())))
