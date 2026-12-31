package com.example.running.domain.user.controller

import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.follow.repository.FollowRepository
import com.example.running.common.service.S3Service
import com.example.running.domain.activitylog.service.ActivityLogRetentionService
import com.example.running.domain.auth.entity.OAuthToken
import com.example.running.domain.auth.service.AppleTokenRevokeService
import com.example.running.domain.auth.service.OAuthTokenService
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.domain.garmin.service.GarminConnectionService
import com.example.running.domain.notification.service.NotificationService
import com.example.running.domain.payment.service.PaymentAccountService
import com.example.running.domain.payment.service.dto.PaymentEntitlementsDto
import com.example.running.domain.user.dto.UserDataDto
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.entity.UserAccount
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.UserAccountService
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.domain.user.service.UserService
import com.example.running.exception.ControllerAdvice
import com.example.running.security.vo.AuthenticationVo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.LocalDateTime
import kotlin.test.*

class UserProfileHttpTest {
    private val payments = mock(PaymentAccountService::class.java)
    private val users = mock(UserRepository::class.java)
    private val accounts = mock(UserAccountService::class.java)
    private val tokens = mock(OAuthTokenService::class.java)
    private val apple = mock(AppleTokenRevokeService::class.java)
    private val notifications = mock(NotificationService::class.java)
    private val garmin = mock(GarminConnectionService::class.java)
    private val activityLogRetention = mock(ActivityLogRetentionService::class.java)
    private val storage = mock(S3Service::class.java)
    private val service = UserService(accounts, users, tokens, apple, notifications, garmin, activityLogRetention,
        mock(FollowRepository::class.java), payments)
    private val controller = UserController(accounts, service, mock(UserConfigurationService::class.java), storage)
    private val user = User(7).apply { updateProfile("Runner", "/profile-images/7/previous.jpg") }
    private val photo = MockMultipartFile("profileImage", byteArrayOf(1))

    init {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("test-user", null).apply { details = AuthenticationVo(7) }
        `when`(users.findByIdForUpdate(7)).thenReturn(user)
    }

    @AfterEach
    fun cleanup() = SecurityContextHolder.clearContext()

    @Test
    fun `profile includes the authenticated users ad status without creating a billing account`() {
        val profile = UserDataDto(7, "Runner", null, AuthorityType.USER,
            0, emptySet(), 1, false, "#000000")
        `when`(users.getUserDataDtoById(7)).thenReturn(profile)
        `when`(payments.getEntitlements(7)).thenReturn(PaymentEntitlementsDto(listOf("AD_REMOVAL")))
        MockMvcBuilders.standaloneSetup(controller).build().perform(get("/api/v1/users/me"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isAdFree").value(true))
            .andExpect(jsonPath("$.ownedProductCodes").doesNotExist())
        verify(payments, never()).getOrCreateAccount(anyLong())
    }

    @Test
    fun `failed Apple revocation keeps the profile and credentials until a successful retry`() {
        val account = UserAccount(user, AccountTypeName.APPLE.id, "example@example.test", null)
        `when`(tokens.findAllByUserId(7)).thenReturn(listOf(OAuthToken(account, "example-token")))
        `when`(apple.revokeTokens(listOf("example-token"))).thenReturn(false, true)
        val mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(ControllerAdvice()).build()

        mvc.perform(delete("/api/v1/users/me"))
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.code").value("APPLE_TOKEN_REVOCATION_FAILED"))
        assertTrue(user.isEnabled)
        assertFalse(user.isDeleted)
        assertEquals("Runner", user.nickname)
        assertEquals("/profile-images/7/previous.jpg", user.profileImageUrl)
        verify(tokens, never()).deleteAllByUserId(7)
        verifyNoInteractions(storage, accounts, notifications, garmin, activityLogRetention)

        mvc.perform(delete("/api/v1/users/me")).andExpect(status().isOk)
        assertTrue(user.isDeleted)
        verify(tokens).deleteAllByUserId(7)
        verify(activityLogRetention).schedulePurgeOnWithdrawal(eq(7L), any(LocalDateTime::class.java) ?: LocalDateTime.MIN)
        verify(storage).deleteProfileImage("/profile-images/7/previous.jpg")
    }

    @Test
    fun `nickname edits keep the current photo and a replacement removes only the old object`() {
        val renamed = controller.updateProfile("Updated", null)
        assertEquals("/profile-images/7/previous.jpg", renamed.profileImageUrl)
        verifyNoInteractions(storage)

        `when`(storage.uploadProfileImage(7, photo)).thenReturn("/profile-images/7/new.jpg")
        val updated = controller.updateProfile(null, photo)
        assertEquals("Updated", updated.nickname)
        assertEquals("/profile-images/7/new.jpg", updated.profileImageUrl)
        verify(storage).deleteProfileImage("/profile-images/7/previous.jpg")
        verify(storage, never()).deleteProfileImage("/profile-images/7/new.jpg")
    }

    @Test
    fun `upload failure keeps the previous photo`() {
        `when`(storage.uploadProfileImage(7, photo)).thenThrow(IllegalStateException("upload failed"))
        assertFailsWith<IllegalStateException> { controller.updateProfile(null, photo) }
        verify(storage, never()).deleteProfileImage(anyString())
        assertEquals("/profile-images/7/previous.jpg", user.profileImageUrl)
    }

    @Test
    fun `failed profile save discards only the new upload`() {
        `when`(storage.uploadProfileImage(7, photo)).thenReturn("/profile-images/7/new.jpg")
        `when`(users.findByIdForUpdate(7)).thenThrow(IllegalStateException("storage unavailable"))
        assertFailsWith<IllegalStateException> { controller.updateProfile("Updated", photo) }
        verify(storage).deleteProfileImage("/profile-images/7/new.jpg")
        verify(storage, never()).deleteProfileImage("/profile-images/7/previous.jpg")
    }
}
