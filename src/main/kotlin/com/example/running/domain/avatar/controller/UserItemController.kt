package com.example.running.domain.avatar.controller

import com.example.running.domain.app.service.AppVersionService
import com.example.running.domain.avatar.controller.dto.PurchaseItemRequest
import com.example.running.domain.avatar.service.ItemPurchaseService
import com.example.running.exception.ApiException
import com.example.running.helper.authenticateWithUser
import org.springframework.http.HttpStatus
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RequestMapping("/api/v1/user-items")
@RestController
class UserItemController(
    private val itemPurchaseService: ItemPurchaseService,
    private val appVersionService: AppVersionService
) {

    @PostMapping
    fun purchaseItem(
        @RequestBody request: PurchaseItemRequest,
        @RequestHeader headers: HttpHeaders
    ) {
        appVersionService.requireItemVersion(headers)
        authenticateWithUser { userId ->
            when {
                request.items != null && request.itemIds == null -> itemPurchaseService.checkout(userId, request.items)
                request.itemIds != null && request.items == null -> itemPurchaseService.purchase(userId, request.itemIds)
                else -> throw ApiException("구매할 아이템을 확인해 주세요.", HttpStatus.BAD_REQUEST)
            }
        }
    }
}
