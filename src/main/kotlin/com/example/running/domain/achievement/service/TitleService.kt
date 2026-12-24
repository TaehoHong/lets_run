package com.example.running.domain.achievement.service

import com.example.running.domain.achievement.controller.dto.TitleResponse
import com.example.running.domain.achievement.entity.UserTitle
import com.example.running.domain.achievement.repository.TitleRepository
import com.example.running.domain.achievement.repository.UserTitleRepository
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Service
class TitleService(
    private val titles: TitleRepository,
    private val userTitles: UserTitleRepository,
    private val configurations: UserConfigurationService,
) {
    @Transactional(readOnly = true)
    fun getMine(userId: Long): List<TitleResponse> {
        val owned = userTitles.findAllByUserId(userId).associateBy { it.title.id }
        return titles.findAllEnabled().map {
            TitleResponse(it.id, it.name, it.description.orEmpty(), it.id in owned, owned[it.id]?.isMain == true)
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun setMain(userId: Long, titleId: Long?): List<TitleResponse> {
        configurations.getOrCreateForUpdate(userId)
        val owned = userTitles.findAllByUserId(userId)
        if (titleId != null && owned.none { it.title.id == titleId }) throw ApiException(ApiError.TITLE_NOT_OWNED)
        owned.forEach { if (it.title.id == titleId) it.setAsMain() else it.unsetMain() }
        userTitles.flush()
        return getMine(userId)
    }

    /** Returns the names of new titles. The caller holds the user's configuration lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun grant(userId: Long, achieved: Set<Long>): List<String> {
        val owned = userTitles.findAllByUserId(userId).mapTo(mutableSetOf()) { it.title.id }
        val earned = titles.findAllEnabled().filter { title ->
            title.id !in owned && title.requirements.isNotEmpty() && title.requirements.all { it.id in achieved }
        }
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val saved = userTitles.saveAll(earned.map { UserTitle(userId, it.id, now) })
        // Show the best of the first titles; after that the runner decides, including hiding it.
        if (owned.isEmpty()) saved.lastOrNull()?.setAsMain()
        return earned.map { it.name }
    }
}
