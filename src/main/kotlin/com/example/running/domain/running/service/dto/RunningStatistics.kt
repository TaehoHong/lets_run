package com.example.running.domain.running.service.dto

import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.enums.RunningStatisticType
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class RunningStatistics(
    runningRecords: List<RunningRecord>, statisticType: RunningStatisticType,
    private val timeZone: ZoneId = ZoneOffset.UTC
) {
    val statisticType: RunningStatisticType
    val chartData: List<RunningChartDto>
    val totalDistance: Int
    val totalDurationSec: Long
    val averageDistance: Int
    val averagePaceSec: Double
    val runningCount: Int

    init {
        this.statisticType = statisticType
        this.totalDistance = runningRecords.sumOf { it.distance }
        this.totalDurationSec = runningRecords.sumOf { it.durationSec }
        this.averageDistance = if (runningRecords.isNotEmpty()) {
            (this.totalDistance / runningRecords.size).toInt()
        } else 0
        this.averagePaceSec = runningPace(this.totalDurationSec.toDouble(), this.totalDistance.toLong()) ?: 0.0
        this.runningCount = runningRecords.size
        this.chartData = makeChartData(runningRecords)
    }

    private fun makeChartData(runningRecords: List<RunningRecord>): List<RunningChartDto> {
        return runningRecords.groupBy { groupKeyByStatisticType(it.startDatetime) }
            .map { entry ->
                entry.value.fold(RunningChartDto(entry.key.toString())) { dto, record ->
                    dto.addData(record.distance, record.durationSec)
                }
            }
    }

    fun groupKeyByStatisticType(dateTime: OffsetDateTime): LocalDate {

        return when (this.statisticType) {
            RunningStatisticType.WEEKLY, RunningStatisticType.MONTHLY -> dateTime.atZoneSameInstant(timeZone).toLocalDate()
            RunningStatisticType.YEARLY -> dateTime.atZoneSameInstant(timeZone).toLocalDate().withDayOfMonth(1)
        }
    }
}

data class RunningChartDto(
    var datetime: String,
    var paceSec: Double = 0.0,
    var distance: Int = 0,
    var durationSec: Long = 0
) {
    fun addData(distance: Int, durationSec: Long): RunningChartDto {
        this.distance += distance
        this.durationSec += durationSec
        this.paceSec = runningPace(this.durationSec.toDouble(), this.distance.toLong()) ?: 0.0
        return this
    }
}

internal const val METERS_PER_KILOMETER = 1_000

internal fun runningPace(durationSec: Double, distanceMeters: Long, metersPerUnit: Int = 1): Double? =
    if (distanceMeters > 0) durationSec * metersPerUnit / distanceMeters else null
