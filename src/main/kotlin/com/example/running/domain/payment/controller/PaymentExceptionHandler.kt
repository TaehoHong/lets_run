package com.example.running.domain.payment.controller

import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.exception.ApiException
import com.example.running.exception.ErrorResponse
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.core.AuthenticationException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackageClasses = [PaymentController::class])
class PaymentExceptionHandler {
    private val log = KotlinLogging.logger {}

    // SDK 예외에는 구매 토큰이 포함된 요청 URL이나 응답 본문이 있을 수 있다.
    @ExceptionHandler(Exception::class)
    fun error(ex: Exception): ResponseEntity<ErrorResponse> {
        val (status, code) = when (ex) {
            is ApiException -> ex.status to ex.code
            is AuthenticationException -> HttpStatus.UNAUTHORIZED to "UNAUTHORIZED"
            is InvalidPurchaseException, is HttpMessageNotReadableException -> HttpStatus.BAD_REQUEST to "INVALID_PURCHASE"
            else -> HttpStatus.SERVICE_UNAVAILABLE to "BILLING_UNAVAILABLE"
        }
        log.warn { "Billing request failed, status=${status.value()}, type=${ex.javaClass.simpleName}" }
        return ResponseEntity(ErrorResponse("결제 정보를 확인할 수 없습니다.", code = code), status)
    }
}
