package com.xplore.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class AppState(val activity: MainActivity, val prefs: Prefs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var apiJob: Job? = null
    private var listJob: Job? = null
    private val dirCache = LinkedHashMap<String, ListResult>()

    var device by mutableStateOf(prefs.currentDevice())

    private var _screen by mutableStateOf("home")
    var screen: String
        get() = _screen
        set(value) {
            _screen = value
            if (value == "home" || value == "browse" || value == "multi") {
                lastFilePage = if (value == "multi") "browse" else value
            }
        }

    /** 文件页最近一次停留的页面（home 或 browse），用于从其它 Tab 切回「文件」时恢复现场 */
    private var lastFilePage by mutableStateOf("home")

    var path by mutableStateOf("/sdcard")
    var volumes by mutableStateOf<List<XEntry>>(emptyList())
    var entries by mutableStateOf<List<XEntry>>(emptyList())
    var loading by mutableStateOf(false)
    var query by mutableStateOf("")
    var showHidden by mutableStateOf(false)
    var sortTime by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var sheetEntry by mutableStateOf<XEntry?>(null)
    var confirmDelete by mutableStateOf<List<XEntry>?>(null)
    var showPasswordDialog by mutableStateOf(false)
    var passwordInput by mutableStateOf("")
    var deviceName by mutableStateOf("")
    var readOnly by mutableStateOf(false)
    var transferTab by mutableStateOf(0)

    // ---- 设备列表变更版本号（让 Compose 能订阅 SharedPreferences 的变化）----
    private var devicesVersion by mutableStateOf(0)
    fun devices(): List<DeviceConfig> = devicesVersion.let { prefs.devices() }

    // ---- 局域网扫描状态 ----
    var scanning by mutableStateOf(false)
        private set
    var scanProgress by mutableStateOf(0)
        private set
    var scanTotal by mutableStateOf(0)
        private set
    var scanSubnets by mutableStateOf<List<String>>(emptyList())
        private set
    var scanResults by mutableStateOf<List<ScanResult>>(emptyList())
        private set
    var scanMessage by mutableStateOf("")
        private set
    private var scanJob: Job? = null

    // ---- 音频试听 ----
    var audioEntry by mutableStateOf<XEntry?>(null)
    var audioPlaying by mutableStateOf(false)
    var audioPercent by mutableStateOf(0f)
    val player = AudioPlayer()

    fun say(msg: String) {
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }

    /** 把网络异常转成用户看得懂的中文提示（断链、服务未开、超时等） */
    private fun friendly(e: Exception, prefix: String = "请求失败"): String {
        val addr = "${device.host}:${device.port}"
        val hint = "连接失败：$addr 无法连接，请确认设备在线并已开启 X-plore 无线文件共享"
        return when (e) {
            is java.net.SocketTimeoutException -> "连接超时：$addr 无响应，请稍后重试"
            is java.net.ConnectException -> hint
            is java.net.UnknownHostException -> "无法解析地址：${device.host}"
            is java.net.SocketException -> "连接中断：$addr"
            is java.io.IOException -> {
                val m = e.message.orEmpty()
                if (m.startsWith("Failed to connect") || m.startsWith("unexpected end of stream") || m == "Canceled") hint
                else m.ifEmpty { prefix }
            }
            else -> e.message ?: prefix
        }
    }

    private fun api(block: suspend (XploreApi) -> Unit) {
        apiJob = scope.launch {
            loading = true
            try {
                withContext(Dispatchers.IO) { block(XploreApi(device)) }
            } catch (e: AuthRequiredException) {
                showPasswordDialog = true
            } catch (e: CancellationException) {
                // 已取消，忽略
            } catch (e: Exception) {
                say(friendly(e, "请求失败"))
            } finally {
                loading = false
            }
        }
    }

    fun loadRoot(notify: Boolean = false) {
        dirCache.clear()
        apiJob?.cancel()
        apiJob = scope.launch {
            loading = true
            try {
                val r = withContext(Dispatchers.IO) { XploreApi(device).listRoot() }
                volumes = r.entries.filter { it.type == 0 }
                deviceName = r.deviceName.ifEmpty { device.name }
                val first = r.entries.firstOrNull { it.type == 0 }
                if (first != null) {
                    val p = first.mount ?: "/"
                    val lr = withContext(Dispatchers.IO) { XploreApi(device).list(p) }
                    dirCache[p] = lr
                    // 只在底部「文件」页处于首页时刷新列表；若用户已进入子目录则不打断
                    if (screen == "home") applyList(p, lr, resetQuery = false)
                }
                if (notify) say("连接已刷新")
            } catch (e: AuthRequiredException) {
                showPasswordDialog = true
            } catch (e: CancellationException) {
                // 已取消
            } catch (e: Exception) {
                say(friendly(e, if (notify) "刷新失败" else "加载存储卷失败"))
            } finally {
                loading = false
            }
        }
    }

    fun loadDir(target: String, forceRefresh: Boolean = false) {
        val cached = if (forceRefresh) null else dirCache[target]
        if (cached != null) {
            applyList(target, cached)
            return
        }
        listJob?.cancel()
        listJob = scope.launch {
            loading = true
            try {
                val r = withContext(Dispatchers.IO) { XploreApi(device).list(target) }
                dirCache[target] = r
                if (dirCache.size > 60) dirCache.remove(dirCache.keys.first())
                applyList(target, r)
            } catch (e: AuthRequiredException) {
                showPasswordDialog = true
            } catch (e: CancellationException) {
                // 已被新的目录请求取代
            } catch (e: Exception) {
                say(friendly(e, "目录加载失败"))
            } finally {
                loading = false
            }
        }
    }

    private fun applyList(target: String, r: ListResult, resetQuery: Boolean = true) {
        path = target
        entries = r.entries
        readOnly = r.readOnly
        if (resetQuery) query = ""
        selected = emptySet()
    }

    fun refresh() {
        dirCache.remove(path)
        if (path == "/") loadRoot() else loadDir(path, forceRefresh = true)
    }

    /** 底部「文件」Tab：恢复到之前停留的页面与目录，不改变已进入的路径 */
    fun openFilesTab() {
        if (screen == "multi") selected = emptySet()
        screen = if (lastFilePage == "browse") "browse" else "home"
    }

    fun openEntry(e: XEntry) {
        if (e.type == 1 || e.type == 0) {
            screen = "browse"
            val p = if (e.type == 0) (e.mount ?: "/") else e.path
            loadDir(p)
        } else if (e.isAudio) {
            startAudio(e)
        } else {
            sheetEntry = e
        }
    }

    fun startAudio(e: XEntry) {
        audioEntry = e
        audioPercent = 0f
        audioPlaying = false
        player.play(e, XploreApi(device).fileUrl(e)) { msg ->
            audioPlaying = false
            say(msg)
        }
    }

    fun toggleAudio() {
        val e = audioEntry ?: return
        // 还没准备好（首次加载中/上次失败）时点播放按钮 = 重新加载并播放
        if (!player.isReady) {
            startAudio(e)
            return
        }
        player.toggle()
        audioPlaying = player.isPlaying
    }

    fun seekAudio(percent: Float) {
        audioPercent = percent
        player.seek(percent.toInt())
    }

    fun stopAudio() {
        player.stop()
        audioEntry = null
        audioPlaying = false
        audioPercent = 0f
    }

    fun download(vararg items: XEntry) {
        if (items.isEmpty()) return
        val files = items.filter { it.type == 2 }
        val skipped = items.size - files.size
        if (skipped > 0) say("已跳过 $skipped 个文件夹（暂不支持下载文件夹）")
        if (files.isEmpty()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+：先下载到应用专属临时目录，完成后通过 MediaStore 发布到公共 Download/Xplore
            val dir = tempDownloadDir()
            if (dir == null) {
                say("无法创建下载临时目录，请检查存储空间")
                return
            }
            files.forEach { e ->
                TransferManager.enqueueDownload(device, e, File(dir, e.name), publishToDownloads = true)
            }
            say("已加入下载队列：${files.size} 项（保存到 Download/Xplore）")
            return
        }

        // Android 9 及以下：直接写入公共 Download/Xplore，需要存储读写权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE),
                100
            )
            say("需要存储权限才能保存到 Download/Xplore，请授权后重试")
            return
        }
        val dir = publicDownloadDir()
        if (dir == null) {
            say("无法写入 Download/Xplore，请检查存储权限或存储空间")
            return
        }
        files.forEach { e ->
            TransferManager.enqueueDownload(device, e, File(dir, e.name))
        }
        say("已加入下载队列：${files.size} 项（保存到 Download/Xplore）")
    }

    fun delete(items: List<XEntry>) {
        if (items.isEmpty()) return
        api { a ->
            items.forEach { e -> a.delete(e.path, e.fs) }
            withContext(Dispatchers.Main) {
                confirmDelete = null
                selected = emptySet()
                sheetEntry = null
                if (screen == "multi") screen = "browse"
                refresh()
                say("已删除 ${items.size} 项")
            }
        }
    }

    /** 在当前目录新建文件夹；校验通过返回 true（实际请求异步执行） */
    fun createDir(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            say("请输入文件夹名称")
            return false
        }
        if (trimmed.contains('/') || trimmed.contains('\\')) {
            say("文件夹名称不能包含斜杠")
            return false
        }
        val parent = path
        val target = (if (parent == "/") "" else parent.trimEnd('/')) + "/" + trimmed
        api { a ->
            a.newDir(target)
            withContext(Dispatchers.Main) {
                dirCache.remove(parent)
                say("已新建文件夹：$trimmed")
                loadDir(parent, forceRefresh = true)
            }
        }
        return true
    }

    fun prepareUploads(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val names = mutableListOf<String>()
        uris.forEach { uri ->
            val name = queryName(uri) ?: "upload_${System.currentTimeMillis()}.bin"
            val tmp = File(activity.cacheDir, "up_${System.currentTimeMillis()}_${name}")
            try {
                activity.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmp).use { out -> input.copyTo(out) }
                } ?: return@forEach
                TransferManager.enqueueUpload(device, name, path, tmp)
                names.add(name)
            } catch (e: Exception) {
                say("读取文件失败：${e.message}")
            }
        }
        if (names.isNotEmpty()) {
            dirCache.remove(path)
            say("已加入上传队列：${names.size} 项")
        }
    }

    fun goBack() {
        when (screen) {
            "multi" -> screen = "browse"
            "browse" -> {
                if (path != "/sdcard" && path != "/") {
                    val parts = path.trimEnd('/').split('/').filter { it.isNotEmpty() }
                    val parent = if (parts.size <= 1) "/" else "/" + parts.dropLast(1).joinToString("/")
                    loadDir(parent)
                } else screen = "home"
            }
            "home" -> activity.finish()
            else -> screen = "home"
        }
    }

    private fun queryName(uri: Uri): String? {
        return try {
            activity.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Android 9 及以下：公共 Download/Xplore 目录 */
    private fun publicDownloadDir(): File? {
        return try {
            val pub = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Xplore")
            if ((pub.exists() || pub.mkdirs()) && pub.canWrite()) pub else null
        } catch (_: Throwable) {
            null
        }
    }

    /** Android 10+：应用专属下载中转目录（无需权限），完成后由 MediaStore 发布到公共 Download/Xplore */
    private fun tempDownloadDir(): File? {
        return try {
            val base = activity.getExternalFilesDir(null) ?: activity.filesDir
            val dir = File(base, "download_tmp")
            if (dir.exists() || dir.mkdirs()) dir else null
        } catch (_: Throwable) {
            null
        }
    }

    fun applyPassword(pwd: String) {
        val hash = XploreApi.computePassHash(pwd)
        device = device.copy(passHash = hash)
        prefs.addOrUpdate(device)
        devicesVersion++
        showPasswordDialog = false
        passwordInput = ""
        say("密码已保存")
        loadRoot()
    }

    fun switchDevice(config: DeviceConfig) {
        stopAudio()
        listJob?.cancel()
        device = config
        prefs.setCurrent(config.id)
        dirCache.clear()
        entries = emptyList()
        volumes = emptyList()
        deviceName = ""
        path = "/sdcard"
        query = ""
        selected = emptySet()
        readOnly = false
        screen = "home"
        loadRoot()
    }

    fun addDevice(host: String, portStr: String, password: String): Boolean {
        val hostValue = host.trim()
        val port = portStr.trim().toIntOrNull()
        if (hostValue.isEmpty() || port == null || port !in 1..65535) {
            say("请填写有效的 IP 与端口")
            return false
        }
        val passHash = if (password.isEmpty()) "" else XploreApi.computePassHash(password)
        val existing = prefs.devices().firstOrNull { it.host == hostValue && it.port == port }
        val cfg = existing?.copy(passHash = passHash.ifEmpty { existing.passHash })
            ?: DeviceConfig(
                id = "dev_${System.currentTimeMillis()}",
                name = hostValue,
                host = hostValue,
                port = port,
                passHash = passHash
            )
        prefs.addOrUpdate(cfg)
        devicesVersion++
        switchDevice(cfg)
        return true
    }

    fun removeDevice(d: DeviceConfig) {
        if (prefs.devices().size <= 1) {
            say("至少保留一个设备")
            return
        }
        val wasCurrent = device.id == d.id
        if (!prefs.remove(d.id)) {
            say("删除失败")
            return
        }
        devicesVersion++
        if (wasCurrent) {
            val next = prefs.currentDevice()
            switchDevice(next)
            say("已删除并切换到：${next.name}")
        } else {
            say("已删除设备：${d.name}")
        }
    }

    fun addScannedDevice(r: ScanResult) {
        val existing = prefs.devices().firstOrNull { it.host == r.host && it.port == r.port }
        if (existing != null) {
            switchDevice(existing)
            say("已切换到 ${existing.name}")
            return
        }
        val cfg = DeviceConfig(
            id = "dev_${System.currentTimeMillis()}",
            name = r.deviceName.ifEmpty { r.host },
            host = r.host,
            port = r.port,
            passHash = ""
        )
        prefs.addOrUpdate(cfg)
        devicesVersion++
        say("已添加设备：${cfg.name}")
        switchDevice(cfg)
    }

    fun startScan() {
        if (scanning) return
        scanJob?.cancel()
        scanning = true
        scanProgress = 0
        scanTotal = 0
        scanSubnets = emptyList()
        scanResults = emptyList()
        scanMessage = ""
        scanJob = scope.launch {
            try {
                val subnets = withContext(Dispatchers.IO) { LanScanner.discover() }
                scanSubnets = subnets.map { it.label }
                val hosts = subnets.flatMap { it.hosts }
                if (hosts.isEmpty()) {
                    scanMessage = "未检测到可扫描的局域网（请确认已连接 Wi-Fi 或网线）"
                    return@launch
                }
                val ports = (listOf(DEFAULT_PORT) + prefs.devices().map { it.port } + device.port)
                    .distinct()
                    .sorted()
                val targets = ArrayList<Pair<String, Int>>(hosts.size * ports.size)
                hosts.forEach { h -> ports.forEach { p -> targets.add(h to p) } }
                scanTotal = targets.size
                val gate = Semaphore(48)
                coroutineScope {
                    for ((h, p) in targets) {
                        launch(Dispatchers.IO) {
                            val r = gate.withPermit {
                                if (isActive) LanScanner.probe(h, p) else null
                            }
                            withContext(Dispatchers.Main) {
                                scanProgress += 1
                                if (r != null && scanResults.none { it.host == r.host && it.port == r.port }) {
                                    scanResults = (scanResults + r).sortedBy {
                                        LanScanner.ipToLong(it.host) * 100000L + it.port
                                    }
                                }
                            }
                        }
                    }
                }
                scanMessage = if (scanResults.isEmpty()) {
                    "未发现设备（已扫描 ${targets.size} 个地址）"
                } else {
                    "发现 ${scanResults.size} 台设备，点击「添加」保存"
                }
            } catch (e: CancellationException) {
                scanMessage = "已停止扫描"
            } catch (e: Throwable) {
                scanMessage = "扫描失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                scanning = false
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        scanning = false
        scanMessage = "已停止扫描"
    }

    fun testConnection(host: String, portStr: String, password: String) {
        val port = portStr.trim().toIntOrNull() ?: return say("端口无效")
        val cfg = DeviceConfig(
            id = device.id, name = device.name, host = host.trim(), port = port,
            passHash = if (password.isEmpty()) "" else XploreApi.computePassHash(password)
        )
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { XploreApi(cfg).listRoot() }
                device = cfg
                prefs.addOrUpdate(cfg)
                devicesVersion++
                deviceName = r.deviceName.ifEmpty { cfg.name }
                say("连接成功：${r.deviceName}")
                loadRoot()
            } catch (e: Exception) {
                say("连接失败：${e.message}")
            }
        }
    }

    fun quitServer() {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { XploreApi(device).quit() }
                say("已关闭 X-plore WiFi 服务")
            } catch (e: Exception) {
                say("关闭失败：${e.message}")
            }
        }
    }

    fun visibleEntries(): List<XEntry> {
        var list = entries.filter { showHidden || !it.hidden }
        if (query.isNotEmpty()) list = list.filter { it.name.contains(query, true) }
        return if (sortTime) list.sortedByDescending { it.time } else list.sortedWith(
            compareBy<XEntry> { if (it.type == 1) 0 else 1 }.thenBy { it.name.lowercase() }
        )
    }

    companion object {
        const val DEFAULT_PORT = 1111
    }
}
