package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.point.enums.PointTypeName
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.point.service.dto.PointUsageDto
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ItemPurchaseService (
    private val userItemService: UserItemService,
    private val itemService: ItemService,
    private val userPointService: UserPointService
) {

    //결제 상태와 남은 포인트 반환값 추가 필요
    @Transactional(rollbackFor = [Exception::class])
    fun purchase(userId: Long, itemIds: List<Long>) {
        if (itemIds.isEmpty() || itemIds.distinct().size != itemIds.size) {
            throw ApiException("구매 목록을 확인해 주세요.", HttpStatus.BAD_REQUEST)
        }
        userItemService.lockAndCheckPurchase(userId, itemIds)
        val items = itemService.getAllByIds(itemIds)
        if (items.size != itemIds.size || items.any { !it.active || AvatarAssets.hidden(it.name) }) {
            throw ApiException("구매할 수 없는 상품입니다.", HttpStatus.BAD_REQUEST)
        }
        if (AvatarAssets.legacy && items.any { it.itemType.id.toInt() == 3 && it.point > 0 } &&
            itemService.getAllByNames(listOf(AvatarAssets.DEFAULT_SHOE)).any { it.active }
        ) {
            throw ApiException("하의와 신발이 분리되었습니다. 앱 업데이트 후 구매해 주세요.", HttpStatus.CONFLICT)
        }
        userPointService.verifyPoint(userId, items.sumOf { it.point.toLong() })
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