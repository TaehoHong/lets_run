package com.example.running.domain.activitylog.model

import java.util.UUID

enum class ActivityLogType {
    LOGIN, LOGOUT, RUN_START, RUN_SHARE, RUN_FINISH, RUN_PAUSE, RUN_RESUME, ITEM_PURCHASE, ITEM_EQUIP,
}

data class ActivityLogEvent(val kind: ActivityLogType, val key: UUID)
