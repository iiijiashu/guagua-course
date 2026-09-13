package com.example.npucourse.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ReceiverDeadlineDispatcherTest {

    @Test
    fun `deadline finishes once even while work is blocked`() {
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        val worker = Executors.newSingleThreadExecutor()
        val releaseWork = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val finishCount = AtomicInteger()
        try {
            ReceiverDeadlineDispatcher(worker, scheduler, deadlineMillis = 40).dispatch(
                finisher = {
                    finishCount.incrementAndGet()
                    finished.countDown()
                },
                work = { releaseWork.await(2, TimeUnit.SECONDS) }
            )

            assertTrue(finished.await(500, TimeUnit.MILLISECONDS))
            assertEquals(1, finishCount.get())
            releaseWork.countDown()
            worker.shutdown()
            assertTrue(worker.awaitTermination(500, TimeUnit.MILLISECONDS))
            assertEquals(1, finishCount.get())
        } finally {
            releaseWork.countDown()
            worker.shutdownNow()
            scheduler.shutdownNow()
        }
    }

    @Test
    fun `rejected worker finishes immediately and once`() {
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        val finished = CountDownLatch(1)
        val finishCount = AtomicInteger()
        val rejectingExecutor = Executor { throw RejectedExecutionException("test") }
        try {
            ReceiverDeadlineDispatcher(rejectingExecutor, scheduler, deadlineMillis = 1_000).dispatch(
                finisher = {
                    finishCount.incrementAndGet()
                    finished.countDown()
                },
                work = { error("must not run") }
            )

            assertTrue(finished.await(100, TimeUnit.MILLISECONDS))
            assertEquals(1, finishCount.get())
        } finally {
            scheduler.shutdownNow()
        }
    }
}
