package com.example.running.domain.payment.model

object SupporterProducts {
    const val AD_REMOVAL = "AD_REMOVAL"
    const val PACK = "SUPPORTER_PACK"
    const val UPGRADE = "SUPPORTER_PACK_UPGRADE"

    fun canOffer(code: String, owned: Set<String>): Boolean = when (code) {
        AD_REMOVAL -> PACK !in owned && AD_REMOVAL !in owned
        PACK -> PACK !in owned && UPGRADE !in owned && AD_REMOVAL !in owned
        UPGRADE -> PACK !in owned && UPGRADE !in owned && AD_REMOVAL in owned
        else -> true
    }
}
