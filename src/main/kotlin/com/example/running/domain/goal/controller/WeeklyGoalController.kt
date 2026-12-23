package com.example.running.domain.goal.controller

import com.example.running.domain.goal.controller.dto.WeeklyGoalRequest
import com.example.running.domain.goal.service.WeeklyGoalService
import com.example.running.exception.ApiError
import com.example.running.exception.ErrorResponse
import com.example.running.helper.authenticateWithUser
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/weekly-goal")
class WeeklyGoalController(private val service: WeeklyGoalService) {

    @GetMapping
    fun get() = authenticateWithUser(service::get)

    @PutMapping
    fun update(@RequestBody request: WeeklyGoalRequest) =
        authenticateWithUser { userId -> service.update(userId, request.goalType, request.goalValue) }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun invalidRequest(): ResponseEntity<ErrorResponse> {
        val error = ApiError.BAD_REQUEST_FIELD_VALID_ERROR
        return ResponseEntity(ErrorResponse(error.message, code = error.code), error.status)
    }
}
