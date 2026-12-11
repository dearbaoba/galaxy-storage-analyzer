package com.dearbaoba.phonestorageanalyzer.ui

import android.graphics.drawable.Drawable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.dearbaoba.phonestorageanalyzer.AppRow
import com.dearbaoba.phonestorageanalyzer.ShizukuKind
import com.dearbaoba.phonestorageanalyzer.Copy
import com.dearbaoba.phonestorageanalyzer.Intents
import com.dearbaoba.phonestorageanalyzer.Necessity
import com.dearbaoba.phonestorageanalyzer.Tone
import com.dearbaoba.phonestorageanalyzer.Snapshot
import com.dearbaoba.phonestorageanalyzer.displayBytes
import com.dearbaoba.phonestorageanalyzer.formatBytes
import com.dearbaoba.phonestorageanalyzer.formatUsed
import com.dearbaoba.phonestorageanalyzer.idle30
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(state: Snapshot, initialBoard: String?, onOpen: (String) -> Unit, onTrimCache: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var users by remember { mutableStateOf(true) }
    var bySize by remember { mutableStateOf(true) }
    var board by remember(initialBoard) { mutableStateOf(if (initialBoard == "idle") "idle" else "apps") }
    val shown = state.apps
        .filter { if (board != "apps") true else if (users) !it.isSystem else it.isSystem }
        .filter {
            val q = query.trim()
            q.isEmpty() || it.label.contains(q, true) || it.packageName.contains(q, true)
        }
        .let { list ->
            if (bySize) list.sortedByDescending { it.totalBytes ?: it.estimateApkBytes ?: 0L }
            else list.sortedBy { it.label.lowercase() }
        }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("应用") })
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.visibilityIncomplete) {
                SectionCard {
                    Text(Copy.LIST_MAYBE_INCOMPLETE, fontWeight = FontWeight.SemiBold)
                    Muted("没有声明查询全部软件包。下面不是全部应用。可见合计和已授予数量只覆盖看得到的应用。")
                    Muted(Copy.NOT_RISK)
                }
            }
            if (!state.usageGranted && state.scanned) {
                Muted("未开使用情况访问，大小是安装包估计，不含数据与缓存。")
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                label = { Text("搜索应用名或包名") },
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = board == "apps", onClick = { board = "apps" }, label = { Text("应用") })
                FilterChip(selected = board == "idle", onClick = { board = "idle" }, label = { Text("未使用") })
                FilterChip(selected = board == "perm", onClick = { board = "perm" }, label = { Text("权限") })
                FilterChip(selected = board == "cache", onClick = { board = "cache" }, label = { Text("缓存") })
            }
            if (board == "apps") {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = users, onClick = { users = true }, label = { Text("用户应用") })
                FilterChip(selected = !users, onClick = { users = false }, label = { Text("系统应用") })
                FilterChip(selected = bySize, onClick = { bySize = true }, label = { Text("按大小") })
                FilterChip(selected = !bySize, onClick = { bySize = false }, label = { Text("按名称") })
            }
            }
        }
        if (!state.scanned) {
            MutedText("先在总览里扫描。这里不会编一份应用清单。")
            return
        }
        if (board == "idle") {
            IdleBoard(state, shown, onOpen)
            return
        }
        if (board == "perm") {
            PermissionBoard(shown, onOpen)
            return
        }
        if (board == "cache") {
            CacheBoard(state, shown, onTrimCache)
            return
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                val bytes = shown.sumOf { it.totalBytes ?: it.estimateApkBytes ?: 0L }
                val prefix = if (state.usageGranted) "" else "约 "
                Text(
                    "可见 ${shown.size} 个 · $prefix${formatBytes(bytes)}",
                    modifier = Modifier.padding(vertical = 8.dp),
                    fontWeight = FontWeight.Medium,
                )
                if (!state.usageGranted) Muted("合计是安装包估计，不含数据与缓存。")
            }
            if (shown.isEmpty()) item { Text("没有匹配的应用") }
            items(shown, key = { it.packageName }) { app ->
                AppListRow(app) { onOpen(app.packageName) }
            }
        }
    }
}

@Composable
private fun AppListRow(app: AppRow, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(app.packageName, Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(app.label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(app.displayBytes(), fontWeight = FontWeight.SemiBold)
                }
                Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!app.enabled) Text("已停用", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (app.hasUsageStats && app.appBytes != null) {
                    Text(
                        "应用体 ${formatBytes(app.appBytes)} · 数据 ${formatBytes(app.userDataBytes ?: 0)} · 缓存 ${formatBytes(app.cacheBytes ?: 0)}",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "敏感权限 ${app.grantedSensitive} 项 · ${Copy.NOT_RISK}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun AppIcon(pkg: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            val drawable: Drawable = try {
                context.packageManager.getApplicationIcon(pkg)
            } catch (_: Throwable) {
                return@withContext null
            }
            try {
                drawable.toBitmap(96, 96).asImageBitmap()
            } catch (_: Throwable) {
                null
            }
        }
    }
    val image = bmp
    if (image != null) {
        Image(image, contentDescription = null, modifier = modifier.clip(RoundedCornerShape(12.dp)))
    } else {
        Surface(modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {}
    }
}

@Composable
private fun IdleBoard(state: Snapshot, apps: List<AppRow>, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf(setOf<String>()) }
    var queue by remember { mutableStateOf(listOf<String>()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        queue = if (result.resultCode == android.app.Activity.RESULT_OK) queue.drop(1) else emptyList()
    }
    LaunchedEffect(queue.firstOrNull()) {
        val pkg = queue.firstOrNull() ?: return@LaunchedEffect
        try {
            launcher.launch(Intents.uninstallIntent(context, pkg))
        } catch (_: Throwable) {
            queue = emptyList()
        }
    }
    val rows = apps.filter { it.idle30() }.sortedByDescending { it.totalBytes ?: it.estimateApkBytes ?: 0L }
    val bytes = rows.sumOf { it.totalBytes ?: it.estimateApkBytes ?: 0L }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            if (!state.usageGranted) {
                Text("需要使用情况访问", fontWeight = FontWeight.SemiBold)
                Muted("没有这项权限，就不能判断应用上次打开的时间。不会把没读到写成已经闲置。")
                TextButton(onClick = { Intents.safeStart(context, Intents.usage(context), "没能打开使用情况设置。") }) {
                    Text("前往使用情况访问")
                }
            } else {
                Text(if (rows.isEmpty()) "没有 30 天未打开的用户应用" else "${rows.size} 个 · ${formatBytes(bytes)}", fontWeight = FontWeight.SemiBold)
                Muted("勾选后依次卸载。系统一次确认一个，取消就停下来。卸完再扫描，列表才会少掉。")
                if (picked.isNotEmpty()) {
                    TextButton(onClick = { queue = picked.toList() }) { Text("依次卸载 ${picked.size} 个") }
                }
            }
        }
        if (state.usageGranted) {
            items(rows, key = { it.packageName }) { app ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Checkbox(
                                checked = app.packageName in picked,
                                onCheckedChange = { on ->
                                    picked = if (on) picked + app.packageName else picked - app.packageName
                                },
                            )
                            AppIcon(app.packageName, Modifier.size(40.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Muted(if (app.lastUsedAt > 0L) formatUsed(app.lastUsedAt) else "安装超过 30 天，没有使用记录")
                            }
                            Text(app.displayBytes(), fontWeight = FontWeight.SemiBold)
                        }
                        Row {
                            TextButton(onClick = { onOpen(app.packageName) }) { Text("详情") }
                            TextButton(onClick = { queue = listOf(app.packageName) }) { Text("卸载") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionBoard(apps: List<AppRow>, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val granted = apps.map { app -> app to app.permissions.filter { it.granted } }.filter { it.second.isNotEmpty() }
    val order = listOf("位置", "相机", "麦克风", "通讯录", "电话与通话记录", "短信", "媒体与文件", "通知", "附近设备", "本地网络", "日历", "账号", "身体传感器", "身体活动")
    val present = granted.flatMap { it.second.map { perm -> perm.group } }.distinct()
    val groups = present.sortedWith(compareBy({ name -> order.indexOf(name).let { if (it < 0) 100 else it } }, { it }))
    var group by remember(groups.joinToString()) { mutableStateOf(groups.firstOrNull() ?: "") }
    var onlyExtra by remember { mutableStateOf(false) }
    val rows = granted.mapNotNull { (app, perms) ->
        val inGroup = perms.filter { it.group == group }
        if (inGroup.isEmpty()) null else app to inGroup
    }.map { (app, perms) ->
        val extras = perms.mapNotNull { perm ->
            Necessity.note(app.packageName, app.label, app.isSystem, app.appCategory, perm.name, perm.group)?.let { perm.label to it }
        }
        Triple(app, perms, extras)
    }.filter { !onlyExtra || it.third.isNotEmpty() }
        .sortedByDescending { it.third.size }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Muted("按分组查看。卡片里只列出当前这一组已授予的权限。标成可能非必要的，是对照应用类型后觉得用不上的，不是风险分。")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { name ->
                    val count = granted.count { pair -> pair.second.any { it.group == name } }
                    FilterChip(selected = group == name, onClick = { group = name }, label = { Text("$name $count") })
                }
            }
            FilterChip(selected = onlyExtra, onClick = { onlyExtra = !onlyExtra }, label = { Text("只看可能非必要") })
            if (group.isNotBlank()) {
                val extraCount = rows.count { it.third.isNotEmpty() }
                Text(
                    "$group · ${rows.size} 个应用" + if (extraCount > 0) " · 可能非必要 $extraCount" else "",
                    fontWeight = FontWeight.SemiBold,
                    color = if (extraCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (rows.isEmpty()) item { Text("这一组里没有已授予的敏感权限。") }
        items(rows, key = { it.first.packageName + group }) { (app, perms, extras) ->
            Surface(
                onClick = { onOpen(app.packageName) },
                shape = RoundedCornerShape(16.dp),
                color = if (extras.isEmpty()) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppIcon(app.packageName, Modifier.size(40.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val extraLabels = extras.map { it.first }.distinct()
                            val rest = perms.map { it.label }.distinct().filter { it !in extraLabels }
                            if (extraLabels.isNotEmpty()) {
                                Text("可能非必要", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                Text(extraLabels.joinToString(" · "), color = MaterialTheme.colorScheme.error)
                            }
                            if (rest.isNotEmpty()) Muted(rest.joinToString(" · "))
                        }
                    }
                    if (extras.isNotEmpty()) {
                        Text(extras.map { it.second }.distinct().first(), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { Intents.openAppPermissions(context, app.packageName) }) { Text("系统权限") }
                }
            }
        }
    }
}

@Composable
private fun CacheBoard(state: Snapshot, apps: List<AppRow>, onTrimCache: () -> Unit) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    val rows = apps.filter { (it.cacheBytes ?: 0L) > 0L }.sortedByDescending { it.cacheBytes }
    val total = rows.sumOf { it.cacheBytes ?: 0L }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(if (rows.isEmpty()) "没有读到缓存" else "可见缓存 ${formatBytes(total)}", fontWeight = FontWeight.SemiBold)
            Muted("缓存含在用户数据里，清掉通常不影响账号。本应用不能直接清其他应用的缓存，打开系统应用信息后由你确认。未授予使用情况访问时，这里不会编缓存数字。")
            if (state.shizuku == ShizukuKind.CONNECTED) {
                TextButton(onClick = { confirm = true }) { Text("修剪全部应用缓存") }
                Muted("已连接 Shizuku。只请系统修剪缓存，不删除账号和文件。")
            }
        }
        items(rows, key = { it.packageName }) { app ->
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppIcon(app.packageName, Modifier.size(40.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Muted("用户数据 ${formatBytes(app.userDataBytes ?: 0L)}")
                        }
                        Text(formatBytes(app.cacheBytes ?: 0L), fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { Intents.safeStart(context, Intents.appDetails(app.packageName), "没能打开系统应用信息。") }) {
                        Text("在系统里清理")
                    }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("修剪全部应用缓存") },
            text = { Text("请系统尽量清掉各应用缓存。不删除照片、文档和账号数据。实际腾出多少，要再扫描才知道。") },
            confirmButton = { TextButton(onClick = { confirm = false; onTrimCache() }) { Text("修剪") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun MutedText(text: String) {
    Text(text, modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}
