package com.example.running.domain.wallet.controller

import com.example.running.domain.wallet.service.PaidCurrencyService
import com.example.running.helper.authenticateWithUser
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class PaidCurrencyController(private val currency: PaidCurrencyService) {
    @GetMapping("/api/v1/paid-currency")
    fun getBalance() = authenticateWithUser { userId -> PaidCurrencyBalance(currency.balance(userId)) }
}

data class PaidCurrencyBalance(val balance: Long)
