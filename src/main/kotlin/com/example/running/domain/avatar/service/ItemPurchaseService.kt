package com.example.running.domain.avatar.service

import com.example.running.domain.activitylog.aspect.RecordActivityLog
import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.controller.dto.ItemPaymentRequest
import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.enums.ItemPaymentMethod
import com.example.running.domain.point.enums.PointTypeName
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.point.service.dto.PointUsageDto
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.wallet.service.PaidCurrencyService
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
class ItemPurchaseService(
    private val userItemService: UserItemService,
    private val itemService: ItemService,
    private val userPointService: UserPointService,
    private val users: UserRepository,
    private val currency: PaidCurrencyService,
) {
    // 기존 앱의 itemIds 요청은 포인트 구매와 무료 수령만 허용한다.
    @RecordActivityLog(ActivityLogType.ITEM_PURCHASE)
    fun purchase(userId: Long, itemIds: List<Long>): Boolean {
        return purchase(userId, itemIds.distinct(), emptyMap())
    }

    @RecordActivityLog(ActivityLogType.ITEM_PURCHASE)
    fun checkout(userId: Long, items: List<ItemPaymentRequest>): Boolean {
        val payments = items.associateBy { it.itemId }
        if (payments.size != items.size) throw ApiException("중복된 아이템입니다.", HttpStatus.BAD_REQUEST)
        return purchase(userId, payments.keys.toList(), payments)
    }

    private fun purchase(userId: Long, itemIds: List<Long>, payments: Map<Long, ItemPaymentRequest>): Boolean {
        val items = itemService.getPurchasableItems(itemIds)
        if (items.any { AvatarAssets.hidden(it.name) }) {
            throw ApiException("구매할 수 없는 상품입니다.", HttpStatus.BAD_REQUEST)
        }
        if (AvatarAssets.hidden(AvatarAssets.DEFAULT_SHOE) && items.any { it.itemType.id.toInt() == 3 && !it.isFree } &&
            itemService.getDefaultItems().any { it.name == AvatarAssets.DEFAULT_SHOE }
        ) {
            throw ApiException("하의와 신발이 분리되었습니다. 앱 업데이트 후 구매해 주세요.", HttpStatus.CONFLICT)
        }

        val paidPrices = mutableMapOf<Long, Int>()
        var points = 0L
        for (item in items) {
            val payment = payments[item.id]
            val method = if (payment != null) payment.paymentMethod
                else if (item.isFree) null else ItemPaymentMethod.POINT
            val price = item.priceFor(method)
            if (payment != null && payment.price != price) {
                throw ApiException("아이템 가격이 변경되었습니다.", HttpStatus.CONFLICT)
            }
            if (method == ItemPaymentMethod.PAID_CURRENCY) paidPrices[item.id] = price
            else points += price
        }
        // 러닝 적립도 포인트 잔액을 잠근 다음 회원을 참조하는 이력을 쓴다.
        val balance = if (points > 0) userPointService.lockBalanceForPurchase(userId, points) else null
        users.findByIdForUpdate(userId)?.takeIf { it.isEnabled && !it.isDeleted }
            ?: throw ApiException("사용자를 찾을 수 없습니다.", HttpStatus.NOT_FOUND)
        userItemService.verifyUserNotHaveItems(userId, itemIds)
        val granted = userItemService.saveAll(userId, items)
        if (paidPrices.isNotEmpty()) {
            currency.spend(userId, granted.filter { it.item.id in paidPrices }.associate {
                it.id to paidPrices.getValue(it.item.id)
            })
        }
        for (grant in granted) {
            val item = grant.item
            if (item.id !in paidPrices && item.point > 0) {
                userPointService.updateLockedBalance(checkNotNull(balance), PointUsageDto(userId = userId, point = -item.point,
                    pointTypeId = PointTypeName.PURCHASE_ITEM.id, itemId = item.id))
            }
        }
        return points > 0 || paidPrices.isNotEmpty()
    }

    private fun Item.priceFor(method: ItemPaymentMethod?): Int = when (method) {
        ItemPaymentMethod.POINT -> point.takeIf { purchaseMethod?.allowsPoint == true && it > 0 }
        ItemPaymentMethod.PAID_CURRENCY -> paidCurrencyPrice?.takeIf { purchaseMethod?.allowsPaidCurrency == true && it > 0 }
        null -> 0.takeIf { purchaseMethod == null && isFree && point == 0 }
    } ?: throw ApiException("선택한 수단으로 구매할 수 없습니다.", HttpStatus.BAD_REQUEST)
}
