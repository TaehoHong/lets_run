package com.example.running.domain.avatar.controller

import com.example.running.domain.app.entity.Platform
import com.example.running.domain.app.service.AppVersionService
import com.example.running.exception.ApiException
import org.springframework.dao.DataAccessException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus

private val appVersionPattern = Regex("[0-9]+[.][0-9]+[.][0-9]+")

internal fun AppVersionService.requireItemVersion(headers: HttpHeaders) {
    val platformName = headers["X-App-Platform"]?.singleOrNull()
    val platform = Platform.entries.firstOrNull { it.name == platformName }
    val version = headers["X-App-Version"]?.singleOrNull()
    if (platform == null || version == null || !appVersionPattern.matches(version) ||
        version.split('.').any { it.toIntOrNull() == null }
    ) {
        requireUpdate()
    }

    val result = try {
        checkVersion(platform, version)
    } catch (ex: DataAccessException) {
        throw ApiException("앱 버전을 확인하지 못했습니다. 다시 시도해 주세요.",
            HttpStatus.SERVICE_UNAVAILABLE, "APP_VERSION_CHECK_FAILED")
    }
    if (result.forceUpdate) requireUpdate(result.message)
}

private fun requireUpdate(message: String? = null): Nothing {
    throw ApiException(message ?: "앱 업데이트 후 다시 시도해 주세요.", HttpStatus.UPGRADE_REQUIRED, "APP_UPDATE_REQUIRED")
}
