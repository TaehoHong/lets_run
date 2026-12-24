package com.example.running.domain.follow.controller

import com.example.running.domain.follow.service.FollowService
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.ClassPathResource
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.time.Duration
import java.util.Locale

/** 로그인하지 않은 사람이 여는 설치·초대 페이지. 메신저도 같은 주소에서 미리보기를 읽는다. */
@RestController
class InvitePageController(
    private val service: FollowService,
    @Value("\${runtaeho.public-url:https://dev-api-run-taeho.com}") private val publicUrl: String,
) {
    @GetMapping("/i")
    fun install(request: HttpServletRequest, response: HttpServletResponse) = write(request, response, null)

    /** 형식이 틀리거나 더 이상 쓸 수 없는 코드는 구분하지 않고 설치 페이지를 보여준다. */
    @GetMapping("/i/{code}")
    fun invite(@PathVariable code: String, request: HttpServletRequest, response: HttpServletResponse) =
        write(request, response, service.inviter(code)?.let { Invite(code.lowercase(Locale.ROOT), it) })

    @GetMapping(PREVIEW_PATH)
    fun preview(): ResponseEntity<ClassPathResource> = ResponseEntity.ok()
        .contentType(MediaType.IMAGE_PNG)
        .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
        .body(ClassPathResource("invite/preview.png"))

    // Write the page directly so Spring MVC's debug converter logs cannot include the code or nickname.
    private fun write(request: HttpServletRequest, response: HttpServletResponse, invite: Invite?) {
        val page = InvitePage(publicUrl, InviteDevice.from(request.getHeader(HttpHeaders.USER_AGENT)),
            japanese = request.locale.language == Locale.JAPANESE.language)
        response.setHeader("Content-Security-Policy", InvitePage.CONTENT_SECURITY_POLICY)
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache")
        response.setHeader(HttpHeaders.VARY, "${HttpHeaders.USER_AGENT}, ${HttpHeaders.ACCEPT_LANGUAGE}")
        response.contentType = MediaType.TEXT_HTML_VALUE
        response.characterEncoding = Charsets.UTF_8.name()
        response.writer.write(page.render(invite))
    }

    companion object {
        const val PREVIEW_PATH = "/i/preview.png"
    }
}
