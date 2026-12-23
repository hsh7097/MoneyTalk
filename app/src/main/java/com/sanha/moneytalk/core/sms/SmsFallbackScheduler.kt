package com.sanha.moneytalk.core.sms

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.sanha.moneytalk.core.ui.ClassificationState
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import com.sanha.moneytalk.receiver.SmsFallbackJobService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Schedules only persisted financial candidates; never polls the inbox periodically. */
@Singleton
class SmsFallbackScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val queue: SmsFallbackQueue,
    private val classificationState: ClassificationState
) {
    data class RequestToken(val registrationEpoch: Long, val queueGeneration: Long)

    companion object {
        const val JOB_ID = 0x4D54534D
    }

    private var running = false
    private val jobs: JobScheduler
        get() = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler

    fun captureRequest(): RequestToken? {
        val epoch = classificationState.captureRegistrationEpoch() ?: return null
        return RequestToken(epoch, queue.generation())
    }

    fun enqueue(address: String, body: String, timestamp: Long, token: RequestToken?) {
        enqueue(
            SmsInput("${SmsFilter.normalizeAddress(address)}_${timestamp}_${body.hashCode()}", body, address, timestamp),
            token
        )
    }

    @Synchronized
    fun enqueue(input: SmsInput, token: RequestToken?) {
        if (token == null || !classificationState.isRegistrationEpochCurrent(token.registrationEpoch)) return
        if (DeletedSmsTracker.isDeleted(input.id)) return
        val added = queue.enqueue(input, token.queueGeneration, System.currentTimeMillis())
        if (running || !queue.hasPending()) return
        val pending = jobs.getPendingJob(JOB_ID)
        if (pending == null || (added && !(Build.VERSION.SDK_INT >= 31 && pending.isExpedited))) schedule()
    }

    @Synchronized
    fun enqueueCategory(task: SmsFallbackQueue.CategoryTask, token: RequestToken?) {
        if (token == null || !classificationState.isRegistrationEpochCurrent(token.registrationEpoch)) return
        val added = queue.enqueueCategory(task, token.queueGeneration)
        if (running || !queue.hasPending()) return
        val pending = jobs.getPendingJob(JOB_ID)
        if (pending == null || (added && Build.VERSION.SDK_INT >= 31 && !pending.isExpedited)) {
            schedule(preferExpedited = true)
        }
    }

    @Synchronized
    fun restorePending() {
        if (!running && queue.hasPending() && jobs.getPendingJob(JOB_ID) == null) {
            schedule(preferExpedited = queue.pendingCategories().isNotEmpty())
        }
    }

    @Synchronized
    fun onJobStarted() {
        running = true
    }

    @Synchronized
    fun onJobStopped(): Boolean {
        running = false
        return queue.hasPending()
    }

    @Synchronized
    fun finishJob(finish: (Boolean) -> Unit) {
        finish(queue.hasPending())
        running = false
    }

    /** Call inside ClassificationState.withRegistrationsPaused before deleting transactions. */
    @Synchronized
    fun clearPending() {
        queue.clear()
        jobs.cancel(JOB_ID)
    }

    private fun schedule(preferExpedited: Boolean = false) {
        if (!submitFallbackJob(context, preferExpedited, jobs::schedule)) {
            MoneyTalkLogger.w("[SmsFallback] OS 예약 실패, 미처리 항목은 기기에 보존")
        }
    }
}

/** Pure parser work keeps the normal job. An expedited quota refusal falls back to one normal submission. */
internal fun submitFallbackJob(context: Context, preferExpedited: Boolean, submit: (JobInfo) -> Int): Boolean {
    fun builder() = JobInfo.Builder(SmsFallbackScheduler.JOB_ID, ComponentName(context, SmsFallbackJobService::class.java))
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        .setPersisted(true)
        .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
    if (preferExpedited && Build.VERSION.SDK_INT >= 31 &&
        submit(builder().setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS
    ) return true
    return submit(builder().build()) == JobScheduler.RESULT_SUCCESS
}
