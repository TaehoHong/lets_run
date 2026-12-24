package com.example.running.domain.follow.controller

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.follow.controller.dto.FriendLookupResponse
import com.example.running.domain.follow.controller.dto.FriendProfileResponse
import com.example.running.domain.follow.controller.dto.FriendRankingEntry
import com.example.running.domain.follow.controller.dto.FriendRankingResponse
import com.example.running.domain.follow.controller.dto.FriendResponse
import com.example.running.domain.follow.controller.dto.InvitationLinkResponse
import com.example.running.domain.follow.controller.dto.InvitationResponse
import com.example.running.domain.follow.service.FollowService
import com.example.running.exception.ControllerAdvice
import com.example.running.security.SecurityConfig
import com.example.running.security.filter.AuthenticationFilter
import com.example.running.security.service.CustomAccessDeniedHandler
import com.example.running.security.service.JwtAuthenticationEntryPoint
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import jakarta.servlet.Filter
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.mock.web.MockServletContext
import org.springframework.test.context.support.TestPropertySourceUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor
import java.time.LocalDate
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FollowHttpTest {
    @Configuration
    @EnableWebMvc
    class Config {
        @Bean fun mapper(): ObjectMapper = jacksonObjectMapper()
        @Bean fun friends(): FollowService = mock(FollowService::class.java)
        @Bean fun tokens(): TokenService = mock(TokenService::class.java)
    }

    private lateinit var context: AnnotationConfigWebApplicationContext
    private lateinit var mvc: MockMvc
    private lateinit var friends: FollowService

    @BeforeEach
    fun setup() {
        context = AnnotationConfigWebApplicationContext().apply {
            servletContext = MockServletContext()
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(
                this, "token.expiration.access=3600", "token.expiration.refresh=7200",
            )
            register(Config::class.java, SecurityConfig::class.java, AuthenticationFilter::class.java,
                JwtAuthenticationEntryPoint::class.java, CustomAccessDeniedHandler::class.java,
                FollowController::class.java, InvitePageController::class.java, ControllerAdvice::class.java)
            refresh()
        }
        friends = context.getBean(FollowService::class.java)
        val tokens = context.getBean(TokenService::class.java)
        `when`(tokens.getId("runner")).thenReturn("7")
        `when`(tokens.getEmail("runner")).thenReturn("runner@example.test")
        `when`(tokens.getAuthorityType("runner")).thenReturn(AuthorityType.USER)
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
            .build()
    }

    @AfterEach
    fun cleanup() = context.close()

    @Test
    fun `anonymous callers cannot read a code or mutate sharing`() {
        mvc.perform(get("/api/v1/friends/me")).andExpect(status().isUnauthorized)
        mvc.perform(put("/api/v1/friends/sharing").contentType(MediaType.APPLICATION_JSON)
            .content("""{"sharing":true}""")).andExpect(status().isUnauthorized)
        verifyNoInteractions(friends)
    }

    @Test
    fun `code and ranking are scoped to the JWT owner and sent with no store`() {
        `when`(friends.getMe(7)).thenReturn(FriendProfileResponse("123ab456cd", false, 2, 1))
        `when`(friends.ranking(7)).thenReturn(FriendRankingResponse(
            LocalDate.parse("2026-12-14"), LocalDate.parse("2026-12-20"), 2,
            listOf(FriendRankingEntry(7, "Runner", null, 3400, 1, true))))

        mvc.perform(get("/api/v1/friends/me").header("Authorization", "Bearer runner"))
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
            .andExpect(content().json("""{"code":"123ab456cd","sharing":false,"followingCount":2,"followerCount":1}""", true))
        mvc.perform(get("/api/v1/friends/ranking").param("userId", "99").header("Authorization", "Bearer runner"))
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
            .andExpect(content().json("""
                {"startDate":"2026-12-14","endDate":"2026-12-20","followingCount":2,
                 "entries":[{"id":7,"nickname":"Runner","avatar":null,"distance":3400,"rank":1,"me":true}]}
            """.trimIndent(), true))
    }

    @ParameterizedTest
    @ValueSource(strings = ["{}", "{", """{"sharing":null}""", """{"sharing":"true"}""", """{"sharing":1}"""])
    fun `invalid sharing cannot opt an account into publication`(body: String) {
        mvc.perform(put("/api/v1/friends/sharing").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("INVALID_FRIEND_REQUEST"))
        verifyNoInteractions(friends)
    }

    @Test
    fun `code responses expose public fields and writes use only the JWT owner`() {
        `when`(friends.lookup(7, " aBc1d E2f3g ")).thenReturn(FriendLookupResponse(99, "Other", null, false))
        val code = """{"code":" aBc1d E2f3g ","userId":99}"""
        mvc.perform(post("/api/v1/friends/lookup").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content(code))
            .andExpect(status().isOk)
            .andExpect(content().json("""{"id":99,"nickname":"Other","avatar":null,"following":false}""", true))
        mvc.perform(put("/api/v1/friends/following").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content(code)).andExpect(status().isOk)
        verify(friends).follow(7, " aBc1d E2f3g ")
        mvc.perform(delete("/api/v1/friends/following/99").header("Authorization", "Bearer runner")
            .param("userId", "99")).andExpect(status().isOk)
        verify(friends).unfollow(7, 99)
        mvc.perform(put("/api/v1/friends/sharing").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content("""{"sharing":true,"userId":99}""")).andExpect(status().isOk)
        verify(friends).setSharing(7, true)
    }

    @Test
    fun `accepting an invitation needs a login and uses only the JWT owner`() {
        val body = """{"invitationId":31,"userId":99}"""
        mvc.perform(post("/api/v1/friends/invitations/accept").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(friends)
        mvc.perform(post("/api/v1/friends/invitations/accept").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk)
        verify(friends).acceptInvitation(7, 31)
        mvc.perform(post("/api/v1/friends/invitations/dismiss").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk)
        verify(friends).dismissInvitation(7, 31)
    }

    @Test
    fun `friend codes are not credentials for invitations`() {
        for (path in listOf("open", "accept", "dismiss")) {
            mvc.perform(post("/api/v1/friends/invitations/$path").header("Authorization", "Bearer runner")
                .contentType(MediaType.APPLICATION_JSON).content("""{"code":"abcde12345"}"""))
                .andExpect(status().isBadRequest)
        }
        verifyNoInteractions(friends)
    }

    @Test
    fun `invitation links and pending accounts are private`() {
        val base = "/api/v1/friends/invitations"
        val token = "a".repeat(32)
        val body = """{"token":"$token","userId":99}"""
        mvc.perform(post(base)).andExpect(status().isUnauthorized)
        mvc.perform(get("$base/pending")).andExpect(status().isUnauthorized)
        mvc.perform(post("$base/open").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(friends)
        val receipt = InvitationResponse(31, FriendResponse(12, "Friend", null))
        `when`(friends.issueInvitation(7)).thenReturn(InvitationLinkResponse(token))
        `when`(friends.openInvitation(7, token)).thenReturn(receipt)
        `when`(friends.pendingInvitations(7)).thenReturn(listOf(receipt))
        mvc.perform(post(base).header("Authorization", "Bearer runner")).andExpect(status().isOk)
            .andExpect(content().json("""{"token":"$token"}""", true))
        mvc.perform(get("$base/pending").header("Authorization", "Bearer runner")).andExpect(status().isOk)
            .andExpect(jsonPath("$[0].id").value(31)).andExpect(jsonPath("$[0].inviter.id").value(12))
        mvc.perform(post("$base/open").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk)
            .andExpect(content().json("""{"id":31,"inviter":{"id":12,"nickname":"Friend","avatar":null}}""", true))
        verify(friends).issueInvitation(7)
        verify(friends).pendingInvitations(7)
        verify(friends).openInvitation(7, token)
    }

    private fun page(path: String, userAgent: String, language: String = "ko-KR"): String =
        mvc.perform(get(path).header("User-Agent", userAgent).header("Accept-Language", language))
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
            .andReturn().response.contentAsString

    @Test
    fun `an anonymous visitor sees the escaped inviter and the way into the app for their phone`() {
        val token = "abcdef0123456789".repeat(2)
        `when`(friends.inviter(token)).thenReturn("<b>\"달리미")

        val iphone = page("/i/$token", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0)")
        assertTrue(iphone.contains("<h1>&lt;b&gt;&quot;달리미님이 함께 달리재요</h1>"), iphone)
        assertTrue(iphone.contains("""property="og:title" content="&lt;b&gt;&quot;달리미님이 함께 달리재요""""))
        assertTrue(iphone.contains("""property="og:image" content="https://dev-api-run-taeho.com/i/preview.png""""))
        assertTrue(iphone.contains("""href="app://user/friends?invite=$token""""))
        assertTrue(iphone.contains("apps.apple.com") && !iphone.contains("play.google.com"))
        assertFalse(iphone.contains("<b>"))

        val android = page("/i/$token", "Mozilla/5.0 (Linux; Android 16)", "ja-JP")
        assertTrue(android.contains("intent://user/friends?invite=$token#Intent;scheme=app;package=com.runtaeho.runtaeho;"), android)
        assertTrue(android.contains("&amp;referrer=friend_invite%3D$token"))
        assertTrue(android.contains("%26referrer%3Dfriend_invite%253D$token;end"))
        assertTrue(android.contains("""<html lang="ja">""") && !android.contains("apps.apple.com"))

        val desktop = page("/i/$token", "kakaotalk-scrap/1.0")
        assertTrue(desktop.contains("휴대폰에서 이 링크를 열어 주세요.") && !desktop.contains("app://"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/i", "/i/abcde12345", "/i/unknown"])
    fun `links without a usable code all open the same install page`(path: String) {
        val html = page(path, "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0)")
        assertTrue(html.contains("<h1>달려라 태호군</h1>") && html.contains(">앱 설치하기</a>"), html)
        assertFalse(html.contains("app://") || html.contains("abcde12345") || html.contains("unknown"))
    }

    @Test
    fun `the preview picture is public and cacheable`() {
        mvc.perform(get("/i/preview.png")).andExpect(status().isOk)
            .andExpect(content().contentType(MediaType.IMAGE_PNG))
            .andExpect(header().string("Cache-Control", "max-age=604800, public"))
    }

    @Test
    fun `web debug logging does not reveal lookup codes or weekly distances`() {
        `when`(friends.getMe(7)).thenReturn(FriendProfileResponse("123ab456cd", false, 2, 1))
        `when`(friends.lookup(7, "g4g3g2g1g0")).thenReturn(FriendLookupResponse(99, "Other", null, false))
        `when`(friends.ranking(7)).thenReturn(FriendRankingResponse(
            LocalDate.parse("2026-12-14"), LocalDate.parse("2026-12-20"), 1,
            listOf(FriendRankingEntry(99, "Other", null, 319841, 1, false))))
        val logger = LoggerFactory.getLogger(RequestResponseBodyMethodProcessor::class.java) as Logger
        val previous = logger.level
        val events = ListAppender<ILoggingEvent>().apply { start() }
        logger.level = Level.TRACE
        logger.addAppender(events)
        try {
            mvc.perform(get("/api/v1/friends/me").header("Authorization", "Bearer runner"))
                .andExpect(status().isOk)
            mvc.perform(post("/api/v1/friends/lookup").header("Authorization", "Bearer runner")
                .contentType(MediaType.APPLICATION_JSON).content("""{"code":"g4g3g2g1g0"}"""))
                .andExpect(status().isOk)
            mvc.perform(get("/api/v1/friends/ranking").header("Authorization", "Bearer runner"))
                .andExpect(status().isOk)
            val output = events.list.joinToString("\n") { it.formattedMessage }
            assertTrue(output.contains("Read") && output.contains("Writing"), output)
            assertFalse(output.contains("123ab456cd") || output.contains("g4g3g2g1g0") || output.contains("319841"), output)
        } finally {
            logger.detachAppender(events)
            logger.level = previous
            events.stop()
        }
    }
}
