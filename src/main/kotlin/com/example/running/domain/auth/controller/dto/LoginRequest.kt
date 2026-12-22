package com.example.running.domain.auth.controller.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

class LoginRequest(

    @field:NotBlank
    @field:Size(max = 128)
    val email: String,

    @field:NotBlank
    @field:Size(max = 72)
    val password: String,
)
