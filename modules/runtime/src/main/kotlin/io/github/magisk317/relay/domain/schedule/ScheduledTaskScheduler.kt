package io.github.magisk317.relay.domain.schedule

interface ScheduledTaskScheduler {
    fun cancelTask(taskId: Long)
    suspend fun rescheduleTask(taskId: Long)
    suspend fun refreshFallbackWorker()
    suspend fun scheduleAllActiveTasks()
}
