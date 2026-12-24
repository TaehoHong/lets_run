package com.example.running.domain.follow.controller.dto

import com.fasterxml.jackson.databind.JsonNode

// Spring Web debug logging uses the request object's string representation.
data class FriendCodeRequest(val code: JsonNode? = null) {
    override fun toString() = "FriendCodeRequest"
}

data class InvitationTokenRequest(val token: JsonNode? = null) {
    override fun toString() = "InvitationTokenRequest"
}

data class InvitationActionRequest(val invitationId: JsonNode? = null) {
    override fun toString() = "InvitationActionRequest"
}

data class FriendSharingRequest(val sharing: JsonNode? = null) {
    override fun toString() = "FriendSharingRequest"
}
