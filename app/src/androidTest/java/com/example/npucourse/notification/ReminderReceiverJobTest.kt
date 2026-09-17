package com.example.npucourse.notification

import android.app.job.JobScheduler
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReminderReceiverJobTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scheduler = context.getSystemService(JobScheduler::class.java)

    @After
    fun cleanup() {
        scheduler.cancel(ReminderReconcileJobService.JOB_ID)
    }

    @Test
    fun rescheduleBroadcastReturnsQuicklyAndDelegatesToJobScheduler() {
        scheduler.cancel(ReminderReconcileJobService.JOB_ID)
        val startedAt = SystemClock.elapsedRealtime()

        AlarmRescheduleReceiver().onReceive(
            context,
            Intent(Intent.ACTION_DATE_CHANGED)
        )

        val elapsed = SystemClock.elapsedRealtime() - startedAt
        assertTrue("Receiver spent ${elapsed}ms in onReceive", elapsed < 1_000L)
        val pending = scheduler.getPendingJob(ReminderReconcileJobService.JOB_ID)
        assertNotNull("Reconciliation job was not enqueued", pending)
        assertEquals(
            ReminderReconcileJobService::class.java.name,
            pending?.service?.className
        )
    }
}
