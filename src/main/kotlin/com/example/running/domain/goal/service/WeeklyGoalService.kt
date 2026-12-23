package com.example.running.domain.goal.service

import com.example.running.domain.goal.controller.dto.WeeklyGoalResponse
import com.example.running.domain.goal.enums.WeeklyGoalType
import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.user.entity.UserConfiguration
import com.example.running.domain.user.repository.UserConfigurationRepository
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.TemporalAdjusters

@Service
class WeeklyGoalService(
    private val configurations: UserConfigurationService,
    private val configurationRepository: UserConfigurationRepository,
    private val records: RunningRecordRepository,
    private val sessions: LeagueSessionService,
) {
    @Transactional(readOnly = true)
    fun get(userId: Long): WeeklyGoalResponse =
        progress(userId, configurationRepository.findById(userId).orElse(null))

    @Transactional
    fun update(userId: Long, type: WeeklyGoalType, value: Int): WeeklyGoalResponse {
        if (!type.accepts(value)) throw ApiException(ApiError.BAD_REQUEST_FIELD_VALID_ERROR)
        val configuration = configurations.getOrCreateForUpdate(userId).apply {
            weeklyGoalType = type
            weeklyGoalValue = value
        }
        return progress(userId, configuration)
    }

    /** The streak is derived from records, so late uploads and corrections need no repair. */
    private fun progress(userId: Long, configuration: UserConfiguration?): WeeklyGoalResponse {
        val (start, end) = sessions.calculateSeasonPeriod()
        val weekStart = start.toSeoulDate()
        val weekEnd = end.toSeoulDate()
        val runs = records.findAcceptedRuns(userId).map { it.endedAt.toSeoulDate() to it.distance }
        val thisWeek = runs.filter { (date) -> date in weekStart..weekEnd }
        val streak = WeeklyStreakPolicy.calculate(
            runs.mapTo(mutableSetOf()) { (date) -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) },
            weekStart,
        )
        return WeeklyGoalResponse(
            goalType = configuration?.weeklyGoalType,
            goalValue = configuration?.weeklyGoalValue,
            weekStart = weekStart,
            weekEnd = weekEnd,
            runDays = thisWeek.distinctBy { (date) -> date }.size,
            distance = thisWeek.sumOf { (_, distance) -> distance.toLong() },
            streakWeeks = streak.weeks,
            hasRestPass = streak.hasRestPass,
            restedLastWeek = streak.restedLastWeek,
        )
    }

    private fun OffsetDateTime.toSeoulDate(): LocalDate =
        atZoneSameInstant(LeagueSessionService.SEOUL_ZONE).toLocalDate()
}
