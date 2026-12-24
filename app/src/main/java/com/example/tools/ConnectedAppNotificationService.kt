package com.example.tools

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.NovaApplication
import com.example.core.ConnectedAppDataHelper
import com.example.domain.model.ConnectedAppMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "ConnectedAppNotifSvc"

/**
 * Opt-in Android NotificationListenerService that captures real incoming messages & alerts
 * STRICTLY from apps the user explicitly connected in NOVA AI's Tools tab.
 *
 * Security & privacy design:
 * - Unconnected apps are immediately ignored.
 * - Ongoing system notifications & obvious OTP/verification codes are never stored.
 * - PendingIntents stay strictly in-memory so tapping a captured item opens that exact chat/alert.
 */
class ConnectedAppNotificationService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.d(TAG, "NotificationListener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        if (sbn.isOngoing) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val app = applicationContext as? NovaApplication ?: return
        serviceScope.launch {
            try {
                val connected = app.repository.getConnectedApps()
                    .firstOrNull { it.packageName == pkg } ?: return@launch

                val extras = notification.extras ?: return@launch
                val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)
                    ?: connected.appName)
                    .toString()
                    .trim()

                val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
                val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty().trim()
                val body = when {
                    bigText.isNotBlank() -> bigText
                    text.isNotBlank() -> text
                    else -> subText
                }

                if (ConnectedAppDataHelper.isNoiseNotification(title, body)) return@launch
                if (ConnectedAppDataHelper.looksLikeSensitiveOtp(title, body)) return@launch

                val key = sbn.key
                notification.contentIntent?.let { pi ->
                    if (pendingIntents.size > 150) pendingIntents.clear()
                    pendingIntents[key] = pi
                }

                app.repository.recordConnectedAppEvent(
                    packageName = pkg,
                    appName = connected.appName,
                    source = "notification",
                    title = title,
                    content = body,
                    timestamp = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    notificationKey = key
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed capturing notification from $pkg", e)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.key?.let { pendingIntents.remove(it) }
    }

    companion object {
        private val pendingIntents = ConcurrentHashMap<String, PendingIntent>()

        fun isAccessEnabled(context: Context): Boolean {
            return try {
                val cn = ComponentName(context, ConnectedAppNotificationService::class.java)
                val flat = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ).orEmpty()
                flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString())
            } catch (_: Exception) {
                false
            }
        }

        fun openNotificationAccessSettings(context: Context): Boolean {
            return try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun tryOpenOriginalNotification(notificationKey: String?): Boolean {
            if (notificationKey.isNullOrBlank()) return false
            val pi = pendingIntents[notificationKey] ?: return false
            return try {
                pi.send()
                true
            } catch (_: Exception) {
                pendingIntents.remove(notificationKey)
                false
            }
        }
    }
}

object ConnectedAppMetadataReader {
    fun read(context: Context, packageName: String, fallbackName: String): ConnectedAppMetadata {
        return try {
            val pm = context.packageManager
            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            val appInfo = pInfo.applicationInfo
            val label = appInfo?.let { pm.getApplicationLabel(it).toString() } ?: fallbackName
            val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            ConnectedAppMetadata(
                packageName = packageName,
                appName = label.ifBlank { fallbackName },
                versionName = pInfo.versionName?.takeIf { it.isNotBlank() } ?: "Unknown",
                installedAt = pInfo.firstInstallTime,
                updatedAt = pInfo.lastUpdateTime,
                isSystemApp = isSystem
            )
        } catch (_: Exception) {
            ConnectedAppMetadata(
                packageName = packageName,
                appName = fallbackName,
                versionName = "Unknown",
                installedAt = 0L,
                updatedAt = 0L,
                isSystemApp = false
            )
        }
    }

    fun openAppInfoSettings(context: Context, packageName: String): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.fromParts("package", packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
