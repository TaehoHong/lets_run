package com.example.running.domain.goal.enums

enum class WeeklyGoalType {
    DAYS,
    /** Goal value in metres. */
    DISTANCE;

    fun accepts(value: Int): Boolean = when (this) {
        DAYS -> value in 1..7
        DISTANCE -> value in 100..999_900 && value % 100 == 0
    }
}
