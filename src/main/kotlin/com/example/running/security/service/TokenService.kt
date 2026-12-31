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
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.core.token.Sha512DigestUtils
import org.springframework.stereotype.Service
import java.util.*

@Service
class TokenService(
    @Value("\${token.secret}") private val secret: String,
) {

    init {
        require(secret.isNotBlank()) { "token.secret must be configured" }
    }

    private val log = KotlinLogging.logger {  }
    private val signingKey = Keys.hmacShaKeyFor(Base64.getEncoder().encode(Sha512DigestUtils.sha(secret)))
    private val parser = Jwts.parser().verifyWith(signingKey).build()

    @Value(value = "\${token.expiration.access}")
    var ACCESS_TOKEN_EXPIRATION : Long = 14400

    @Value(value = "\${token.expiration.refresh}")
    var REFRESH_TOKEN_EXPIRATION : Long = 144000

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
            .signWith(signingKey)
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

    fun verify(tokenHeader: String): Claims {
        if (!tokenHeader.startsWith(JwtProperties.TOKEN_PREFIX)) throw TokenException(ErrorCode.UNAUTHORIZED)
        return try {
            getClaims(tokenHeader.removePrefix(JwtProperties.TOKEN_PREFIX))
        } catch (exception: Exception) {
            log.error { "JWT verification failed (${exception.javaClass.simpleName})" }
            val error = when (exception) {
                is MalformedJwtException -> ErrorCode.TOKEN_IS_MALFORMED
                is ExpiredJwtException -> ErrorCode.TOKEN_IS_EXPIRED
                else -> ErrorCode.UNAUTHORIZED
            }
            throw TokenException(error)
        }
    }

    fun getId(token: String): String = getClaims(token).id

    // Refresh JWTs always carry false, so only the verified agreed access claim can authorize MCP consent.
    fun hasAgreedAccessClaims(tokenHeader: String): Boolean {
        if (!tokenHeader.startsWith(JwtProperties.TOKEN_PREFIX)) return false
        return runCatching {
            val claims = getClaims(tokenHeader.removePrefix(JwtProperties.TOKEN_PREFIX))
            claims["isAgreedOnTerms"] == true
        }.getOrDefault(false)
    }

    private fun getClaims(token: String): Claims = parser.parseSignedClaims(token).payload
}
