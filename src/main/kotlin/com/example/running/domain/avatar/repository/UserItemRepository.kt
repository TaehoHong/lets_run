package com.example.running.domain.avatar.repository

import com.example.running.domain.avatar.entity.QUserItem.Companion.userItem
import com.example.running.domain.avatar.entity.UserItem
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

interface UserItemRepository: JpaRepository<UserItem, Long>, QUserItemRepository {
    // The user row exists even before the first point credit. Lock before any consistent read.
    @Query(
        value = "SELECT u.id FROM user u LEFT JOIN user_point p ON p.user_id = u.id WHERE u.id = :userId FOR UPDATE",
        nativeQuery = true
    )
    fun lockBuyer(userId: Long): Long?
}
interface QUserItemRepository {
    fun findAllItemIdByUserIdAndItemIds(userId: Long, itemIds: List<Long>): List<Long>
    fun findOwnedItems(userId: Long, itemIds: List<Long>): List<UserItem>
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
            .fetch()
    }

    private fun ownedItems(userId: Long, itemIds: List<Long>) =
        userItem.user.id.eq(userId)
            .and(userItem.item.id.`in`(itemIds))
            .and(userItem.isEnabled.isTrue)
            .and(userItem.isExpired.isFalse)
            .and(userItem.expireDateTime.isNull.or(userItem.expireDateTime.gt(OffsetDateTime.now())))
}
