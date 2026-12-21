package com.example.workers

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R
import com.example.core.NovaConstants
import java.util.UUID
import java.util.concurrent.TimeUnit

object NovaNotificationChannels {
    fun ensureCreated(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val reminderChannel = NotificationChannel(
                NovaConstants.CHANNEL_REMINDERS_ID,
                context.getString(R.string.channel_reminders_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_reminders_desc)
            }
            manager.createNotificationChannel(reminderChannel)

            val wakeChannel = NotificationChannel(
                NovaConstants.CHANNEL_WAKEWORD_ID,
                context.getString(R.string.channel_wakeword_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_wakeword_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(wakeChannel)
        }
    }
}

object ReminderScheduler {
    fun schedule(context: Context, reminderId: Long, title: String, triggerAtMillis: Long): String {
        val delayMs = (triggerAtMillis - System.currentTimeMillis()).coerceAtLeast(1_000L)
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(
                workDataOf(
                    NovaConstants.EXTRA_REMINDER_ID to reminderId,
                    NovaConstants.EXTRA_REMINDER_TITLE to title
                )
            )
            .addTag("reminder_$reminderId")
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "nova_reminder_$reminderId",
            ExistingWorkPolicy.REPLACE,
            request
        )
        return request.id.toString()
    }

    fun cancel(context: Context, reminderId: Long, workRequestId: String?) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork("nova_reminder_$reminderId")
        if (!workRequestId.isNullOrBlank()) {
            try {
                wm.cancelWorkById(UUID.fromString(workRequestId))
            } catch (_: Exception) {
            }
        }
    }
}

class ReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val reminderId = inputData.getLong(NovaConstants.EXTRA_REMINDER_ID, 0L)
        val title = inputData.getString(NovaConstants.EXTRA_REMINDER_TITLE).orEmpty().ifBlank {
            "Scheduled reminder"
        }

        NovaNotificationChannels.ensureCreated(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return Result.success()
        }

        val tapIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            reminderId.toInt(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, NovaConstants.CHANNEL_REMINDERS_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("NOVA AI Reminder")
            .setContentText(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(title))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(applicationContext)
            .notify((reminderId.toInt().takeIf { it != 0 } ?: 1001), notification)

        return Result.success()
    }
}
