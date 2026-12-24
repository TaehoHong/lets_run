package com.example.running.domain.follow.controller

import com.example.running.domain.follow.controller.dto.FriendCodeRequest
import com.example.running.domain.follow.controller.dto.FriendSharingRequest
import com.example.running.domain.follow.controller.dto.InvitationActionRequest
import com.example.running.domain.follow.controller.dto.InvitationTokenRequest
import com.example.running.domain.follow.service.FollowService
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import com.example.running.exception.ErrorResponse
import com.example.running.helper.authenticateWithUser
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataAccessException
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.*
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
@RequestMapping("/api/v1/friends")
class FollowController(private val service: FollowService) {
    private val logger = KotlinLogging.logger {}

    @GetMapping("/me")
    fun getMe() = authenticateWithUser(service::getMe)

    @PostMapping("/lookup")
    fun lookup(@RequestBody request: FriendCodeRequest) = authenticateWithUser { service.lookup(it, code(request)) }

    @GetMapping("/following")
    fun following() = authenticateWithUser(service::following)

    @GetMapping("/followers")
    fun followers() = authenticateWithUser(service::followers)

    @PutMapping("/following")
    fun follow(@RequestBody request: FriendCodeRequest) {
        authenticateWithUser { service.follow(it, code(request)) }
    }

    @PostMapping("/invitations")
    fun issueInvitation() = authenticateWithUser(service::issueInvitation)

    @PostMapping("/invitations/open")
    fun openInvitation(@RequestBody request: InvitationTokenRequest) = authenticateWithUser {
        val token = request.token?.textValue() ?: throw ApiException(ApiError.INVALID_FRIEND_REQUEST)
        service.openInvitation(it, token)
    }

    @GetMapping("/invitations/pending")
    fun pendingInvitations() = authenticateWithUser(service::pendingInvitations)

    @PostMapping("/invitations/accept")
    fun acceptInvitation(@RequestBody request: InvitationActionRequest) {
        authenticateWithUser { service.acceptInvitation(it, invitationId(request)) }
    }

    @PostMapping("/invitations/dismiss")
    fun dismissInvitation(@RequestBody request: InvitationActionRequest) {
        authenticateWithUser { service.dismissInvitation(it, invitationId(request)) }
    }

    private fun invitationId(request: InvitationActionRequest): Long =
        request.invitationId?.takeIf { it.isIntegralNumber && it.canConvertToLong() && it.longValue() > 0 }
            ?.longValue() ?: throw ApiException(ApiError.INVALID_FRIEND_REQUEST)

    @DeleteMapping("/following/{targetId}")
    fun unfollow(@PathVariable targetId: Long) {
        authenticateWithUser {
            if (targetId <= 0) throw ApiException(ApiError.INVALID_FRIEND_REQUEST)
            service.unfollow(it, targetId)
        }
    }

    @PutMapping("/sharing")
    fun sharing(@RequestBody request: FriendSharingRequest) {
        authenticateWithUser { userId ->
            val value = request.sharing?.takeIf { it.isBoolean }
                ?: throw ApiException(ApiError.INVALID_FRIEND_REQUEST)
            service.setSharing(userId, value.booleanValue())
        }
    }

    @GetMapping("/ranking")
    fun ranking() = authenticateWithUser(service::ranking)

    @ExceptionHandler(HttpMessageNotReadableException::class, MethodArgumentTypeMismatchException::class)
    fun invalidRequest(): ResponseEntity<ErrorResponse> {
        val error = ApiError.INVALID_FRIEND_REQUEST
        return ResponseEntity(ErrorResponse(error.message, code = error.code), error.status)
    }

    @ExceptionHandler(DataAccessException::class)
    fun dataAccessFailed(error: DataAccessException): ResponseEntity<ErrorResponse> {
        logger.error { "Friend data access failed (${error.javaClass.simpleName})" }
        return ResponseEntity.internalServerError().body(ErrorResponse("Friend operation unavailable"))
    }

    private fun code(request: FriendCodeRequest): String =
        request.code?.textValue() ?: throw ApiException(ApiError.INVALID_FRIEND_CODE)
}
