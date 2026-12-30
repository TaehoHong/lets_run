package com.example.running.domain.payment.adapter

import com.example.running.domain.avatar.entity.AvatarUserItem
import com.example.running.domain.avatar.entity.QAvatar.Companion.avatar
import com.example.running.domain.avatar.entity.QAvatarUserItem.Companion.avatarUserItem
import com.example.running.domain.avatar.entity.QUserItem.Companion.userItem
import com.example.running.domain.avatar.entity.QUserItem
import com.example.running.domain.avatar.repository.AvatarUserItemRepository
import com.example.running.domain.avatar.repository.UserItemRepository
import com.querydsl.jpa.JPAExpressions
import com.example.running.domain.payment.port.PurchaseInventory
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.LockModeType
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class LocalAvatarInventory(
    private val userItems: UserItemRepository,
    private val equipment: AvatarUserItemRepository,
    private val queryFactory: JPAQueryFactory,
    private val jdbc: JdbcClient,
) : PurchaseInventory {
    override fun findPermanentItemIds(userId: Long, itemIds: List<Long>): Set<Long> =
        userItems.findPermanentItemIds(userId, itemIds)

    override fun grant(userId: Long, itemIds: List<Long>): Map<Long, Long> {
        // 발급 ID를 별도 조회하지 않고 아이템별 지급 근거로 바로 연결한다.
        val granted = jdbc.sql("""
            INSERT INTO user_item (user_id, item_id, is_enabled, is_expired)
            SELECT :userId, i.id, 1, 0 FROM item i WHERE i.id IN (:itemIds)
            RETURNING item_id, id
        """).param("userId", userId)
            .param("itemIds", itemIds)
            .query(ResultSetExtractor { rows ->
                buildMap {
                    while (rows.next()) put(rows.getLong("item_id"), rows.getLong("id"))
                }
            })
        check(granted.size == itemIds.size) { "Missing product item" }
        refreshEquipment(userId, granted.values)
        return granted
    }

    override fun restore(userId: Long, userItemIds: List<Long>) =
        setEnabled(userId, userItemIds, true)

    override fun revoke(userId: Long, userItemIds: List<Long>) =
        setEnabled(userId, userItemIds, false)

    private fun setEnabled(userId: Long, userItemIds: List<Long>, enabled: Boolean) {
        // 착장 변경과 같은 아바타 행을 먼저 잠근다.
        queryFactory.select(avatar.id).from(avatar)
            .where(avatar.user.id.eq(userId))
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .fetch()
        queryFactory.update(userItem)
            .set(userItem.isEnabled, enabled)
            .where(userItem.user.id.eq(userId), userItem.id.`in`(userItemIds))
            .execute()
        refreshEquipment(userId, userItemIds)
    }

    private fun refreshEquipment(userId: Long, userItemIds: Collection<Long>) {
        val changed = QUserItem("changed")
        val affectedItems = JPAExpressions.select(changed.item.id).from(changed)
            .where(changed.user.id.eq(userId), changed.id.`in`(userItemIds))
        val equipped = queryFactory.selectFrom(avatarUserItem)
            .join(avatarUserItem.avatar, avatar)
            .join(avatarUserItem.userItem, userItem).fetchJoin()
            .where(avatar.user.id.eq(userId), userItem.user.id.eq(userId), userItem.item.id.`in`(affectedItems))
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .fetch()
        if (equipped.isEmpty()) return

        val itemIds = equipped.map { it.userItem.item.id }
        val owned = userItems.findOwnedItems(userId, itemIds).associateBy { it.item.id }
        for (slot in equipped) {
            val replacement = owned[slot.userItem.item.id]
            if (replacement?.id == slot.userItem.id) continue
            equipment.delete(slot)
            if (replacement != null) equipment.save(AvatarUserItem(slot.id.avatarId, replacement))
        }
    }
}
