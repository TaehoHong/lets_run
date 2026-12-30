package com.example.running.domain.payment.port

interface PaymentUserPort {
    fun findActiveAccountUuid(userId: Long): String?
    fun lockActiveUser(userId: Long)
}
