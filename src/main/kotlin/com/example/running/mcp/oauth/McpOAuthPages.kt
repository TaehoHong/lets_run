package com.example.running.mcp.oauth

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.springframework.web.util.HtmlUtils
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64
import javax.imageio.ImageIO

internal object McpOAuthPages {
    private val random = SecureRandom()

    fun nonce(): String = Base64.getEncoder().encodeToString(ByteArray(24).also(random::nextBytes))

    fun contentSecurityPolicy(nonce: String): String =
        "default-src 'none'; script-src 'nonce-$nonce'; style-src 'nonce-$nonce'; img-src data:; " +
            "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"

    fun authorize(issuer: String, clientName: String, handoff: BrowserRequest, nonce: String): String {
        val code = handoff.userCode
        require(code.matches(Regex("[0-9]{8}")))
        val name = HtmlUtils.htmlEscape(clientName)
        val requestId = HtmlUtils.htmlEscape(handoff.request)
        val qr = qrPng("$issuer/mcp/oauth/open#$code.${handoff.installId}.${handoff.expiresAt.toEpochMilli()}")
        return page(
            "휴대폰에서 연결 승인",
            nonce,
            """
            <main class="card" id="connection" data-request="$requestId" data-code="$code">
              <header>
                <p class="brand">달려라 태호군</p>
                <h1>휴대폰에서 연결을 승인하세요</h1>
                <p class="intro"><b>$name</b>에서 AI 서비스 연결을 요청했습니다. 연결 코드는 5분 동안 유효합니다.</p>
              </header>
              <div class="methods">
                <section class="method" aria-labelledby="scan-heading">
                  <h2 id="scan-heading">QR 코드 스캔</h2>
                  <p>휴대폰 카메라로 스캔하세요. 앱이 없으면 스토어로 이동합니다.</p>
                  <img class="qr" src="data:image/png;base64,$qr" width="216" height="216" alt="휴대폰으로 스캔하는 연결 QR 코드">
                </section>
                <section class="method" aria-labelledby="code-heading">
                  <h2 id="code-heading">연결 코드 확인</h2>
                  <p>앱에 표시된 코드가 아래 코드와 같은지 확인하세요.</p>
                  <p class="code"><span aria-hidden="true">$code</span><span class="sr-only">연결 코드 ${code.toList().joinToString(" ")}</span></p>
                </section>
              </div>
              <p class="notice">본인이 직접 시작한 요청만 승인하세요. 연결을 해제하려면 AI 서비스에서 연결을 다시 시작하고 새 QR 코드를 스캔하세요.</p>
              <p class="status" id="connection-status" role="status" hidden>휴대폰의 응답을 기다리고 있습니다. 이 창을 열어 두세요.</p>
              <noscript><p class="status error">이 브라우저에서 JavaScript를 켠 뒤 연결을 다시 시작하세요.</p></noscript>
            </main>
            """.trimIndent(),
            pollScript,
        )
    }

    fun open(nonce: String): String = page(
        "달려라 태호군 앱에서 연결",
        nonce,
        """
        <main class="card mobile">
          <header>
            <p class="brand">달려라 태호군</p>
            <h1>앱에서 연결을 승인하세요</h1>
          </header>
          <div id="app-connection" hidden>
            <a class="button" id="open-app">달려라 태호군 앱 열기</a>
            <p>설치 후 연결 화면이 뜨지 않으면 여기로 돌아와 앱을 여세요.</p>
            <div class="stores">
              <a id="play" href="https://play.google.com/store/apps/details?id=com.runtaeho.runtaeho">Google Play</a>
              <a id="apple" href="https://apps.apple.com/app/runtaeho/id6755414468">App Store</a>
            </div>
          </div>
          <p class="status error" id="invalid-code" role="status" hidden>연결 코드를 확인할 수 없습니다. PC에서 QR 코드를 다시 스캔하세요.</p>
          <noscript><p class="status">브라우저에서 JavaScript를 켠 뒤 QR 코드를 다시 스캔하세요.</p></noscript>
        </main>
        """.trimIndent(),
        openScript,
    )

    private fun page(title: String, nonce: String, content: String, script: String): String = """
        <!doctype html>
        <html lang="ko">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <meta name="referrer" content="no-referrer">
          <title>$title · 달려라 태호군</title>
          <style nonce="$nonce">$styles</style>
        </head>
        <body>
          $content
          <script nonce="$nonce">$script</script>
        </body>
        </html>
    """.trimIndent()

    private fun qrPng(url: String): String {
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 216, 216)
        val image = BufferedImage(matrix.width, matrix.height, BufferedImage.TYPE_BYTE_BINARY)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                image.setRGB(x, y, if (matrix.get(x, y)) 0xff000000.toInt() else 0xffffffff.toInt())
            }
        }
        return ByteArrayOutputStream().use { output ->
            check(ImageIO.write(image, "png", output))
            Base64.getEncoder().encodeToString(output.toByteArray())
        }
    }

    private val pollScript = """
        const connection = document.getElementById('connection');
        const statusLine = document.getElementById('connection-status');
        const deadline = Date.now() + $REQUEST_SECONDS * 1000;
        const waiting = statusLine.textContent;
        statusLine.hidden = false;

        function showStatus(message, isError = false) {
          if (statusLine.textContent !== message) statusLine.textContent = message;
          statusLine.classList.toggle('error', isError);
        }

        async function poll() {
          if (Date.now() >= deadline) {
            showStatus('연결 시간이 만료되었습니다. AI 서비스에서 연결을 다시 시작하세요.', true);
            return;
          }
          const controller = new AbortController();
          const timeout = window.setTimeout(() => controller.abort(), 6000);
          let delay = 1500;
          try {
            const response = await fetch('/mcp/oauth/poll', {
              method: 'POST',
              mode: 'same-origin',
              credentials: 'same-origin',
              redirect: 'error',
              cache: 'no-store',
              headers: {'Content-Type': 'application/json'},
              body: JSON.stringify({request: connection.dataset.request}),
              signal: controller.signal
            });
            if (response.status === 200) {
              try {
                const result = await response.json();
                if (typeof result.redirectUrl !== 'string') throw new Error();
                const destination = new URL(result.redirectUrl);
                if (destination.protocol !== 'https:' || destination.username || destination.password) throw new Error();
                showStatus('AI 서비스로 돌아가고 있습니다.');
                window.location.replace(destination.href);
              } catch {
                showStatus('AI 서비스로 돌아갈 수 없습니다. 연결을 다시 시작하세요.', true);
              }
              return;
            }
            if (response.status === 204) {
              showStatus(waiting);
            } else if (response.status === 429 || response.status >= 500) {
              showStatus('서버 응답이 지연되어 다시 확인하고 있습니다.');
              delay = 3000;
            } else {
              showStatus('연결 요청이 만료되었거나 사용할 수 없습니다. AI 서비스에서 연결을 다시 시작하세요.', true);
              return;
            }
          } catch {
            showStatus('네트워크 연결을 확인하고 있습니다. 이 창을 열어 두세요.');
            delay = 3000;
          } finally {
            window.clearTimeout(timeout);
          }
          window.setTimeout(poll, delay);
        }

        window.setTimeout(poll, 1500);
    """.trimIndent()

    private val openScript = """
        const match = /^([0-9]{8})(?:\.([A-Za-z0-9_-]{43})\.([0-9]{13}))?$/.exec(window.location.hash.slice(1));
        const error = document.getElementById('invalid-code');
        if (!match) {
          error.hidden = false;
        } else {
          const [, code, installId, deadline] = match;
          const panel = document.getElementById('app-connection');
          const open = document.getElementById('open-app');
          const play = document.getElementById('play');
          const apple = document.getElementById('apple');
          const android = /Android/i.test(navigator.userAgent);
          const ios = /iPhone|iPad|iPod/i.test(navigator.userAgent) ||
            (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
          const store = android ? play : ios ? apple : null;
          const expires = deadline ? Number(deadline) : Date.now() + $REQUEST_SECONDS * 1000;
          const remaining = Math.min(expires - Date.now(), $REQUEST_SECONDS * 1000);
          if (installId) play.href += '&referrer=' + encodeURIComponent('mcp_install=' + installId);
          play.hidden = ios;
          apple.hidden = android;
          open.href = android
            ? 'intent://user/mcp-connection?code=' + code + '#Intent;scheme=app;package=com.runtaeho.runtaeho;' +
              'S.browser_fallback_url=' + encodeURIComponent(play.href) + ';end'
            : 'app://user/mcp-connection?code=' + code;
          let fallback;
          function cancel() { clearTimeout(fallback); }
          function expire() {
            cancel();
            panel.hidden = true;
            error.textContent = '연결 시간이 만료됐어요. PC에서 새 QR 코드를 스캔하세요.';
            error.hidden = false;
          }
          function launch() {
            if (document.hidden || history.state?.attempted || !store || panel.hidden) return;
            // Keep this entry usable when the user comes back from the store.
            history.replaceState({ attempted: true }, '');
            fallback = setTimeout(() => {
              if (!document.hidden && Date.now() < expires) location.assign(store.href);
            }, 1500);
            location.href = open.href;
          }
          if (remaining <= 0) {
            expire();
          } else {
            panel.hidden = false;
            setTimeout(expire, remaining);
            panel.addEventListener('click', cancel);
            window.addEventListener('pagehide', cancel);
            window.addEventListener('pageshow', () => { if (Date.now() >= expires) expire(); });
            document.addEventListener('visibilitychange', () => {
              if (document.hidden) cancel();
              else if (Date.now() >= expires) expire();
              else launch();
            });
            launch();
          }
        }
    """.trimIndent()

    private val styles = """
        * { box-sizing: border-box; }
        [hidden] { display: none !important; }
        body { margin: 0; padding: clamp(16px, 5vw, 48px) 16px; background: #fafafa; color: #202020;
          font: 1rem/1.55 system-ui, sans-serif; }
        .card { max-width: 46rem; margin: 0 auto; padding: clamp(16px, 5vw, 32px); background: #fff;
          border: 1px solid #dfdfdf; border-radius: 16px; }
        .mobile { max-width: 31rem; }
        h1, h2, p { margin: 0; overflow-wrap: anywhere; }
        h1 { margin-top: 8px; font-size: clamp(1.45rem, 4.5vw, 2rem); line-height: 1.3; }
        h2 { font-size: 1.125rem; line-height: 1.4; }
        .brand { color: #116b37; font-weight: 750; }
        .intro { margin-top: 8px; color: #606060; }
        .methods { display: grid; gap: 12px; margin-top: 24px; }
        .method { min-width: 0; padding: 16px; border: 1px solid #dfdfdf; border-radius: 16px; }
        .method p:not(.code) { margin-top: 6px; }
        .qr { display: block; width: min(100%, 216px); height: auto; margin: 8px auto 0; }
        .code { margin-top: 16px; padding: 12px 8px; background: #eefee9; color: #202020;
          border-radius: 8px; text-align: center; font-size: clamp(1.4rem, 6vw, 2.25rem);
          font-weight: 750; font-variant-numeric: tabular-nums; }
        .notice { margin-top: 20px; color: #606060; }
        .status { margin-top: 12px; padding: 12px 16px; border-radius: 8px; background: #eefee9; color: #202020; }
        .error { background: #ffebee; }
        .button { display: flex; justify-content: center; align-items: center; min-height: 48px; padding: 10px 16px;
          margin: 20px 0; border-radius: 8px; background: #59ec3a; color: #202020;
          font-weight: 750; text-decoration: none; text-align: center; }
        .button:hover { background: #45da31; }
        .stores { display: flex; justify-content: center; gap: 16px; margin-top: 12px; }
        .stores a { color: #116b37; padding: 12px; font-weight: 650; }
        .button:focus-visible { outline: 2px solid #116b37; outline-offset: 3px; }
        .sr-only { position: absolute; width: 1px; height: 1px; padding: 0; overflow: hidden;
          clip-path: inset(50%); white-space: nowrap; }
        @media (min-width: 40rem) { .methods { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
    """.trimIndent()
}
