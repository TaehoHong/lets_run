package com.example.running.domain.payment.controller

import com.example.running.domain.payment.controller.dto.VerifyPurchaseRequest
import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.service.PaymentAccountService
import com.example.running.domain.payment.service.PurchaseService
import com.example.running.helper.authenticateWithUser
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.*

private const val MAX_STORE_SKU_LENGTH = 255

@RestController
@RequestMapping("/api/v1/billing")
class PaymentController(
    private val accounts: PaymentAccountService,
    private val purchases: PurchaseService,
) {
    @ModelAttribute
    fun noCache(response: HttpServletResponse) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
    }

    @GetMapping("/entitlements")
    fun entitlements() = authenticateWithUser { accounts.getEntitlements(it) }

    @GetMapping("/me")
    fun me() = authenticateWithUser { accounts.getOrCreateAccount(it) }

    @PostMapping("/verify")
    fun verify(@RequestBody request: VerifyPurchaseRequest) = authenticateWithUser { userId ->
        if (request.storeSku.isBlank() || request.storeSku.length > MAX_STORE_SKU_LENGTH) throw InvalidPurchaseException()
        val source = if (request.restore) ChangeSource.RESTORE else ChangeSource.PURCHASE
        purchases.verifyAndRecord(userId, request.platform, request.proof, request.storeSku, source).result
    }
}
