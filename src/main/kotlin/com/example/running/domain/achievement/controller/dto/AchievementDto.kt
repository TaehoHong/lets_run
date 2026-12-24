package com.example.running.domain.achievement.controller.dto

data class AchievementStageResponse(
    /** Metres for distance categories, otherwise a count. */
    val goal: Int,
    val rewardPoint: Int,
    val isAchieved: Boolean,
    /** Title granted by this stage alone. */
    val title: String?,
)

data class AchievementCategoryResponse(
    val code: String,
    val value: Long,
    val stages: List<AchievementStageResponse>,
)

data class MyAchievementsResponse(
    val achievedCount: Int,
    val totalCount: Int,
    /** Goals already met but not granted yet. */
    val hasPending: Boolean,
    val categories: List<AchievementCategoryResponse>,
)

data class NewAchievementResponse(val code: String, val stage: Int, val goal: Int)

data class AchievementCheckResponse(
    val achievements: List<NewAchievementResponse>,
    val titles: List<String>,
    val rewardPoint: Int,
    val totalPoint: Int,
)

data class TitleResponse(
    val id: Long,
    val name: String,
    val description: String,
    val isAcquired: Boolean,
    val isMain: Boolean,
)

/** A missing id hides the title. */
data class MainTitleRequest(val titleId: Long? = null)
