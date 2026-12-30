package com.example.running.domain.payment.model

import com.example.running.domain.payment.enums.StorePlatformCode
import java.time.Instant

class StoreEvent(
    val platform: StorePlatformCode,
    val scope: String,
    val id: String,
    val type: String,
    val time: Instant,
    val proof: String?,
)
