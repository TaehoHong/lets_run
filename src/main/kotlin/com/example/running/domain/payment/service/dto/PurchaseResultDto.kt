package com.example.running.domain.payment.service.dto

import com.example.running.domain.payment.enums.PurchaseStatus
import com.fasterxml.jackson.annotation.JsonProperty

data class PurchaseResultDto(
    val productCode: String,
    val status: PurchaseStatus,
    @get:JsonProperty("isConsumable") val isConsumable: Boolean = false,
)
