package com.example.running.domain.auth.controller

import com.example.running.config.PasswordEncoderConfig
import com.example.running.domain.auth.service.OAuthService
import com.example.running.domain.auth.service.OAuthTokenService
import com.example.running.domain.auth.service.UserSignUpService
import com.example.running.domain.auth.service.dto.OAuthAccountInfoDto
import com.example.running.domain.auth.service.dto.OAuthLoginResultDto
import com.example.running.domain.auth.service.dto.UserCreationDto
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.entity.UserAccount
import com.example.running.domain.user.service.UserAccountService
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.domain.user.service.UserService
import com.example.running.exception.ControllerAdvice
import com.example.running.security.SecurityConfig
import com.example.running.security.filter.AuthenticationFilter
import com.example.running.security.service.CustomAccessDeniedHandler
import com.example.running.security.service.JwtAuthenticationEntryPoint
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import jakarta.servlet.Filter
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.mock.web.MockServletContext
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.test.context.support.TestPropertySourceUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestLoginHttpTest {
    @Configuration
    @EnableWebMvc
    class TestConfiguration {
        @Bean fun mapper(): ObjectMapper = jacksonObjectMapper()
        @Bean fun oauth(): OAuthService = mock(OAuthService::class.java)
        @Bean fun oauthTokens(): OAuthTokenService = mock(OAuthTokenService::class.java)
        @Bean fun users(): UserService = mock(UserService::class.java)
        @Bean fun accounts(): UserAccountService = mock(UserAccountService::class.java)
        @Bean fun agreements(): UserAgreementService = mock(UserAgreementService::class.java)
        @Bean fun avatars(): AvatarService = mock(AvatarService::class.java)
        @Bean fun points(): UserPointService = mock(UserPointService::class.java)
        @Bean fun tokens(): TokenService = TokenService("synthetic-token-secret-for-test-login")
    }

    @Test
    fun `two provisioned emails get distinct user IDs and can sign in again`() {
        withContext("develop") { context, mvc ->
            val accounts = context.getBean(UserAccountService::class.java)
            val users = context.getBean(UserService::class.java)
            val agreements = context.getBean(UserAgreementService::class.java)
            val tokens = context.getBean(TokenService::class.java)
            val mapper = context.getBean(ObjectMapper::class.java)
            val saved = mutableMapOf<Pair<String, AccountTypeName>, UserAccount>()
            saved[FIRST_EMAIL to AccountTypeName.GOOGLE] =
                UserAccount(User(8), AccountTypeName.GOOGLE.id, FIRST_EMAIL, null)
            var nextUserId = 21L
            listOf(FIRST_EMAIL, SECOND_EMAIL).forEach { email ->
                `when`(accounts.getByEmailAndAccountType(email, AccountTypeName.SELF)).thenAnswer {
                    saved[email to AccountTypeName.SELF]
                }
            }
            val matcher = any(UserCreationDto::class.java)
                ?: UserCreationDto(FIRST_EMAIL, accountType = AccountTypeName.SELF, nickname = "Unused")
            `when`(users.save(matcher)).thenAnswer {
                val creation = it.getArgument<UserCreationDto>(0)
                val user = User(nextUserId++).apply { nickname = creation.nickname }
                saved[creation.email to creation.accountType] =
                    UserAccount(user, creation.accountType.id, creation.email, null)
                user
            }
            `when`(agreements.isAllTermsAgreed(22)).thenReturn(true)

            for ((email, password, userId) in listOf(
                Triple(" Runner-A@example.test ", FIRST_PASSWORD, 21L),
                Triple(SECOND_EMAIL, SECOND_PASSWORD, 22L),
                Triple(FIRST_EMAIL, FIRST_PASSWORD, 21L),
            )) {
                val response = login(mvc, email, password).andExpect(status().isOk)
                    .andReturn().response.contentAsString
                val body = mapper.readTree(response)
                assertEquals(userId, body["userId"].asLong())
                val access = body["accessToken"].asText()
                assertTrue(tokens.verify("Bearer $access"))
                assertEquals(userId.toString(), tokens.getId(access))
                assertEquals(userId.toString(), tokens.getId(body["refreshToken"].asText()))
                assertEquals(userId == 22L, tokens.hasAgreedAccessClaims("Bearer $access"))
            }
            assertEquals(3, saved.size)
        }
    }

    @Test
    fun `wrong password and unregistered email return the same error without creating users`() {
        withContext("develop") { context, mvc ->
            for ((email, password) in listOf(FIRST_EMAIL to SECOND_PASSWORD, "other@example.test" to FIRST_PASSWORD)) {
                login(mvc, email, password).andExpect(status().isUnauthorized)
                    .andExpect(jsonPath("$.code").value("INVALID_TEST_LOGIN"))
            }
            val malformed = mvc.perform(post("/api/v1/auth/test-login").contentType("application/json")
                .content("""{"email":"$FIRST_EMAIL","password":"$FIRST_PASSWORD",broken}"""))
                .andExpect(status().isBadRequest).andReturn().response.contentAsString
            assertFalse(malformed.contains(FIRST_PASSWORD))
            verifyNoInteractions(context.getBean(UserService::class.java), context.getBean(UserAccountService::class.java))
        }
    }

    @Test
    fun `the login route requires both an eligible profile and explicit accounts`() {
        for (profiles in listOf(
            arrayOf("dev"), arrayOf("test-login"), arrayOf("production"), arrayOf("develop", "production"),
            arrayOf("dev", "test-login", "production"), arrayOf("dev", "test-login", "prod"),
        )) {
            withContext(*profiles) { _, mvc ->
                login(mvc, FIRST_EMAIL, FIRST_PASSWORD).andExpect(status().isNotFound)
            }
        }
        withContext("develop", configured = false) { _, mvc ->
            login(mvc, FIRST_EMAIL, FIRST_PASSWORD).andExpect(status().isNotFound)
        }
    }

    @Test
    fun `develop accepts only Apple OAuth and production keeps both providers`() {
        for (profile in listOf("develop", "production")) withContext(profile) { context, mvc ->
            val oauth = context.getBean(OAuthService::class.java)
            val accounts = context.getBean(UserAccountService::class.java)
            for (provider in listOf(AccountTypeName.APPLE, AccountTypeName.GOOGLE)) {
                val request = get("/api/v1/oauth/${provider.name.lowercase()}").param("code", "sample")
                if (profile == "develop" && provider == AccountTypeName.GOOGLE) {
                    mvc.perform(request).andExpect(status().isBadRequest)
                    verify(oauth, never()).getOAuthLoginResult(provider, "sample")
                    continue
                }
                val account = UserAccount(User(8), provider.id, FIRST_EMAIL, null)
                `when`(accounts.getByEmailAndAccountType(FIRST_EMAIL, provider)).thenReturn(account)
                `when`(oauth.getOAuthLoginResult(provider, "sample"))
                    .thenReturn(OAuthLoginResultDto(OAuthAccountInfoDto(FIRST_EMAIL, null), "refresh"))
                mvc.perform(request).andExpect(status().isOk).andExpect(jsonPath("$.accessToken").isNotEmpty)
                verify(context.getBean(OAuthTokenService::class.java)).saveOrUpdate(account, "refresh")
            }
        }
    }

    private fun withContext(
        vararg profiles: String,
        configured: Boolean = true,
        test: (AnnotationConfigWebApplicationContext, MockMvc) -> Unit,
    ) {
        AnnotationConfigWebApplicationContext().use { context ->
            context.servletContext = MockServletContext()
            context.environment.setActiveProfiles(*profiles)
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "token.expiration.access=3600", "token.expiration.refresh=7200")
            if (configured) {
                TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                    "RUNTAEHO_TEST_LOGIN_ACCOUNTS=$accountConfig")
            }
            context.register(TestConfiguration::class.java, OAuthController::class.java, PasswordEncoderConfig::class.java,
                UserSignUpService::class.java, TestLoginController::class.java, ControllerAdvice::class.java,
                SecurityConfig::class.java, AuthenticationFilter::class.java,
                JwtAuthenticationEntryPoint::class.java, CustomAccessDeniedHandler::class.java)
            context.refresh()
            val mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
            test(context, mvc)
        }
    }

    private fun login(mvc: MockMvc, email: String, password: String) =
        mvc.perform(post("/api/v1/auth/test-login").contentType("application/json")
            .content("""{"email":"$email","password":"$password"}"""))

    companion object {
        private const val FIRST_EMAIL = "runner-a@example.test"
        private const val SECOND_EMAIL = "runner-b@example.test"
        private const val FIRST_PASSWORD = "fixture-password-a"
        private const val SECOND_PASSWORD = "fixture-password-b"
        private val accountConfig by lazy {
            val encoder = BCryptPasswordEncoder(11)
            jacksonObjectMapper().writeValueAsString(mapOf(
                FIRST_EMAIL to encoder.encode(FIRST_PASSWORD), SECOND_EMAIL to encoder.encode(SECOND_PASSWORD),
            ))
        }
    }
}
