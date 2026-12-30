package com.example.running.domain.activitylog.aspect

import com.example.running.domain.activitylog.event.ServerActivityLogRecorded
import com.example.running.domain.activitylog.model.ActivityLogEvent
import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.auth.controller.dto.TokenResponse
import com.example.running.domain.running.service.dto.RunningRecordUpdateDto
import com.example.running.domain.running.service.dto.StartRunningDto
import org.aspectj.lang.annotation.AfterReturning
import org.aspectj.lang.annotation.Aspect
import org.springframework.context.ApplicationEventPublisher
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Aspect
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 1)
class ActivityLogAspect(private val events: ApplicationEventPublisher) {
    @AfterReturning(pointcut = "@annotation(activity)", returning = "result", argNames = "activity,result")
    fun login(activity: RecordActivityLog, result: TokenResponse) {
        if (activity.value == ActivityLogType.LOGIN) publish(result.userId, activity.value)
    }

    @AfterReturning(
        pointcut = "@annotation(activity) && args(userId, ..)", returning = "result", argNames = "activity,userId,result",
    )
    fun runningStarted(activity: RecordActivityLog, userId: Long, result: StartRunningDto) {
        if (activity.value == ActivityLogType.RUN_START) publish(userId, activity.value, UUID(0, result.id))
    }

    @AfterReturning(pointcut = "@annotation(activity) && args(update, ..)", argNames = "activity,update")
    fun runningFinished(activity: RecordActivityLog, update: RunningRecordUpdateDto) {
        if (activity.value == ActivityLogType.RUN_FINISH) {
            publish(update.userId, activity.value, UUID(0, update.runningRecordId))
        }
    }

    @AfterReturning(
        pointcut = "@annotation(activity) && args(userId, ..)", returning = "charged", argNames = "activity,userId,charged",
    )
    fun purchase(activity: RecordActivityLog, userId: Long, charged: Boolean) {
        if (charged && activity.value == ActivityLogType.ITEM_PURCHASE) publish(userId, activity.value)
    }

    @AfterReturning(pointcut = "@annotation(activity) && args(userId, *, itemIds, ..)", argNames = "activity,userId,itemIds")
    fun equipped(activity: RecordActivityLog, userId: Long, itemIds: List<Long>) {
        if (activity.value == ActivityLogType.ITEM_EQUIP && itemIds.isNotEmpty()) publish(userId, activity.value)
    }

    private fun publish(userId: Long, kind: ActivityLogType, key: UUID = UUID.randomUUID()) {
        val entry = ActivityLogEvent(kind, key)
        events.publishEvent(ServerActivityLogRecorded(userId, entry, LocalDateTime.now(ZoneOffset.UTC)))
    }
}
