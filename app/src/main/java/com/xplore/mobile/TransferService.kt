package com.xplore.mobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class TransferService : Service() {
    private val channelId = "xplore_transfer"
    private val notifyId = 1001

    override fun onCreate() {
        super.onCreate()
        createChannel()
        TransferManager.listener = { task -> onTaskUpdate(task) }
        TransferManager.onServiceCreated()
        startForeground(notifyId, buildNotification(TransferManager.currentTask()))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService 后必须尽快调用 startForeground，这里再兜底一次
        try {
            startForeground(notifyId, buildNotification(TransferManager.currentTask()))
        } catch (_: Throwable) {
        }
        TransferManager.pump()
        TransferManager.maybeStopService()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(channelId, "文件传输", NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(task: TransferTask?) = NotificationCompat.Builder(this, channelId)
        .setSmallIcon(R.drawable.ic_app)
        .setContentTitle(
            when {
                task == null -> "X-plore 文件传输"
                task.state == TransferTask.STATE_DONE -> "传输完成：${task.displayName}"
                task.state == TransferTask.STATE_ERROR -> "传输失败：${task.displayName}"
                task.state == TransferTask.STATE_CANCELED -> "已取消：${task.displayName}"
                task.direction == TransferTask.UPLOAD -> "上传中：${task.displayName}"
                else -> "下载中：${task.displayName}"
            }
        )
        .setContentText(
            when {
                task == null -> "传输服务就绪"
                task.state == TransferTask.STATE_ERROR -> task.error ?: "传输失败"
                task.state == TransferTask.STATE_DONE -> "${formatBytes(task.totalBytes)} 已完成"
                task.state == TransferTask.STATE_CANCELED -> "已取消"
                else -> "${task.progress}% · ${formatBytes(task.doneBytes)} / ${formatBytes(task.totalBytes)}"
            }
        )
        .setProgress(100, task?.progress ?: 0, task == null || task.state == TransferTask.STATE_DOING)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .build()

    /** 仅在主线程被调用（TransferManager 内部通过主线程 Handler 派发） */
    private fun onTaskUpdate(task: TransferTask?) {
        if (task == null) {
            if (TransferManager.hasPendingWork()) return
            stopForeground(true)
            stopSelf()
            return
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.notify(notifyId, buildNotification(task))
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        TransferManager.listener = null
        TransferManager.onServiceDestroyed()
        super.onDestroy()
    }

    companion object {
        fun formatBytes(bytes: Long): String = when {
            bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
            bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
            bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}
