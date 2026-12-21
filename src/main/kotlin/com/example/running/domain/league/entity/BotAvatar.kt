package com.example.running.domain.league.entity

data class BotAvatar(
    val hairItemId: Long,
    val topItemId: Long,
    val bottomItemId: Long,
    val shoeItemId: Long?,
    val hairColor: String,
) {
    fun itemIds(): List<Long> = listOfNotNull(hairItemId, topItemId, bottomItemId, shoeItemId)
}
