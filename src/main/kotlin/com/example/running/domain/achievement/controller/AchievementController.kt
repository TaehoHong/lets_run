package com.example.running.domain.achievement.controller

import com.example.running.domain.achievement.controller.dto.MainTitleRequest
import com.example.running.domain.achievement.service.AchievementService
import com.example.running.domain.achievement.service.TitleService
import com.example.running.exception.ApiError
import com.example.running.exception.ErrorResponse
import com.example.running.helper.authenticateWithUser
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class AchievementController(
    private val achievements: AchievementService,
    private val titles: TitleService,
) {
    @GetMapping("/achievements/me")
    fun getAchievements() = authenticateWithUser(achievements::getMine)

    @PostMapping("/achievements/check")
    fun check() = authenticateWithUser(achievements::check)

    @GetMapping("/titles/me")
    fun getTitles() = authenticateWithUser(titles::getMine)

    @PutMapping("/titles/main")
    fun setMainTitle(@RequestBody request: MainTitleRequest) =
        authenticateWithUser { userId -> titles.setMain(userId, request.titleId) }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun invalidRequest(): ResponseEntity<ErrorResponse> {
        val error = ApiError.BAD_REQUEST_FIELD_VALID_ERROR
        return ResponseEntity(ErrorResponse(error.message, code = error.code), error.status)
    }
}
