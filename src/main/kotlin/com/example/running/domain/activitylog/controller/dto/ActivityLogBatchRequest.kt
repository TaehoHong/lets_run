package com.example.running.domain.activitylog.controller.dto

import com.example.running.domain.activitylog.model.ActivityLogType
import jakarta.validation.constraints.Size
import java.util.UUID

data class ActivityLogBatchRequest(@field:Size(min = 1, max = 200) val events: List<ActivityLogRequest>)

data class ActivityLogRequest(val event: ActivityLogType, val eventId: UUID)
