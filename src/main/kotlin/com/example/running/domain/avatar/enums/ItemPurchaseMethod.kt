package com.example.running.domain.avatar.enums

enum class ItemPurchaseMethod {
    POINT,
    POINT_OR_PAID_CURRENCY,
    PAID_CURRENCY,
    CASH;

    val allowsPoint get() = this == POINT || this == POINT_OR_PAID_CURRENCY
    val allowsPaidCurrency get() = this == PAID_CURRENCY || this == POINT_OR_PAID_CURRENCY
}
