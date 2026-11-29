package com.example.npucourse.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import androidx.core.net.toUri
import com.example.npucourse.MainActivity
import com.example.npucourse.R
import com.example.npucourse.data.repository.OfficialCampusLifeRepository
import com.example.npucourse.domain.campuslife.*
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class ElectricityBalanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as com.example.npucourse.NpuCourseApp
        if (!app.databaseReady.value) return Result.retry()
        val semester = app.semesterRepository.getCurrentSemesterSync()
        if (!com.example.npucourse.domain.school.SchoolFeatures.forSchool(semester?.schoolId).campusLife) return Result.success()
        val repository = OfficialCampusLifeRepository(applicationContext)
        if (!repository.store.remindersEnabled || repository.store.selection == null) return Result.success()
        val accountRevision = com.example.npucourse.domain.auth.NwpuSession.accountChanges.value
        return try {
            val result = repository.electricity()
            if (com.example.npucourse.domain.auth.NwpuSession.accountChanges.value != accountRevision ||
                app.semesterRepository.getCurrentSemesterSync() != semester
            ) {
                return Result.success()
            }
            repository.store.lastElectricityError = null
            notifyIfLow(applicationContext, result)
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (com.example.npucourse.domain.auth.NwpuSession.accountChanges.value == accountRevision) {
                repository.store.lastElectricityError = failure.message ?: "后台电费查询失败，上次余额保持不变"
            }
            Result.success() // No zero inference, stale reminder or retry storm after login expiry.
        }
    }
    companion object {
        private const val CHANNEL = "dorm_electricity"
        fun schedule(context: Context, supported: Boolean = (context.applicationContext as com.example.npucourse.NpuCourseApp).campusLifeAvailable) {
            if (!supported) {
                WorkManager.getInstance(context).cancelUniqueWork("dorm-electricity-balance")
                context.getSystemService(NotificationManager::class.java)?.cancel(410)
                return
            }
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("dorm-electricity-balance", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ElectricityBalanceWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
        fun notifyIfLow(context: Context, balance: CampusBalance) = synchronized(com.example.npucourse.data.preferences.CampusLifeStore.ELECTRICITY_LOCK) {
            if (!(context.applicationContext as com.example.npucourse.NpuCourseApp).campusLifeAvailable) return@synchronized
            val store = com.example.npucourse.data.preferences.CampusLifeStore(context)
            if (!LowElectricityPolicy.matchesSelection(balance, store.selection)) return@synchronized
            val today = LocalDate.now().toString()
            if (!LowElectricityPolicy.shouldNotify(balance, store.yuanThreshold.toBigDecimalOrNull() ?: return@synchronized,
                store.kwhThreshold.toBigDecimalOrNull() ?: return@synchronized, today, store.lastNotificationDay, store.remindersEnabled, store.selection)) return@synchronized
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return@synchronized
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "宿舍低电费提醒", NotificationManager.IMPORTANCE_DEFAULT))
            if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return@synchronized
            val intent = Intent(context, MainActivity::class.java).setData("npucourse://campus-life".toUri())
            val pending = PendingIntent.getActivity(context, 410, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager.notify(410, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("宿舍电费不足提醒").setContentText("${balance.location} 剩余 ${balance.amount}${balance.unit.label}")
                .setContentIntent(pending).setAutoCancel(true).build())
            store.lastNotificationDay = today
        }
    }
}
