package com.example.running.domain.avatar.controller

import com.example.running.domain.avatar.controller.dto.ItemCatalogProgressResponse
import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.controller.dto.ItemSearchResponse
import com.example.running.domain.avatar.service.ItemService
import com.example.running.domain.common.dto.CursorResult
import com.example.running.helper.authenticateWithUser
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RequestMapping("/api/v1/item-catalog")
@RestController
class ItemCatalogController(private val itemService: ItemService) {

    @GetMapping("/items")
    fun getItems(@ModelAttribute request: ItemSearchRequest): CursorResult<ItemSearchResponse> =
        authenticateWithUser { userId ->
            itemService.getCatalogItemPage(userId, request).of(::ItemSearchResponse)
        }

    @GetMapping("/progress")
    fun getProgress(): ItemCatalogProgressResponse =
        authenticateWithUser(itemService::getCatalogProgress)
}
