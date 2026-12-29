package com.aurelia.keyboard.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.aurelia.keyboard.R
import com.aurelia.keyboard.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Manages the permanent update notification pinned in the Android notification panel:
 * - Zero "What's New" text inside notifications (What's New stays strictly inside the app).
 * - Single "Update" button -> downloads directly in the notification panel with live progress bar.
 * - On completion -> single "Install" button launches the Android Package Installer immediately.
 * - Automatically cleared the instant the updated APK finishes installing.
 */
object UpdateNotificationHelper {

    const val CHANNEL_ID = "patricks_keyboard_updates"
    const val NOTIFICATION_ID = 4021

    const val ACTION_START_DOWNLOAD = "com.aurelia.keyboard.ACTION_START_UPDATE_DOWNLOAD"
    const val EXTRA_VERSION_CODE = "extra_version_code"
    const val EXTRA_VERSION_NAME = "extra_version_name"
    const val EXTRA_APK_URL = "extra_apk_url"
    const val EXTRA_INSTALL_APK_PATH = "extra_install_apk_path"

    private const val JOB_ID_PERIODIC_CHECK = 7001
    private const val JOB_ID_DOWNLOAD = 7002

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "App Updates",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Notifies when a new Patrick's Keyboard update is available"
                    setShowBadge(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun buildStartDownloadPendingIntent(context: Context, info: UpdateInfo): PendingIntent {
        val intent = Intent(context, UpdateActionReceiver::class.java).apply {
            action = ACTION_START_DOWNLOAD
            putExtra(EXTRA_VERSION_CODE, info.versionCode)
            putExtra(EXTRA_VERSION_NAME, info.versionName)
            putExtra(EXTRA_APK_URL, info.apkUrl)
        }
        return PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun showPersistentUpdateNotification(context: Context, info: UpdateInfo) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val updatePi = buildStartDownloadPendingIntent(context, info)
        val openAppPi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle("Patrick's Keyboard v${info.versionName} available")
            .setContentText("New update is ready to download.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPi)
            // ONLY a single "Update" button — zero What's New, zero other options!
            .addAction(0, "Update", updatePi)
            .build()

        notification.flags = notification.flags or Notification.FLAG_ONGOING_EVENT
        nm.notify(NOTIFICATION_ID, notification)
    }

    fun showDownloadingNotification(
        context: Context,
        info: UpdateInfo,
        downloadedBytes: Long,
        totalBytes: Long,
        percent: Int
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val text = if (percent >= 0 && totalBytes > 0) {
            val dlMb = String.format("%.1f", downloadedBytes / (1024f * 1024f))
            val totMb = String.format("%.1f", totalBytes / (1024f * 1024f))
            "$percent% · $dlMb / $totMb MB"
        } else {
            "Downloading update…"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle("Downloading v${info.versionName}…")
            .setContentText(text)
            .setProgress(100, percent.coerceIn(0, 100), percent < 0)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()

        notification.flags = notification.flags or Notification.FLAG_ONGOING_EVENT
        nm.notify(NOTIFICATION_ID, notification)
    }

    fun showReadyToInstallNotification(context: Context, info: UpdateInfo, apkFile: File) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val installPendingIntent = if (AppUpdateManager.canInstallPackages(context)) {
            val apkUri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID + 2,
                installIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            val permIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_INSTALL_APK_PATH, apkFile.absolutePath)
                putExtra(EXTRA_VERSION_CODE, info.versionCode)
                putExtra(EXTRA_VERSION_NAME, info.versionName)
                putExtra(EXTRA_APK_URL, info.apkUrl)
            }
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID + 2,
                permIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle("Update v${info.versionName} ready")
            .setContentText("Tap Install to finish updating.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(false)
            .setContentIntent(installPendingIntent)
            // ONLY a single "Install" button once downloaded!
            .addAction(0, "Install", installPendingIntent)
            .build()

        notification.flags = notification.flags or Notification.FLAG_ONGOING_EVENT
        nm.notify(NOTIFICATION_ID, notification)
    }

    fun showDownloadFailedNotification(context: Context, info: UpdateInfo) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val retryPi = buildStartDownloadPendingIntent(context, info)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle("Update v${info.versionName} download failed")
            .setContentText("Tap Update to try again.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(0, "Update", retryPi)
            .build()

        notification.flags = notification.flags or Notification.FLAG_ONGOING_EVENT
        nm.notify(NOTIFICATION_ID, notification)
    }

    fun clearUpdateNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIFICATION_ID)
    }

    /**
     * Schedules silent background update checks every 15 minutes (no app open required).
     */
    fun schedulePeriodicUpdateCheck(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val existing = scheduler.allPendingJobs.any { it.id == JOB_ID_PERIODIC_CHECK }
        if (existing) return
        val component = ComponentName(context, UpdateCheckJobService::class.java)
        val job = JobInfo.Builder(JOB_ID_PERIODIC_CHECK, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setRequiresBatteryNotLow(true)
            .setPeriodic(15 * 60 * 1000L)
            .build()
        try {
            scheduler.schedule(job)
        } catch (_: Throwable) {
        }
    }

    fun enqueueDownloadJob(context: Context, info: UpdateInfo) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val extras = PersistableBundle().apply {
            putInt(EXTRA_VERSION_CODE, info.versionCode)
            putString(EXTRA_VERSION_NAME, info.versionName)
            putString(EXTRA_APK_URL, info.apkUrl)
        }
        val component = ComponentName(context, UpdateDownloadJobService::class.java)
        val job = JobInfo.Builder(JOB_ID_DOWNLOAD, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setOverrideDeadline(0L)
            .setExtras(extras)
            .build()
        try {
            scheduler.schedule(job)
        } catch (_: Throwable) {
        }
    }
}

/**
 * Handles tapping the "Update" button inside the notification panel:
 * immediately switches the notification to a live progress bar & starts downloading in background.
 */
class UpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != UpdateNotificationHelper.ACTION_START_DOWNLOAD) return
        val versionCode = intent.getIntExtra(UpdateNotificationHelper.EXTRA_VERSION_CODE, 0)
        val versionName = intent.getStringExtra(UpdateNotificationHelper.EXTRA_VERSION_NAME) ?: return
        val apkUrl = intent.getStringExtra(UpdateNotificationHelper.EXTRA_APK_URL) ?: return
        val info = UpdateInfo(versionCode = versionCode, versionName = versionName, apkUrl = apkUrl, changelog = "")
        UpdateNotificationHelper.showDownloadingNotification(context, info, 0L, -1L, 0)
        UpdateNotificationHelper.enqueueDownloadJob(context, info)
    }
}

/**
 * Periodic silent background job (every 15 min) that posts the update notification even if the app is closed.
 */
class UpdateCheckJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        scope.launch {
            try {
                when (val result = AppUpdateManager.checkForUpdate()) {
                    is UpdateState.Available ->
                        UpdateNotificationHelper.showPersistentUpdateNotification(applicationContext, result.info)
                    is UpdateState.UpToDate ->
                        UpdateNotificationHelper.clearUpdateNotification(applicationContext)
                    else -> Unit
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

/**
 * Downloads the update APK in the background while updating the notification progress bar live,
 * then displays the single "Install" button when finished.
 */
class UpdateDownloadJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        val extras = params?.extras ?: return false
        val versionCode = extras.getInt(UpdateNotificationHelper.EXTRA_VERSION_CODE, 0)
        val versionName = extras.getString(UpdateNotificationHelper.EXTRA_VERSION_NAME) ?: return false
        val apkUrl = extras.getString(UpdateNotificationHelper.EXTRA_APK_URL) ?: return false
        val info = UpdateInfo(versionCode = versionCode, versionName = versionName, apkUrl = apkUrl, changelog = "")

        scope.launch {
            try {
                var lastNotifPct = -1
                val result = AppUpdateManager.downloadUpdate(applicationContext, info) { dl, tot, pct ->
                    if (pct != lastNotifPct && (pct % 2 == 0 || pct == 100 || pct < 0)) {
                        lastNotifPct = pct
                        UpdateNotificationHelper.showDownloadingNotification(applicationContext, info, dl, tot, pct)
                    }
                }
                result.fold(
                    onSuccess = { apkFile ->
                        UpdateNotificationHelper.showReadyToInstallNotification(applicationContext, info, apkFile)
                    },
                    onFailure = {
                        UpdateNotificationHelper.showDownloadFailedNotification(applicationContext, info)
                    }
                )
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

/**
 * Automatically clears the persistent update notification the exact instant the app update finishes installing.
 */
class UpdateInstalledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            UpdateNotificationHelper.clearUpdateNotification(context)
        }
    }
}
