package com.example.running.domain.payment.controller

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.service.PaymentNotificationService
import com.fasterxml.jackson.databind.JsonNode
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/billing/notifications")
class PaymentNotificationController(private val notifications: PaymentNotificationService) {
    @PostMapping("/apple")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun apple(@RequestBody body: JsonNode) =
        notifications.receive(StorePlatformCode.APP_STORE, null, body)

    @PostMapping("/google")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun google(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @RequestBody body: JsonNode,
    ) = notifications.receive(StorePlatformCode.GOOGLE_PLAY, authorization, body)
}
