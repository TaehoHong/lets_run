package com.example.running.domain.activitylog.aspect

import com.example.running.domain.activitylog.model.ActivityLogType

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class RecordActivityLog(val value: ActivityLogType)
