package com.example.running.domain.payment.controller.dto

import com.example.running.domain.payment.enums.StorePlatformCode

class VerifyPurchaseRequest(
    val platform: StorePlatformCode,
    val proof: String,
    val storeSku: String,
    val restore: Boolean = false,
)
