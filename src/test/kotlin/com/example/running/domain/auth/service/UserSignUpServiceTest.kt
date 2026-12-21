package com.example.running.domain.auth.service

import com.example.running.domain.auth.service.dto.OAuthAccountInfoDto
import com.example.running.domain.auth.service.dto.UserCreationDto
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.entity.UserAccount
import com.example.running.domain.user.service.UserAccountService
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.domain.user.service.UserService
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UserSignUpServiceTest {
    private val users = mock(UserService::class.java)
    private val accounts = mock(UserAccountService::class.java)
    private val service = UserSignUpService(users, accounts, mock(AvatarService::class.java),
        mock(UserPointService::class.java), mock(UserAgreementService::class.java))
    private val user = User(7)
    private val type = AccountTypeName.GOOGLE
    private val email = "runner@example.test"
    private val account = UserAccount(user, type.id, email, null)

    @Test
    fun `signup without a provider nickname saves the default name`() {
        assertTrue(Regex("태호군-[a-z0-9]{6}").matches(signUp(null)))
    }

    @Test
    fun `signup preserves a nickname provided by the login provider`() {
        assertEquals("Runner", signUp("Runner"))
    }

    @Test
    fun `returning users keep their existing account`() {
        `when`(accounts.getByEmailAndAccountType(email, type)).thenReturn(account)
        assertEquals(account, service.signup(type, OAuthAccountInfoDto(email, null)))
        verifyNoInteractions(users)
    }

    private fun signUp(nickname: String?): String {
        `when`(accounts.getByEmailAndAccountType(email, type)).thenReturn(null, null, account)
        val matcher = any(UserCreationDto::class.java) ?: UserCreationDto(email, accountType = type, nickname = "")
        `when`(users.save(matcher)).thenAnswer { invocation ->
            user.nickname = invocation.getArgument<UserCreationDto>(0).nickname
            user
        }
        return service.signup(type, OAuthAccountInfoDto(email, nickname)).user.nickname
    }
}
