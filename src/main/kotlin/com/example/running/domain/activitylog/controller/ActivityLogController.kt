package com.example.running.domain.activitylog.controller

import com.example.running.domain.activitylog.controller.dto.ActivityLogBatchRequest
import com.example.running.domain.activitylog.model.ActivityLogEvent
import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.activitylog.service.ActivityLogService
import com.example.running.exception.ApiException
import com.example.running.exception.ErrorResponse
import com.example.running.helper.authenticateWithUser
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime
import java.time.ZoneOffset

@RestController
@RequestMapping("/api/v1/user-activity")
class ActivityLogController(private val activityLogService: ActivityLogService) {
    private val log = KotlinLogging.logger {}

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun record(@Valid @RequestBody request: ActivityLogBatchRequest) {
        authenticateWithUser { userId ->
            if (request.events.any { it.event !in APP_EVENTS }) {
                throw ApiException("Unsupported app activity", HttpStatus.BAD_REQUEST)
            }
            val entries = request.events.map { ActivityLogEvent(it.event, it.eventId) }
            try {
                activityLogService.saveAll(userId, entries, LocalDateTime.now(ZoneOffset.UTC))
            } catch (_: RuntimeException) {
                log.warn { "App activity log write failed, events=${entries.size}" }
                throw ApiException("Activity reporting temporarily unavailable", HttpStatus.SERVICE_UNAVAILABLE)
            }
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun invalidBody() = ErrorResponse("Invalid activity batch")

    private companion object {
        val APP_EVENTS = setOf(ActivityLogType.LOGOUT, ActivityLogType.RUN_SHARE, ActivityLogType.RUN_PAUSE, ActivityLogType.RUN_RESUME)
    }
}
