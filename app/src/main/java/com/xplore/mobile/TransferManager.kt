package com.xplore.mobile

import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object TransferManager {
    private val _tasks = MutableStateFlow<List<TransferTask>>(emptyList())
    val tasks: StateFlow<List<TransferTask>> = _tasks.asStateFlow()

    private val queue = ConcurrentLinkedQueue<Work>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "xplore-transfer").apply { isDaemon = true }
    }
    private val pumpLock = Any()

    @Volatile
    private var pumping = false

    @Volatile
    private var currentWork: Work? = null

    @Volatile
    private var serviceStarted = false

    @Volatile
    private var lastNotifyAt = 0L

    /** 仅在主线程回调：task 为 null 表示可以停止前台服务 */
    var listener: ((TransferTask?) -> Unit)? = null

    data class Work(
        val device: DeviceConfig,
        val task: TransferTask,
        val canceled: AtomicBoolean = AtomicBoolean(false),
        val sourceFile: File? = null,
        val entry: XEntry? = null,
        val destFile: File? = null,
        val fs: String? = null,
        /** true 表示 destFile 只是应用专属中转文件，下载完成后需通过 MediaStore 发布到公共 Download/Xplore */
        val publishToDownloads: Boolean = false
    )

    private class Throttle {
        private var last = 0L
        fun should(): Boolean {
            val now = SystemClock.uptimeMillis()
            if (now - last >= 150L) {
                last = now
                return true
            }
            return false
        }
    }

    fun enqueueUpload(device: DeviceConfig, displayName: String, remoteDir: String, sourceFile: File, fs: String? = null) {
        val path = remoteDir.trimEnd('/') + "/" + displayName
        val task = TransferTask(
            displayName = displayName,
            remotePath = path,
            direction = TransferTask.UPLOAD,
            totalBytes = sourceFile.length()
        )
        queue.add(Work(device, task, sourceFile = sourceFile, fs = fs))
        setTask(task)
        notifyListener(task, force = true)
        ensureService()
        pump()
    }

    fun enqueueDownload(
        device: DeviceConfig,
        entry: XEntry,
        destFile: File,
        publishToDownloads: Boolean = false
    ) {
        destFile.parentFile?.mkdirs()
        val part = File(destFile.parentFile, destFile.name + ".part")
        val startAt = if (part.exists()) part.length() else 0L
        val task = TransferTask(
            displayName = entry.name,
            remotePath = entry.path,
            direction = TransferTask.DOWNLOAD,
            totalBytes = entry.size.coerceAtLeast(startAt),
            doneBytes = startAt,
            resumeSupported = true
        )
        queue.add(Work(device, task, entry = entry, destFile = destFile, publishToDownloads = publishToDownloads))
        setTask(task)
        notifyListener(task, force = true)
        ensureService()
        pump()
    }

    fun cancel(id: Long) {
        queue.firstOrNull { it.task.id == id }?.canceled?.set(true)
        currentWork?.takeIf { it.task.id == id }?.canceled?.set(true)
        _tasks.update { list ->
            list.map {
                if (it.id == id && it.state == TransferTask.STATE_DOING) {
                    it.copy(state = TransferTask.STATE_CANCELED, error = "已取消")
                } else it
            }
        }
        notifyListener(null, force = true)
    }

    fun clearDone() {
        _tasks.update { list -> list.filter { it.state != TransferTask.STATE_DONE } }
    }

    fun remove(id: Long) {
        _tasks.update { list -> list.filter { it.id != id } }
    }

    fun currentTask(): TransferTask? =
        _tasks.value.firstOrNull { it.state == TransferTask.STATE_DOING } ?: _tasks.value.firstOrNull()

    fun hasPendingWork(): Boolean = queue.isNotEmpty() || pumping || currentWork != null

    /** 由 Service.onCreate 调用 */
    fun onServiceCreated() {
        serviceStarted = true
    }

    /** 由 Service.onDestroy 调用 */
    fun onServiceDestroyed() {
        serviceStarted = false
        if (hasPendingWork()) ensureService()
    }

    /** 由 Service.onStartCommand 调用：确保没有挂起任务时及时停掉前台服务 */
    fun maybeStopService() {
        mainHandler.post { onPumpIdle() }
    }

    private fun ensureService() {
        if (serviceStarted) return
        serviceStarted = true
        try {
            val intent = Intent(App.instance, TransferService::class.java)
            if (Build.VERSION.SDK_INT >= 26) App.instance.startForegroundService(intent)
            else App.instance.startService(intent)
        } catch (_: Throwable) {
            // 前台服务启动失败时，队列仍在进程内继续执行，只是没有通知栏进度
            serviceStarted = false
        }
    }

    /** 线程安全地写入单个任务状态；已取消的任务不会被并发回写覆盖 */
    private fun setTask(task: TransferTask) {
        _tasks.update { list ->
            val idx = list.indexOfFirst { it.id == task.id }
            if (idx < 0) {
                listOf(task) + list
            } else {
                val old = list[idx]
                if (old.state == TransferTask.STATE_CANCELED && task.state != TransferTask.STATE_CANCELED) {
                    list
                } else {
                    list.toMutableList().also { it[idx] = task }
                }
            }
        }
    }

    private fun notifyListener(task: TransferTask?, force: Boolean) {
        if (task != null) {
            val now = SystemClock.uptimeMillis()
            if (!force && task.state == TransferTask.STATE_DOING && now - lastNotifyAt < 250L) return
            lastNotifyAt = now
        }
        mainHandler.post { listener?.invoke(task) }
    }

    fun pump() {
        synchronized(pumpLock) {
            if (pumping) return
            pumping = true
        }
        try {
            worker.execute {
                try {
                    while (true) {
                        val work = queue.poll() ?: break
                        if (work.canceled.get()) continue
                        currentWork = work
                        try {
                            runWork(work)
                        } finally {
                            currentWork = null
                        }
                    }
                } catch (_: Throwable) {
                    // 兜底：工作线程绝不因意外错误退出，否则后续任务会永久卡在进行中
                } finally {
                    synchronized(pumpLock) { pumping = false }
                    mainHandler.post { onPumpIdle() }
                }
            }
        } catch (_: Throwable) {
            synchronized(pumpLock) { pumping = false }
        }
    }

    /** 主线程执行：队列空闲时通知服务停止，否则继续推进队列 */
    private fun onPumpIdle() {
        if (queue.isNotEmpty()) {
            pump()
            return
        }
        if (pumping || currentWork != null) return
        listener?.invoke(null)
    }

    private fun runWork(work: Work) {
        var t = work.task
        val api = XploreApi(work.device)
        val throttle = Throttle()
        try {
            if (t.direction == TransferTask.UPLOAD) {
                val src = work.sourceFile ?: throw IOException("缺少源文件")
                if (!src.exists()) throw IOException("源文件已不存在")
                api.upload(t.remotePath, src, work.fs) { done ->
                    if (work.canceled.get()) throw IOException("已取消")
                    t = t.copy(doneBytes = done)
                    if (throttle.should()) {
                        setTask(t)
                        notifyListener(t, force = false)
                    }
                }
            } else {
                val entry = work.entry ?: throw IOException("缺少文件信息")
                if (entry.type != 2) throw IOException("不支持下载文件夹")
                val dest = work.destFile ?: throw IOException("缺少目标路径")
                val part = File(dest.parentFile, dest.name + ".part")
                var startAt = if (part.exists()) part.length() else 0L
                if (entry.size > 0 && startAt > entry.size) {
                    part.delete()
                    startAt = 0L
                }
                val progress = { done: Long, expected: Long ->
                    if (work.canceled.get()) throw IOException("已取消")
                    t = t.copy(doneBytes = done, totalBytes = if (expected > 0) expected else t.totalBytes)
                    if (throttle.should()) {
                        setTask(t)
                        notifyListener(t, force = false)
                    }
                }
                val total: Long = if (entry.size > 0 && startAt == entry.size) {
                    // 本地临时文件已经完整（例如上次已下载完但发布到公共目录失败），直接进入保存步骤
                    startAt
                } else {
                    try {
                        api.downloadToFile(entry, part, startAt, progress)
                    } catch (e: HttpStatusException) {
                        if (e.code == 416 && startAt > 0) {
                            // 本地残留的 .part 比远端文件还大，丢弃后从头重下
                            part.delete()
                            t = t.copy(doneBytes = 0, totalBytes = entry.size)
                            setTask(t)
                            api.downloadToFile(entry, part, 0, progress)
                        } else {
                            throw e
                        }
                    }
                }
                if (!part.exists()) throw IOException("下载文件写入失败")
                if (total == 0L && entry.size > 0L) throw IOException("服务端返回了空文件")
                val finishedBytes = if (t.totalBytes > 0) t.totalBytes else part.length()
                if (work.publishToDownloads && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    // Android 10+：通过 MediaStore 发布到公共 Download/Xplore/（无需存储权限）
                    DownloadsPublisher.publishToDownloads(entry.name, entry.mime, part)
                    part.delete()
                    if (dest.exists()) dest.delete()
                } else {
                    // Android 9 及以下：直接落到公共 Download/Xplore/，并通知媒体库刷新
                    if (dest.exists()) dest.delete()
                    if (!part.renameTo(dest)) {
                        try {
                            part.copyTo(dest, overwrite = true)
                        } finally {
                            part.delete()
                        }
                    }
                    try {
                        MediaScannerConnection.scanFile(
                            App.instance,
                            arrayOf(dest.absolutePath),
                            arrayOf(entry.mime),
                            null
                        )
                    } catch (_: Throwable) {
                    }
                }
                t = t.copy(doneBytes = finishedBytes)
            }
            t = t.copy(state = TransferTask.STATE_DONE, error = null)
            setTask(t)
            notifyListener(t, force = true)
        } catch (e: Throwable) {
            val canceled = work.canceled.get() || e.message == "已取消"
            val state = if (canceled) TransferTask.STATE_CANCELED else TransferTask.STATE_ERROR
            val msg = if (canceled) "已取消" else friendlyError(e)
            t = t.copy(state = state, error = msg)
            setTask(t)
            notifyListener(t, force = true)
            if (!canceled) {
                val action = if (t.direction == TransferTask.UPLOAD) "上传" else "下载"
                toast("$action 失败：${t.displayName}（$msg）")
            }
        }
    }

    private fun toast(msg: String) {
        mainHandler.post {
            try {
                Toast.makeText(App.instance, msg, Toast.LENGTH_LONG).show()
            } catch (_: Throwable) {
            }
        }
    }

    private fun friendlyError(e: Throwable): String {
        val raw = e.message?.trim().orEmpty()
        return when {
            e is AuthRequiredException -> "需要访问密码"
            e is HttpStatusException -> raw.ifEmpty { "请求失败（HTTP ${e.code}）" }
            e is SocketTimeoutException -> "连接超时，请检查网络"
            e is UnknownHostException -> "无法解析服务器地址"
            e is ConnectException -> "无法连接服务器"
            e is SecurityException -> "没有存储读写权限"
            raw.contains("ENOSPC", true) || raw.contains("No space left", true) -> "手机存储空间不足"
            raw.contains("EACCES", true) || raw.contains("Permission denied", true) -> "没有访问权限"
            raw.isEmpty() -> e.javaClass.simpleName
            else -> raw.take(120)
        }
    }
}
