package com.example.npucourse.notification

import android.content.BroadcastReceiver
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Guarantees BroadcastReceiver.PendingResult.finish() independently of blocking work. */
internal class ReceiverDeadlineDispatcher(
    private val worker: Executor,
    private val scheduler: ScheduledExecutorService,
    private val deadlineMillis: Long
) {
    fun dispatch(finisher: () -> Unit, work: () -> Unit) {
        val finished = AtomicBoolean(false)
        val finishOnce = {
            if (finished.compareAndSet(false, true)) finisher()
        }
        val deadline = scheduler.schedule(finishOnce, deadlineMillis, TimeUnit.MILLISECONDS)
        try {
            worker.execute {
                try {
                    work()
                } finally {
                    deadline.cancel(false)
                    finishOnce()
                }
            }
        } catch (_: RejectedExecutionException) {
            deadline.cancel(false)
            finishOnce()
        }
    }
}

internal object BroadcastReceiverWork {
    private const val RECEIVER_DEADLINE_MILLIS = 7_000L
    private val dispatcher = ReceiverDeadlineDispatcher(
        worker = Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "npucourse-receiver-work").apply { isDaemon = true }
        },
        scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "npucourse-receiver-deadline").apply { isDaemon = true }
        },
        deadlineMillis = RECEIVER_DEADLINE_MILLIS
    )

    fun handoff(receiver: BroadcastReceiver, work: () -> Unit) {
        val pendingResult = receiver.goAsync()
        dispatcher.dispatch(finisher = pendingResult::finish, work = work)
    }
}
