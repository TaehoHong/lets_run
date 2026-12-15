package com.example.running.security.service

import com.example.running.config.properties.JwtProperties
import com.example.running.domain.auth.controller.dto.TokenResponse
import com.example.running.domain.common.enums.AuthorityType
import com.example.running.exception.ErrorCode
import com.example.running.security.exception.TokenException
import io.github.oshai.kotlinlogging.KotlinLogging
import io.jsonwebtoken.Claims
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.MalformedJwtException
import io.jsonwebtoken.impl.Base64UrlCodec
import io.jsonwebtoken.security.Keys
import io.jsonwebtoken.security.SignatureException
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.core.token.Sha512DigestUtils
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.io.IOException
import java.util.*

@Service
class TokenService(
    @Value("\${token.secret}") private val secret: String,
) {

    init {
        require(secret.isNotBlank()) { "token.secret must be configured" }
    }

    private val log = KotlinLogging.logger {  }

    @Value(value = "\${token.expiration.access}")
    var ACCESS_TOKEN_EXPIRATION : Long = 14400

    @Value(value = "\${token.expiration.refresh}")
    var REFRESH_TOKEN_EXPIRATION : Long = 144000



    @Transactional
    fun generateTokens(userId: Long, nickname: String, isAgreedOnTerms: Boolean, authorityType: AuthorityType): TokenResponse {
        return TokenResponse(
            userId = userId,
            nickname = nickname,
            accessToken = generateAccessToken(userId, nickname, isAgreedOnTerms, authorityType),
            refreshToken = generateRefreshToken(userId, nickname, authorityType)
        )
    }


    private fun generateAccessToken(userId: Long, nickname: String, isAgreedOnTerms: Boolean, authorityType: AuthorityType) =
        generateToken(userId, nickname, isAgreedOnTerms, authorityType, ACCESS_TOKEN_EXPIRATION)

    private fun generateRefreshToken(userId: Long, nickname: String, authorityType: AuthorityType) =
        generateToken(userId, nickname, false, authorityType, REFRESH_TOKEN_EXPIRATION)



    private fun generateToken(userId: Long, nickname: String, isAgreedOnTerms: Boolean, authorityType: AuthorityType, tokenExpirationTime: Long): String {

        val claims = createClaims(userId, nickname, isAgreedOnTerms, authorityType)

        val now = Date()
        val expiredDate = Date(now.time + (tokenExpirationTime * 1000))

        return Jwts.builder()
            .claims(claims)
            .issuedAt(now)
            .expiration(expiredDate)
            .signWith(getSecretKey())
            .compact()
    }


    private fun createClaims(userId: Long, nickname: String, isAgreedOnTerms: Boolean, authorityType: AuthorityType) =
        Jwts.claims()
            .id(userId.toString())
            .subject(nickname)
            .also {
                it.add("role", authorityType.role)
                it.add("isAgreedOnTerms", isAgreedOnTerms)

            }.build()

    fun decodeTokenPayload(token: String): String? {
        return Base64UrlCodec().decodeToString(token.split(".")[1])
    }

    private fun getSecretKey() = Keys.hmacShaKeyFor(
        Base64.getEncoder().encode(Sha512DigestUtils.sha(this.secret))
    )


    @Throws(IOException::class)
    fun verify(tokenHeader: String): Boolean {
        if (!tokenHeader.startsWith(JwtProperties.TOKEN_PREFIX)) {
            throw TokenException(ErrorCode.UNAUTHORIZED)
        } else {
            runCatching {
                val token = tokenHeader.replace(JwtProperties.TOKEN_PREFIX, "")

                val payload = getClaims(token).payload

                return true

            }.onFailure { exception ->

                when(exception) {
                    is MalformedJwtException -> {
                        log.error {"JWT token is malformed"}
                        ErrorCode.TOKEN_IS_MALFORMED
                    }
                    is SignatureException -> {
                        log.error {"Unable to get JWT token"}
                        ErrorCode.UNAUTHORIZED
                    }
                    is ExpiredJwtException -> {
                        log.error {"JWT token has expired"}
                        ErrorCode.TOKEN_IS_EXPIRED
                    }
                    else -> {
                        log.error { "JWT verification failed (${exception.javaClass.simpleName})" }
                        ErrorCode.UNAUTHORIZED
                    }
                }.run {
                    throw TokenException(this)
                }
            }
        }

        return false
    }

    fun getId(token: String): String {
        val payload: Claims = getClaims(token).payload as Claims

        return payload.id
    }

    // Refresh JWTs always carry false, so only the verified agreed access claim can authorize MCP consent.
    fun hasAgreedAccessClaims(tokenHeader: String): Boolean {
        if (!tokenHeader.startsWith(JwtProperties.TOKEN_PREFIX)) return false
        return runCatching {
            val claims = getClaims(tokenHeader.removePrefix(JwtProperties.TOKEN_PREFIX)).payload as Claims
            claims["isAgreedOnTerms"] == true
        }.getOrDefault(false)
    }

    fun getEmail(token: String): String {
        val payload: Claims = getClaims(token).payload as Claims

        return payload.subject
    }

    fun getAuthorityType(token: String): AuthorityType {
        val payload: Claims = getClaims(token).payload as Claims

        return payload.get("role")
            .let {
                AuthorityType.get(it as String)
            }
    }

    private fun getClaims(token: String) = Jwts.parser().verifyWith(getSecretKey()).build().parse(token)
}
