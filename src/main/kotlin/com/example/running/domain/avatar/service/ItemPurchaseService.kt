package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.activitylog.aspect.RecordActivityLog
import com.example.running.domain.point.enums.PointTypeName
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.point.service.dto.PointUsageDto
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class ItemPurchaseService (
    private val userItemService: UserItemService,
    private val itemService: ItemService,
    private val userPointService: UserPointService
) {

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    @RecordActivityLog(ActivityLogType.ITEM_PURCHASE)
    fun purchase(userId: Long, itemIds: List<Long>) {
        val items = itemService.getPurchasableItems(itemIds)
        if (items.any { AvatarAssets.hidden(it.name) }) {
            throw ApiException("구매할 수 없는 상품입니다.", HttpStatus.BAD_REQUEST)
        }
        if (AvatarAssets.legacy && items.any { it.itemType.id.toInt() == 3 && it.point > 0 } &&
            itemService.getDefaultItems().any { it.name == AvatarAssets.DEFAULT_SHOE }
        ) {
            throw ApiException("하의와 신발이 분리되었습니다. 앱 업데이트 후 구매해 주세요.", HttpStatus.CONFLICT)
        }
        // Keep the balance lock through the ownership check, grant and ledger writes.
        userPointService.verifyPoint(userId, items.sumOf { it.point.toLong() })
        userItemService.verifyUserNotHaveItems(userId, itemIds)
        userItemService.saveAll(userId, items).forEach {
            userPointService.updatePoint(
                PointUsageDto(
                    userId = userId,
                    point = -it.item.point,
                    pointTypeId = PointTypeName.PURCHASE_ITEM.id,
                    itemId = it.item.id
                )
            )
        }
    }
}
