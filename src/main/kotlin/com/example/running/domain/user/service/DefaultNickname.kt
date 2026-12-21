package com.example.running.domain.user.service

private const val NICKNAME_CHARACTERS = "abcdefghijklmnopqrstuvwxyz0123456789"

internal fun generateDefaultNickname(): String = buildString {
    append("태호군-")
    repeat(6) { append(NICKNAME_CHARACTERS.random()) }
}
