package com.example.running.domain.running.service

import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.activitylog.aspect.RecordActivityLog
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.service.dto.StartRunningDto
import com.example.running.domain.user.repository.UserRepository
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@Service
class RunningStartService(
    private val runningRecordService: RunningRecordService,
    private val userRepository: UserRepository,
) {

    @Transactional(rollbackFor = [Exception::class])
    @RecordActivityLog(ActivityLogType.RUN_START)
    fun startRecord(userId: Long, startDateTime: OffsetDateTime): StartRunningDto {
        userRepository.findActiveByIdForShare(userId) ?: throw ApiException(ApiError.NOT_FOUND_USER)

        // The main shoe is only a suggestion until the runner saves a choice.
        return runningRecordService.save(
            RunningRecord(userId = userId, startDateTime = startDateTime)
        ).let {
            StartRunningDto(it.id)
        }
    }
}
