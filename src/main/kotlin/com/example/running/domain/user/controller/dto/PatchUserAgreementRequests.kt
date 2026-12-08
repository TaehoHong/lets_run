package com.example.running.domain.user.controller.dto

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode

class PatchUserAgreementRequests(
    val requests: List<PatchUserAgreementRequest?>,
    val snapshot: String? = null
)

class PatchUserAgreementRequest(
    @JsonProperty("termId") private val termIdValue: JsonNode?,
    @JsonProperty("isAgreed") private val agreedValue: JsonNode?,
) {
    val termId: Int?
        get() = termIdValue?.takeIf { it.isIntegralNumber && it.canConvertToInt() }?.intValue()
    val isAgreed: Boolean?
        get() = agreedValue?.takeIf { it.isBoolean }?.booleanValue()
}
