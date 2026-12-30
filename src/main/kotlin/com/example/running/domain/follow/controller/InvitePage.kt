package com.example.running.domain.follow.controller

import org.springframework.web.util.HtmlUtils
import java.net.URLEncoder

data class Invite(val token: String, val nickname: String) {
    override fun toString() = "Invite"
}

enum class InviteDevice {
    ANDROID, IOS, OTHER;

    companion object {
        fun from(userAgent: String?): InviteDevice = when {
            userAgent == null -> OTHER
            userAgent.contains("Android", ignoreCase = true) -> ANDROID
            Regex("iPhone|iPad|iPod", RegexOption.IGNORE_CASE).containsMatchIn(userAgent) -> IOS
            else -> OTHER
        }
    }
}

internal class InvitePage(private val publicUrl: String, private val device: InviteDevice, private val japanese: Boolean) {
    private fun text(korean: String, japaneseText: String) = if (japanese) japaneseText else korean

    fun render(invite: Invite?): String {
        val brand = text("달려라 태호군", "走れ！テホくん")
        val name = invite?.let { HtmlUtils.htmlEscape(it.nickname) }
        val title = if (name == null) brand else text("${name}님이 함께 달리재요", "${name}さんが一緒に走ろうと誘っています")
        val description = if (name == null) text("태호군과 함께 달리고 기록해요.", "テホくんと一緒に走って記録しましょう。")
            else text("달려라 태호군에서 친구가 되어 보세요.", "「走れ！テホくん」で友だちになりましょう。")
        val intro = if (name == null) description
            else text("수락하면 달려라 태호군에서 서로 친구가 돼요.", "承認すると「走れ！テホくん」でお互いに友だちになります。")
        val url = "$publicUrl/i" + invite?.let { "/${it.token}" }.orEmpty()
        return """
            <!doctype html>
            <html lang="${if (japanese) "ja" else "ko"}">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <meta name="robots" content="noindex">
              <meta name="referrer" content="no-referrer">
              <title>$title</title>
              <meta property="og:type" content="website">
              <meta property="og:site_name" content="$brand">
              <meta property="og:title" content="$title">
              <meta property="og:description" content="$description">
              <meta property="og:url" content="$url">
              <meta property="og:image" content="$publicUrl${InvitePageController.PREVIEW_PATH}">
              <meta property="og:image:width" content="1200">
              <meta property="og:image:height" content="630">
              <meta name="twitter:card" content="summary_large_image">
              <style>$STYLES</style>
            </head>
            <body>
              <main>
                <img src="${InvitePageController.PREVIEW_PATH}" width="1200" height="630" alt="">
                <h1>$title</h1>
                <p>$intro</p>
                ${actions(invite)}
              </main>
            </body>
            </html>
        """.trimIndent()
    }

    private fun actions(invite: Invite?): String {
        val play = PLAY_STORE + invite?.let { "&referrer=${encode("friend_invite=${it.token}")}" }.orEmpty()
        val store = if (device == InviteDevice.ANDROID) play else APP_STORE
        if (device == InviteDevice.OTHER) {
            val hint = invite?.let {
                "<p>${text("휴대폰에서 이 링크를 열어 주세요.", "スマートフォンでこのリンクを開いてください。")}</p>"
            }.orEmpty()
            return """$hint<nav>${link("App Store", APP_STORE)}${link("Google Play", play)}</nav>"""
        }
        if (invite == null) return link(text("앱 설치하기", "アプリをインストール"), store, "button")
        val path = "user/friends?invite=${invite.token}"
        val open = if (device == InviteDevice.IOS) "app://$path"
            else "intent://$path#Intent;scheme=app;package=$PACKAGE;S.browser_fallback_url=${encode(play)};end"
        // iPhone은 설치 정보를 앱에 넘기지 못한다.
        val again = if (device == InviteDevice.IOS)
            "<p>${text("설치하고 로그인한 뒤 이 링크를 다시 열어 주세요.", "インストールしてログインしたあと、このリンクをもう一度開いてください。")}</p>" else ""
        return link(text("앱에서 수락하기", "アプリで承認する"), open, "button") +
            "<nav>${link(text("앱이 없다면 설치하기", "アプリをお持ちでない方はこちら"), store)}</nav>$again"
    }

    private fun link(label: String, href: String, style: String? = null): String =
        """<a${style?.let { " class=\"$it\"" }.orEmpty()} href="${HtmlUtils.htmlEscape(href)}">$label</a>"""

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

    companion object {
        const val CONTENT_SECURITY_POLICY = "default-src 'none'; img-src 'self'; style-src 'unsafe-inline'; " +
            "frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
        private const val PACKAGE = "com.runtaeho.runtaeho"
        private const val PLAY_STORE = "https://play.google.com/store/apps/details?id=$PACKAGE"
        private const val APP_STORE = "https://apps.apple.com/app/runtaeho/id6755414468"
        private val STYLES = """
            * { box-sizing: border-box; }
            body { margin: 0; background: #fff; color: #202020; font: 1rem/1.5 system-ui, sans-serif; }
            main { max-width: 30rem; margin: 0 auto; padding-bottom: 32px; }
            img { display: block; width: 100%; height: auto; aspect-ratio: 4 / 3; object-fit: cover; image-rendering: pixelated; }
            h1 { margin: 28px 20px 10px; font-size: 1.5rem; line-height: 1.4; word-break: keep-all; overflow-wrap: anywhere; }
            p { margin: 0 20px; color: #606060; word-break: keep-all; }
            .button { display: flex; justify-content: center; align-items: center; min-height: 50px; margin: 28px 20px 0;
              padding: 10px 16px; border-radius: 8px; background: #45da31; color: #202020; font-weight: 700; text-decoration: none; }
            nav { display: flex; flex-wrap: wrap; justify-content: center; gap: 0 16px; margin: 8px 20px; }
            nav a { padding: 12px; color: #116b37; font-weight: 700; text-decoration: none; }
            .button + nav a { font-size: 0.875rem; font-weight: 500; }
            nav + p { text-align: center; font-size: 0.875rem; }
            a:focus-visible { outline: 2px solid #116b37; outline-offset: 3px; }
        """.trimIndent()
    }
}
