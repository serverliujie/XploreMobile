@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.xplore.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val CPrimary = Color(0xFF6750A4)
private val COnPrimary = Color.White
private val CPrimaryContainer = Color(0xFFEADDFF)
private val COnPrimaryContainer = Color(0xFF21005D)
private val CSurface = Color(0xFFFEF7FF)
private val CSurface2 = Color(0xFFF3EDF7)
private val CSurface3 = Color(0xFFE8E0EC)
private val CBg = Color(0xFFF4F1F7)
private val CText = Color(0xFF1D1B20)
private val CMuted = Color(0xFF625B71)
private val CSuccess = Color(0xFF2E7D5B)
private val CSuccessBg = Color(0xFFE3F5EC)
private val CWarn = Color(0xFF9A6700)
private val CWarnBg = Color(0xFFFFF3D6)
private val CDanger = Color(0xFFB3261E)
private val CDangerBg = Color(0xFFFCE8E6)
private val CBlue = Color(0xFF1A73E8)
private val CBlueBg = Color(0xFFE3F0FF)

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private var appState: AppState? = null

    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        appState?.prepareUploads(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (Build.VERSION.SDK_INT in 23..28 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE),
                100
            )
        }
        window.statusBarColor = android.graphics.Color.parseColor("#FEF7FF")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                appState?.goBack() ?: finish()
            }
        })
        setContent {
            val st = remember { AppState(this, prefs) }
            appState = st
            LaunchedEffect(Unit) { st.loadRoot() }
            MaterialTheme(
                colorScheme = lightColorScheme(primary = CPrimary, background = CBg, surface = CSurface, error = CDanger)
            ) {
                XploreApp(st)
            }
        }
    }

    fun pickFiles() = pickFileLauncher.launch(arrayOf("*/*"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XploreApp(st: AppState) {
    val tasks by TransferManager.tasks.collectAsState()
    LaunchedEffect(st.audioEntry) {
        if (st.audioEntry != null) {
            while (isActive) {
                st.audioPlaying = st.player.isPlaying
                val dur = st.player.durationMs
                if (dur > 0) st.audioPercent = (st.player.positionMs * 100f / dur).coerceIn(0f, 100f)
                delay(400)
            }
        }
    }
    Scaffold(containerColor = CBg, bottomBar = { BottomBar(st) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            // 页面内容占满剩余空间，底部给迷你试听条留出自身高度（否则 fillMaxSize 会把 MiniPlayer 挤成 0 高）
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (st.screen) {
                    "home" -> HomeScreen(st)
                    "browse", "multi" -> BrowseScreen(st)
                    "transfers" -> TransferScreen(st, tasks)
                    "devices" -> DevicesScreen(st)
                }
            }
            if (st.audioEntry != null) MiniPlayer(st)
        }
    }
    if (st.sheetEntry != null) FileActionsDialog(st)
    if (st.confirmDelete != null) DeleteConfirmDialog(st)
    if (st.showPasswordDialog) PasswordDialog(st)
}

@Composable
fun BottomBar(st: AppState) {
    val items = listOf(
        Triple("home", "文件", Icons.Default.Folder),
        Triple("transfers", "传输", Icons.Default.SwapVert),
        Triple("devices", "设备", Icons.Default.Devices)
    )
    val active = when (st.screen) {
        "browse", "multi" -> "home"
        "transfers" -> "transfers"
        "devices" -> "devices"
        else -> "home"
    }
    val doing = TransferManager.tasks.value.count { it.state == TransferTask.STATE_DOING }
    NavigationBar(containerColor = CSurface, tonalElevation = 0.dp) {
        items.forEach { (id, label, icon) ->
            NavigationBarItem(
                selected = active == id,
                onClick = { if (id == "home") st.openFilesTab() else st.screen = id },
                icon = {
                    Box {
                        Icon(icon, null, modifier = Modifier.size(21.dp))
                        if (id == "transfers" && doing > 0) {
                            Box(
                                Modifier.size(8.dp).clip(CircleShape).background(CDanger)
                                    .align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp)
                            )
                        }
                    }
                },
                label = { Text(label, fontSize = 10.sp) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = CPrimary,
                    selectedTextColor = CPrimary,
                    unselectedIconColor = CMuted,
                    unselectedTextColor = CMuted,
                    indicatorColor = Color.Transparent
                )
            )
        }
    }
}

@Composable
fun HomeScreen(st: AppState) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("X-plore 文件", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { st.loadRoot(notify = true) }) {
                Icon(Icons.Default.Refresh, "刷新连接", tint = CText)
            }
        }
        Column(
            Modifier.padding(horizontal = 18.dp, vertical = 4.dp).fillMaxWidth()
                .clip(RoundedCornerShape(20.dp)).background(CPrimaryContainer).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(CPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Storage, null, tint = COnPrimary, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        st.deviceName.ifEmpty { st.device.name },
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = COnPrimaryContainer,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${st.device.host}:${st.device.port}",
                        fontSize = 11.sp, color = COnPrimaryContainer.copy(alpha = 0.75f)
                    )
                }
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(CSuccessBg)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(CSuccess))
                    Spacer(Modifier.width(4.dp))
                    Text("已连接", fontSize = 10.sp, color = CSuccess)
                }
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = COnPrimaryContainer.copy(alpha = 0.2f))
            Spacer(Modifier.height(9.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("已授权 · 可读写", fontSize = 11.sp, color = COnPrimaryContainer.copy(alpha = 0.85f))
                Text("局域网", fontSize = 11.sp, color = COnPrimaryContainer.copy(alpha = 0.85f))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "存储卷", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CMuted,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )
        Column(
            Modifier.padding(horizontal = 18.dp).clip(RoundedCornerShape(18.dp)).background(CSurface2)
                .border(1.dp, CText.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
        ) {
            st.volumes.forEachIndexed { idx, v ->
                Row(
                    Modifier.fillMaxWidth().clickable { st.openEntry(v) }
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isUsb = v.mount?.contains("storage/") == true
                    val isRoot = v.mount == "/"
                    val (bg, fg, ic) = when {
                        isRoot -> Triple(CWarnBg, CWarn, Icons.Default.Security)
                        isUsb -> Triple(CSuccessBg, CSuccess, Icons.Default.Usb)
                        else -> Triple(CBlueBg, CBlue, Icons.Default.SdCard)
                    }
                    Box(
                        Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(bg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(ic, null, tint = fg, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(v.label ?: v.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(v.mount ?: v.path, fontSize = 11.sp, color = CMuted, maxLines = 1)
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.width(90.dp)) {
                        Text(
                            "可用 ${TransferService.formatBytes(v.spaceFree)}",
                            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.End)
                        )
                        Text(
                            "共 ${TransferService.formatBytes(v.spaceTotal)}",
                            fontSize = 10.sp, color = CMuted, modifier = Modifier.align(Alignment.End)
                        )
                        val used = if (v.spaceTotal > 0) (100 - v.spaceFree * 100f / v.spaceTotal) / 100f else 0f
                        Box(
                            Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                                .background(CSurface3).padding(top = 0.dp)
                        ) {
                            Box(Modifier.fillMaxWidth(used.coerceIn(0f, 1f)).height(3.dp).background(CPrimary))
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.ChevronRight, null, tint = CMuted, modifier = Modifier.size(16.dp))
                }
                if (idx < st.volumes.lastIndex) HorizontalDivider(color = CText.copy(alpha = 0.08f))
            }
        }
        if (st.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), color = CPrimary)
        }
    }
}

@Composable
fun BrowseScreen(st: AppState) {
    val multi = st.screen == "multi"
    val list by remember(st.entries, st.query, st.showHidden, st.sortTime) {
        derivedStateOf { st.visibleEntries() }
    }
    // 进入/切换目录后列表回到顶部
    val listState = rememberLazyListState()
    LaunchedEffect(st.path) { listState.scrollToItem(0) }
    var showAddMenu by remember { mutableStateOf(false) }
    var showNewDir by remember { mutableStateOf(false) }
    // 列表原本停在底部时点了音频：迷你试听条出现会占去底部高度，自动滚到新的底部，保证刚点的那一行仍可见
    val miniVisible = st.audioEntry != null
    var keepAtEndWhenMini by remember { mutableStateOf(false) }
    LaunchedEffect(miniVisible) {
        if (miniVisible && keepAtEndWhenMini) {
            keepAtEndWhenMini = false
            withFrameNanos { }
            withFrameNanos { }
            listState.scrollBy(100000f)
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { st.goBack() }) {
                    Icon(Icons.Default.ArrowBack, "返回", tint = CText)
                }
                Text(
                    if (multi) "已选 ${st.selected.size} 项" else "文件",
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                )
                if (multi) {
                    IconButton(onClick = {
                        st.selected = if (st.selected.size == list.size) emptySet() else list.map { it.name }.toSet()
                    }) { Icon(Icons.Default.CheckCircle, "全选", tint = CPrimary) }
                } else {
                    IconButton(onClick = { st.screen = "multi"; st.selected = emptySet() }) {
                        Icon(Icons.Default.CheckCircleOutline, "多选", tint = CText)
                    }
                }
            }
            if (st.loading) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().height(2.dp),
                    color = CPrimary,
                    trackColor = Color.Transparent
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { st.screen = "home" }) {
                    Text("全部卷", color = CPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                val parts = st.path.split('/').filter { it.isNotEmpty() }
                var acc = ""
                parts.forEach { p ->
                    val segmentPath = "$acc/$p"
                    acc = segmentPath
                    Text("/", color = CMuted, fontSize = 12.sp)
                    TextButton(contentPadding = PaddingValues(horizontal = 4.dp), onClick = { st.loadDir(segmentPath) }) {
                        Text(p, color = CPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (!multi) {
                OutlinedTextField(
                    value = st.query,
                    onValueChange = { st.query = it },
                    placeholder = { Text("搜索当前目录", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = CMuted, modifier = Modifier.size(16.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(48.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = CText.copy(alpha = 0.12f),
                        focusedBorderColor = CPrimary,
                        unfocusedContainerColor = CSurface2,
                        focusedContainerColor = CSurface2
                    )
                )
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp)) {
                FilterChip(
                    selected = true,
                    onClick = { st.sortTime = !st.sortTime },
                    label = { Text(if (st.sortTime) "时间" else "名称", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Default.Sort, null, modifier = Modifier.size(13.dp)) },
                    modifier = Modifier.padding(end = 6.dp)
                )
                FilterChip(
                    selected = st.showHidden,
                    onClick = { st.showHidden = !st.showHidden },
                    label = { Text("隐藏文件", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Default.Visibility, null, modifier = Modifier.size(13.dp)) },
                    modifier = Modifier.padding(end = 6.dp)
                )
                FilterChip(
                    selected = false,
                    onClick = { st.refresh() },
                    label = { Text("刷新", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Default.Refresh, null, modifier = Modifier.size(13.dp)) }
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // 列表一直铺到屏幕底部（FAB 只是悬浮在上面，不占行）；多选时底部有操作栏，给它留出被遮挡的高度
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = if (multi) 76.dp else 8.dp)
            ) {
                items(list, key = { it.path }) { e ->
                    val isSel = multi && st.selected.contains(e.name)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if (isSel) CPrimaryContainer else Color.Transparent)
                            .clickable {
                                if (multi) {
                                    st.selected = if (isSel) st.selected - e.name else st.selected + e.name
                                } else {
                                    if (e.isAudio && !listState.canScrollForward) keepAtEndWhenMini = true
                                    st.openEntry(e)
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (multi) {
                            Box(
                                Modifier.size(21.dp).clip(CircleShape)
                                    .border(2.dp, if (isSel) CPrimary else CMuted, CircleShape)
                                    .background(if (isSel) CPrimary else Color.Transparent),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSel) Icon(Icons.Default.Check, null, tint = COnPrimary, modifier = Modifier.size(13.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                        }
                        val (bg, fg, ic) = entryIcon(e)
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(bg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(ic, null, tint = fg, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (e.type == 1) "文件夹" else TransferService.formatBytes(e.size),
                                    fontSize = 11.sp, color = CMuted
                                )
                                if (e.hidden) {
                                    Spacer(Modifier.width(6.dp))
                                    Text("隐藏", fontSize = 10.sp, color = CMuted,
                                        modifier = Modifier.background(CSurface3, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
                                }
                            }
                        }
                        if (!multi) {
                            IconButton(onClick = { st.sheetEntry = e }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.MoreVert, null, tint = CMuted, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }
        }
        if (multi) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(CSurface2)
                    .border(1.dp, CText.copy(alpha = 0.08f), RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp))
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TextButton(onClick = {
                    val items = list.filter { st.selected.contains(it.name) }
                    st.download(*items.toTypedArray())
                }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Download, null, tint = CPrimary)
                        Text("下载选中", fontSize = 11.sp, color = CText)
                    }
                }
                TextButton(onClick = {
                    val items = list.filter { st.selected.contains(it.name) }
                    if (items.isNotEmpty()) st.confirmDelete = items
                }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Delete, null, tint = CDanger)
                        Text("删除选中", fontSize = 11.sp, color = CDanger)
                    }
                }
            }
        } else {
            FloatingActionButton(
                onClick = { showAddMenu = true },
                containerColor = CPrimary,
                contentColor = COnPrimary,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 20.dp)
            ) {
                Icon(Icons.Default.Add, "添加到当前目录")
            }
        }
    }
    if (showAddMenu) {
        AlertDialog(
            onDismissRequest = { showAddMenu = false },
            title = { Text("添加到当前目录", fontSize = 14.sp) },
            text = {
                Column {
                    Text(st.path, fontSize = 11.sp, color = CMuted, maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { showAddMenu = false; st.activity.pickFiles() }) {
                        Icon(Icons.Default.Upload, null, tint = CPrimary)
                        Spacer(Modifier.width(10.dp))
                        Text("上传文件", color = CText)
                    }
                    TextButton(onClick = { showAddMenu = false; showNewDir = true }) {
                        Icon(Icons.Default.CreateNewFolder, null, tint = CPrimary)
                        Spacer(Modifier.width(10.dp))
                        Text("新建文件夹", color = CText)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAddMenu = false }) { Text("取消") } }
        )
    }
    if (showNewDir) NewFolderDialog(st) { showNewDir = false }
}

@Composable
fun NewFolderDialog(st: AppState, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("新建文件夹", fontSize = 14.sp) },
        text = {
            Column {
                Text("位置：${st.path}", fontSize = 11.sp, color = CMuted, maxLines = 2)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("文件夹名称", fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (st.createDir(name)) onClose()
            }) { Text("新建", color = CPrimary) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } }
    )
}

private fun entryIcon(e: XEntry): Triple<Color, Color, ImageVector> = when {
    e.type == 1 -> Triple(CSurface2, CPrimary, Icons.Default.Folder)
    e.isAudio -> Triple(CWarnBg, CWarn, Icons.Default.AudioFile)
    else -> Triple(CBlueBg, CBlue, Icons.Default.InsertDriveFile)
}

@Composable
fun TransferScreen(st: AppState, tasks: List<TransferTask>) {
    val doing = tasks.filter { it.state == TransferTask.STATE_DOING }
    val done = tasks.filter { it.state == TransferTask.STATE_DONE || it.state == TransferTask.STATE_ERROR || it.state == TransferTask.STATE_CANCELED }
    val list = if (st.transferTab == 0) doing else done
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("传输中心", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { st.say("传输服务运行中") }) { Icon(Icons.Default.Refresh, null, tint = CText) }
        }
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                .background(CWarnBg).fillMaxWidth().padding(11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Info, null, tint = CWarn, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("前台服务保活：切后台或锁屏后继续传输，下载支持断点续传", fontSize = 11.sp, color = CWarn)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.padding(horizontal = 18.dp)) {
            Button(
                onClick = { st.transferTab = 0 },
                modifier = Modifier.weight(1f).padding(end = 4.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (st.transferTab == 0) CPrimary else CSurface2,
                    contentColor = if (st.transferTab == 0) COnPrimary else CMuted)
            ) { Text("进行中 ${doing.size}", fontSize = 12.sp) }
            Button(
                onClick = { st.transferTab = 1 },
                modifier = Modifier.weight(1f).padding(start = 4.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (st.transferTab == 1) CPrimary else CSurface2,
                    contentColor = if (st.transferTab == 1) COnPrimary else CMuted)
            ) { Text("已完成", fontSize = 12.sp) }
        }
        if (st.transferTab == 1 && done.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("共 ${done.size} 项", fontSize = 11.sp, color = CMuted)
                TextButton(onClick = { TransferManager.clearDone() }) {
                    Icon(Icons.Default.DeleteOutline, null, tint = CDanger, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("清除列表", fontSize = 11.sp, color = CDanger)
                }
            }
        }
        if (list.isEmpty()) {
            Text("暂无任务", fontSize = 12.sp, color = CMuted, modifier = Modifier.padding(32.dp).align(Alignment.CenterHorizontally))
        }
        list.forEach { t ->
            Column(
                Modifier.padding(horizontal = 18.dp, vertical = 5.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp)).background(CSurface2)
                    .border(1.dp, CText.copy(alpha = 0.08f), RoundedCornerShape(16.dp)).padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (t.direction == TransferTask.UPLOAD) CPrimaryContainer else CBlueBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (t.direction == TransferTask.UPLOAD) Icons.Default.Upload else Icons.Default.Download,
                            null, tint = if (t.direction == TransferTask.UPLOAD) CPrimary else CBlue,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.displayName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            "${if (t.direction == TransferTask.UPLOAD) "上传至" else "下载到"} 手机 · ${TransferService.formatBytes(t.totalBytes)}",
                            fontSize = 11.sp, color = CMuted
                        )
                    }
                    Text("${t.progress}%", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CPrimary)
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(CSurface3)) {
                    Box(Modifier.fillMaxWidth(t.progress / 100f).height(6.dp).background(CPrimary))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when (t.state) {
                            TransferTask.STATE_DONE -> "已完成"
                            TransferTask.STATE_ERROR -> "失败：${t.error ?: ""}"
                            TransferTask.STATE_CANCELED -> "已取消"
                            else -> "${TransferService.formatBytes(t.doneBytes)}${if (t.resumeSupported) " · 断点续传" else ""}"
                        },
                        fontSize = 11.sp, color = if (t.state == TransferTask.STATE_ERROR) CDanger else CMuted
                    )
                    if (t.state == TransferTask.STATE_DONE) {
                        TextButton(contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            onClick = { TransferManager.remove(t.id) }) {
                            Text("清除", fontSize = 11.sp, color = CDanger)
                        }
                    } else if (t.state == TransferTask.STATE_DOING) {
                        TextButton(contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            onClick = { TransferManager.cancel(t.id) }) {
                            Text("取消", fontSize = 11.sp, color = CMuted)
                        }
                    } else {
                        TextButton(contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            onClick = { TransferManager.remove(t.id) }) {
                            Text("清除", fontSize = 11.sp, color = CDanger)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DevicesScreen(st: AppState) {
    var host by remember { mutableStateOf(st.device.host) }
    var port by remember { mutableStateOf(st.device.port.toString()) }
    var password by remember { mutableStateOf("") }
    var confirmDel by remember { mutableStateOf<DeviceConfig?>(null) }
    var showScan by remember { mutableStateOf(false) }
    val saved = st.devices()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { st.screen = "home" }) { Icon(Icons.Default.ArrowBack, null, tint = CText) }
            Text("设备与连接", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { showScan = true; st.startScan() }) {
                Icon(Icons.Default.Search, "扫描局域网设备", tint = CText)
            }
        }
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                .background(CWarnBg).fillMaxWidth().padding(11.dp)
        ) {
            Icon(Icons.Default.Security, null, tint = CWarn, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("当前服务未设密码，同网段任何人可读写。建议在 X-plore 内开启密码，App 会自动记忆认证哈希。", fontSize = 11.sp, color = CWarn)
        }
        Spacer(Modifier.height(10.dp))
        Text("已保存设备", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        saved.forEach { d ->
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 4.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp)).background(CSurface2)
                    .border(1.dp, if (d.id == st.device.id) CPrimary else CText.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                    .clickable { st.switchDevice(d) }.padding(start = 12.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(CPrimary), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Devices, null, tint = COnPrimary, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("${d.host} : ${d.port} · ${if (d.passHash.isEmpty()) "无密码" else "已设密码"}", fontSize = 11.sp, color = CMuted)
                }
                if (d.id == st.device.id) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(CSuccess))
                        Spacer(Modifier.width(4.dp))
                        Text("当前", fontSize = 11.sp, color = CSuccess)
                    }
                }
                IconButton(onClick = { confirmDel = d }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.DeleteOutline, "删除设备", tint = CDanger, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        Text("添加 / 测试连接", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        OutlinedTextField(host, { host = it }, label = { Text("IP 地址", fontSize = 11.sp) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp))
        OutlinedTextField(port, { port = it }, label = { Text("端口", fontSize = 11.sp) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp))
        OutlinedTextField(password, { password = it }, label = { Text("访问密码（可选）", fontSize = 11.sp) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp))
        Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
            Button(onClick = { st.testConnection(host, port, password) }, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(999.dp)) { Text("测试连接", fontSize = 12.sp) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { st.addDevice(host, port, password) },
                shape = RoundedCornerShape(999.dp)) { Text("添加并切换", fontSize = 12.sp, color = CDanger) }
        }
        TextButton(onClick = { st.quitServer() }, modifier = Modifier.padding(horizontal = 14.dp)) {
            Text("关闭 X-plore WiFi 服务", fontSize = 12.sp, color = CDanger)
        }
    }
    confirmDel?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmDel = null },
            title = { Text("删除设备") },
            text = {
                Text(
                    "确定从已保存列表中删除「${d.name}」(${d.host}:${d.port}) 吗？" +
                        if (d.id == st.device.id) "\n\n这是当前正在使用的设备，删除后将自动切换到其它设备。" else ""
                )
            },
            confirmButton = {
                TextButton(onClick = { st.removeDevice(d); confirmDel = null }) { Text("删除", color = CDanger) }
            },
            dismissButton = { TextButton(onClick = { confirmDel = null }) { Text("取消") } }
        )
    }
    if (showScan) {
        ScanDialog(st, onClose = {
            if (st.scanning) st.stopScan()
            showScan = false
        })
    }
}

@Composable
fun ScanDialog(st: AppState, onClose: () -> Unit) {
    val saved = st.devices()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("扫描局域网设备", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 400.dp)) {
                Text(
                    "仅扫描 192.168.x / 10.x / 172.16-31.x 私网网段，默认端口 ${AppState.DEFAULT_PORT}",
                    fontSize = 11.sp, color = CMuted
                )
                Spacer(Modifier.height(10.dp))
                if (st.scanning) {
                    val ratio = if (st.scanTotal > 0) st.scanProgress.toFloat() / st.scanTotal else 0f
                    LinearProgressIndicator(
                        progress = { ratio.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = CPrimary,
                        trackColor = CSurface3
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (st.scanTotal > 0) "正在扫描 ${st.scanProgress}/${st.scanTotal}" else "正在检测本机网络…",
                        fontSize = 12.sp, color = CText, fontWeight = FontWeight.Medium
                    )
                    if (st.scanSubnets.isNotEmpty()) {
                        Text(st.scanSubnets.joinToString("，"), fontSize = 10.sp, color = CMuted)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("已发现 ${st.scanResults.size} 台设备", fontSize = 11.sp, color = CPrimary, fontWeight = FontWeight.SemiBold)
                } else if (st.scanMessage.isNotEmpty()) {
                    Text(st.scanMessage, fontSize = 12.sp, color = CText)
                } else {
                    Text("点击「开始扫描」查找同网段的 X-plore 文件服务", fontSize = 12.sp, color = CMuted)
                }
                if (st.scanResults.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        st.scanResults.forEach { r ->
                            ScanResultRow(r, saved, st.device.id) {
                                st.addScannedDevice(r)
                                onClose()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (st.scanning) st.stopScan() else st.startScan() },
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (st.scanning) CSurface3 else CPrimary,
                    contentColor = if (st.scanning) CText else COnPrimary
                )
            ) {
                Icon(if (st.scanning) Icons.Default.Close else Icons.Default.Search, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (st.scanning) "取消扫描" else if (st.scanTotal > 0) "重新扫描" else "开始扫描", fontSize = 12.sp)
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("关闭", color = CMuted) } }
    )
}

@Composable
private fun ScanResultRow(r: ScanResult, saved: List<DeviceConfig>, currentId: String, onAdd: () -> Unit) {
    val exist = saved.firstOrNull { it.host == r.host && it.port == r.port }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp)).background(CSurface2)
            .padding(start = 10.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(CSuccessBg), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Wifi, null, tint = CSuccess, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                r.deviceName.ifEmpty { "X-plore 服务" },
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
            )
            Text("${r.host}:${r.port}${if (r.needPassword) " · 需要密码" else ""}", fontSize = 10.sp, color = CMuted)
        }
        TextButton(
            onClick = onAdd,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
        ) {
            Text(
                if (exist != null) (if (exist.id == currentId) "当前" else "切换") else "添加",
                fontSize = 11.sp, color = CPrimary
            )
        }
    }
}

@Composable
fun MiniPlayer(st: AppState) {
    val e = st.audioEntry ?: return
    Column(
        Modifier.fillMaxWidth().background(CSurface2)
            .border(1.dp, CText.copy(alpha = 0.1f), RoundedCornerShape(0.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().height(46.dp).padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(CWarnBg), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.AudioFile, null, tint = CWarn, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(e.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${TransferService.formatBytes(e.size)} · 试听", fontSize = 10.sp, color = CMuted, maxLines = 1)
            }
            IconButton(onClick = { st.toggleAudio() }, modifier = Modifier.size(40.dp)) {
                Icon(
                    if (st.audioPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (st.audioPlaying) "暂停试听" else "播放试听",
                    tint = CPrimary, modifier = Modifier.size(26.dp)
                )
            }
            IconButton(onClick = { st.stopAudio() }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, "关闭试听", tint = CMuted, modifier = Modifier.size(18.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Slider(
                value = st.audioPercent,
                onValueChange = { st.seekAudio(it) },
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f).height(34.dp)
            )
            val dur = st.player.durationMs
            val cur = if (dur > 0) st.audioPercent / 100f * dur else 0f
            Text(
                "${formatTime(cur.toInt())} / ${formatTime(dur)}",
                fontSize = 10.sp, color = CMuted, modifier = Modifier.padding(start = 6.dp)
            )
        }
    }
}

private fun formatTime(ms: Int): String {
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

@Composable
fun FileActionsDialog(st: AppState) {
    val e = st.sheetEntry ?: return
    AlertDialog(
        onDismissRequest = { st.sheetEntry = null },
        title = { Text(e.name, fontSize = 14.sp, maxLines = 1) },
        text = {
            Column {
                if (e.isAudio) {
                    TextButton(onClick = { st.sheetEntry = null; st.startAudio(e) }) {
                        Icon(Icons.Default.PlayArrow, null, tint = CPrimary)
                        Spacer(Modifier.width(10.dp))
                        Text("试听", color = CText)
                    }
                }
                if (e.type == 2) {
                    TextButton(onClick = { st.sheetEntry = null; st.download(e) }) {
                        Icon(Icons.Default.Download, null, tint = CPrimary)
                        Spacer(Modifier.width(10.dp))
                        Text("下载到手机", color = CText)
                    }
                }
                TextButton(onClick = { st.confirmDelete = listOf(e); st.sheetEntry = null }) {
                    Icon(Icons.Default.Delete, null, tint = CDanger)
                    Spacer(Modifier.width(10.dp))
                    Text("删除", color = CDanger)
                }
            }
        },
        confirmButton = { TextButton(onClick = { st.sheetEntry = null }) { Text("取消") } }
    )
}

@Composable
fun DeleteConfirmDialog(st: AppState) {
    val items = st.confirmDelete ?: return
    val risky = items.any { !it.path.startsWith("/sdcard") }
    AlertDialog(
        onDismissRequest = { st.confirmDelete = null },
        title = { Text(if (risky) "危险路径确认" else "确认删除") },
        text = {
            Text(
                "确定删除选中的 ${items.size} 项吗？此操作不可恢复。" +
                    if (risky) "\n\n注意：包含系统目录（非 /sdcard），请确认不是系统关键文件！" else ""
            )
        },
        confirmButton = {
            TextButton(onClick = { st.delete(items) }) { Text("删除", color = CDanger) }
        },
        dismissButton = { TextButton(onClick = { st.confirmDelete = null }) { Text("取消") } }
    )
}

@Composable
fun PasswordDialog(st: AppState) {
    AlertDialog(
        onDismissRequest = { st.showPasswordDialog = false },
        title = { Text("输入访问密码") },
        text = {
            OutlinedTextField(
                value = st.passwordInput,
                onValueChange = { st.passwordInput = it },
                label = { Text("X-plore WiFi 密码") },
                singleLine = true
            )
        },
        confirmButton = { TextButton(onClick = { st.applyPassword(st.passwordInput) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = { st.showPasswordDialog = false }) { Text("取消") } }
    )
}
