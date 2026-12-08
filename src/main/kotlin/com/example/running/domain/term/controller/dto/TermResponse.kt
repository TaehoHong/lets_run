package com.example.running.domain.term.controller.dto

import com.example.running.domain.term.entity.TermType
import com.fasterxml.jackson.annotation.JsonInclude

class TermResponses (
    val terms: List<TermResponse>,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val snapshot: String?
)

class TermResponse (
    val id: Int,
    val link: String,
    val type: TermType,
    val isRequired: Boolean,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val isAgreed: Boolean?
)
