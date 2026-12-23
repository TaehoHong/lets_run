package com.example.running.domain.goal.controller.dto

import com.example.running.domain.goal.enums.WeeklyGoalType
import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonProperty
import java.time.LocalDate

data class WeeklyGoalRequest(
    val goalType: WeeklyGoalType,
    // A missing number would otherwise become 0.
    @param:JsonProperty(required = true) val goalValue: Int,
)

data class WeeklyGoalResponse(
    val goalType: WeeklyGoalType?,
    /** Days, or metres for a distance goal. */
    val goalValue: Int?,
    @field:JsonFormat(shape = JsonFormat.Shape.STRING)
    val weekStart: LocalDate,
    @field:JsonFormat(shape = JsonFormat.Shape.STRING)
    val weekEnd: LocalDate,
    val runDays: Int,
    /** Metres. */
    val distance: Long,
    val streakWeeks: Int,
    val hasRestPass: Boolean,
    val restedLastWeek: Boolean,
)
