package com.dearbaoba.phonestorageanalyzer.ui

import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.Access
import com.dearbaoba.phonestorageanalyzer.Copy
import com.dearbaoba.phonestorageanalyzer.FileItem
import com.dearbaoba.phonestorageanalyzer.Intents
import com.dearbaoba.phonestorageanalyzer.Level
import com.dearbaoba.phonestorageanalyzer.Snapshot
import com.dearbaoba.phonestorageanalyzer.Suggestion
import com.dearbaoba.phonestorageanalyzer.formatBytes

private val buckets = listOf(
    "advice" to "建议",
    "image" to "图片",
    "video" to "视频",
    "audio" to "音频",
    "download" to "下载",
    "document" to "文档",
    "large" to "大文件",
    "trash" to "回收站",
    "dup" to "重复",
    "apk" to "安装包",
    "shot" to "截图",
    "dir" to "目录",
    "saf" to "已授权目录",
)

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FilesScreen(state: Snapshot, vm: AppViewModel, initialBucket: String?) {
    val context = LocalContext.current
    var bucket by remember(initialBucket) { mutableStateOf(initialBucket ?: "advice") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmTrash by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmCache by remember { mutableStateOf(false) }
    var bySize by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var nasHost by remember { mutableStateOf("") }
    var nasUser by remember { mutableStateOf("") }
    var nasPassword by remember { mutableStateOf("") }
    var nasDomain by remember { mutableStateOf("") }
    var nasShare by remember { mutableStateOf("") }
    val nas by vm.nasUi.collectAsStateWithLifecycle()
    LaunchedEffect(bucket) {
        if (bucket == "nas") vm.discoverNas()
    }
    val present = state.files.map { it.uri }.toSet()
    if (selected.any { it !in present }) {
        selected = selected.filter { it in present }.toSet()
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("文件与清理") })
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 20.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "可清 ${formatBytes(state.safeSuggestBytes)} · 谨慎 ${formatBytes(state.cautionBytes)}",
                    fontWeight = FontWeight.SemiBold,
                )
                Muted(
                    when {
                        !state.scanned -> "还没有扫描结果。"
                        state.mesGranted -> "含所有文件访问。进不了其他应用私有目录。"
                        state.safCount > 0 -> "只含 ${state.safCount} 个已授权文件夹。"
                        else -> "文档和下载不完整，不会用 0 代替。"
                    },
                )
            }
            item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    buckets.forEach { (id, label) ->
                        val count = when (id) {
                            "advice" -> state.suggestions.size
                            "dir" -> state.folders.size
                            else -> filesFor(state, id).size
                        }
                        FilterChip(
                            selected = bucket == id,
                            onClick = { bucket = id; selected = emptySet() },
                            label = { Text(if (count > 0) "$label $count" else label) },
                        )
                        if (id == "advice") {
                            FilterChip(
                                selected = bucket == "nas",
                                onClick = { bucket = "nas"; selected = emptySet() },
                                label = { Text("NAS") },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    selectedContainerColor = MaterialTheme.colorScheme.tertiary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onTertiary,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = bucket == "nas",
                                    borderColor = MaterialTheme.colorScheme.tertiary,
                                    selectedBorderColor = MaterialTheme.colorScheme.tertiary,
                                ),
                            )
                        }
                    }
                }
            }
            if (bucket != "advice" && bucket != "dir" && bucket != "nas") {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("搜索文件名或路径") },
                    )
                }
            }
            if (!state.scanned && bucket != "saf" && bucket != "nas") {
                item { Muted("还没有扫描结果。") }
            }
            when (bucket) {
                "nas" -> nasPage(
                    state = nas,
                    vm = vm,
                    host = nasHost,
                    onHost = { nasHost = it },
                    user = nasUser,
                    onUser = { nasUser = it },
                    password = nasPassword,
                    onPassword = { nasPassword = it },
                    domain = nasDomain,
                    onDomain = { nasDomain = it },
                    manualShare = nasShare,
                    onManualShare = { nasShare = it },
                )
                "advice" -> {
                    items(state.suggestions, key = { it.id }) { item ->
                        SuggestionRow(
                            item = item,
                            onOpenSettings = {
                                if (item.packageName == context.packageName) confirmCache = true
                                else if (item.packageName != null) {
                                    Intents.safeStart(context, Intents.appDetails(item.packageName), "没能打开系统应用信息。")
                                }
                            },
                            onReview = { item.fileUri?.let { selected = setOf(it); bucket = fileBucket(state, it) } },
                        )
                    }
                }
                "dir" -> {
                    item { Muted("不含 Android/data 和 obb。标了上限的不是完整大小，也不要和图片视频加在一起。") }
                    if (state.folders.isEmpty()) {
                        item { Muted(if (state.scanned) "没有列出目录。" else "还没有扫描结果。") }
                    }
                    items(state.folders, key = { it.path }) { folder ->
                        SectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(folder.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                Text(if (folder.bytes == null) "—" else formatBytes(folder.bytes), fontWeight = FontWeight.Medium)
                            }
                            Muted(folder.path)
                            Muted(folder.note + (folder.files?.let { " · $it 个已计入文件" } ?: ""))
                        }
                    }
                }
                "saf" -> {
                    item { Muted("添加或撤销文件夹在「我的」。这里只列出已授权文件夹里读到的文件。") }
                    if (state.safUris.isEmpty()) {
                        item { Muted("还没有已授权文件夹。") }
                    }
                    val rows = if (state.safUris.isEmpty()) emptyList() else state.files.filter { it.bucket == "saf" }
                    if (state.safUris.isNotEmpty() && rows.isEmpty() && !state.running) {
                        item { Muted("文件夹已授权，但没有读到文件。系统拒绝列出时，这里不会编一份清单。") }
                    }
                    items(rows, key = { it.uri }) { file ->
                        FileRow(file, selected.contains(file.uri)) { checked ->
                            selected = if (checked) selected + file.uri else selected - file.uri
                        }
                    }
                }
                else -> {
                    if (bucket == "shot") {
                        val old = filesFor(state, "shot").filter { it.added > 0L && System.currentTimeMillis() - it.added >= 30L * 86_400_000L }
                        item {
                            OutlinedButton(
                                onClick = { selected = old.map { it.uri }.toSet() },
                                enabled = old.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (old.isEmpty()) "没有 30 天前的截图" else "全选 30 天前的截图 ${old.size}") }
                        }
                    }
                    if (bucket == "dup") {
                        item {
                            Muted("抽查可见文件的哈希，按组列出，不会自动删除。")
                            OutlinedButton(onClick = { vm.hashDuplicates() }, modifier = Modifier.fillMaxWidth()) {
                                Text("检查可能重复（耗电）")
                            }
                        }
                    }
                    if (bucket == "trash") {
                        val trash = state.files.filter { it.bucket == "trash" }
                        item {
                            Muted("三星相册的 Android/.Trash 只出现在这里。")
                            OutlinedButton(
                                onClick = { confirmEmpty = true },
                                enabled = trash.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("清空回收站") }
                        }
                    }
                    val rows = filesFor(state, bucket).let { list ->
                        val matched = if (query.isBlank()) list else list.filter {
                            it.name.contains(query, true) || it.relativePath.contains(query, true)
                        }
                        if (bySize) matched.sortedByDescending { it.bytes } else matched.sortedBy { it.name.lowercase() }
                    }
                    if (bucket != "dup" && bucket != "trash") {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${rows.size} 项 · ${formatBytes(rows.sumOf { it.bytes })}",
                                    modifier = Modifier.weight(1f),
                                    fontWeight = FontWeight.Medium,
                                )
                                TextButton(onClick = { bySize = !bySize }) { Text(if (bySize) "按名称" else "按大小") }
                                TextButton(onClick = {
                                    selected = if (selected.size == rows.size && rows.isNotEmpty()) emptySet() else rows.map { it.uri }.toSet()
                                }) { Text(if (selected.size == rows.size && rows.isNotEmpty()) "取消" else "全选") }
                            }
                        }
                    }
                    if (rows.isEmpty()) {
                        item { Muted(emptyCopy(state, bucket)) }
                    } else if (bucket == "dup") {
                        val groups = rows.groupBy { it.note.ifBlank { "未分组" } }
                        groups.forEach { (note, group) ->
                            item(key = "group-$note") {
                                Text(note, fontWeight = FontWeight.SemiBold)
                                Muted(formatBytes(group.sumOf { it.bytes }))
                            }
                            items(group, key = { it.uri }) { file ->
                                FileRow(file, selected.contains(file.uri)) { checked ->
                                    selected = if (checked) selected + file.uri else selected - file.uri
                                }
                            }
                        }
                    } else {
                        items(rows, key = { it.uri }) { file ->
                            FileRow(file, selected.contains(file.uri)) { checked ->
                                selected = if (checked) selected + file.uri else selected - file.uri
                            }
                        }
                    }
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp)) }
        }
        if (selected.isNotEmpty() && bucket != "advice") {
            val picked = state.files.filter { it.uri in selected }
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("已选 ${picked.size} 项 · ${formatBytes(picked.sumOf { it.bytes })}，尚未删除。", fontWeight = FontWeight.Medium)
                    if (state.mediaManage) Muted("已有媒体管理权限。确认后，系统可能不再逐个询问。")
                    if (bucket == "trash") {
                        OutlinedButton(
                            onClick = { vm.stageUntrash(selected.map { Uri.parse(it) }) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("移出回收站") }
                    }
                    if (bucket != "trash") {
                        OutlinedButton(onClick = { confirmTrash = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("移入回收站")
                        }
                    }
                    OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("永久删除")
                    }
                }
            }
        }
    }
    if (confirmTrash) {
        AlertDialog(
            onDismissRequest = { confirmTrash = false },
            title = { Text("移入回收站") },
            text = { Text("将请系统确认移入回收站。本应用不会自己删掉这些文件。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmTrash = false
                    vm.stageTrash(selected.map { Uri.parse(it) })
                }) { Text("交给系统") }
            },
            dismissButton = { TextButton(onClick = { confirmTrash = false }) { Text("取消") } },
        )
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("清空回收站") },
            text = { Text("将请系统确认永久删除回收站里的文件，包括三星相册的 Android/.Trash。取消则不会删除。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    vm.emptyTrash()
                }) { Text("交给系统") }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("取消") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("永久删除") },
            text = { Text("永久删除通常不能从回收站找回。下一步仍由系统再确认一次。取消则不会删除。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.stageDelete(selected.map { Uri.parse(it) })
                }) { Text("交给系统") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
    if (confirmCache) {
        AlertDialog(
            onDismissRequest = { confirmCache = false },
            title = { Text("清除本应用缓存") },
            text = { Text("只删除存储分析自己的缓存。") },
            confirmButton = {
                TextButton(onClick = { confirmCache = false; vm.clearOwnCache() }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { confirmCache = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun SuggestionRow(item: Suggestion, onOpenSettings: () -> Unit, onReview: () -> Unit) {
    SectionCard {
        LevelChip(item.level)
        Text(item.title, fontWeight = FontWeight.SemiBold)
        Muted(item.reason)
        item.bytes?.let { Text(formatBytes(it)) }
        when (item.level) {
            Level.FORBIDDEN -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                Text(Copy.CANNOT_CLEAN)
            }
            Level.SAFE -> if (item.packageName != null) {
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(if (item.fileUri == null) Copy.CLEAR_IN_SETTINGS else "去检查")
                }
            } else {
                OutlinedButton(onClick = onReview, modifier = Modifier.fillMaxWidth()) { Text("去检查") }
            }
            Level.CAUTION -> OutlinedButton(onClick = onReview, modifier = Modifier.fillMaxWidth()) { Text("去检查") }
        }
    }
}

@Composable
private fun FileRow(file: FileItem, checked: Boolean, onChecked: (Boolean) -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier
                .weight(1f)
                .toggleable(checked, role = Role.Checkbox) { onChecked(!checked) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            FileThumb(file)
            Column(Modifier.weight(1f)) {
                Text(file.name, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Muted("${formatBytes(file.bytes)}  ${file.relativePath}".let { if (it.length > 80) it.take(80) + "…" else it })
                if (file.note.isNotBlank()) Muted(file.note)
            }
        }
        TextButton(onClick = {
            Intents.safeStart(context, Intents.openFile(Uri.parse(file.uri), file.mime), "没有应用能打开这个文件。")
        }) { Text("打开") }
        if (file.name.endsWith(".apk", true) || file.mime == "application/vnd.android.package-archive") {
            TextButton(onClick = {
                if (!Access.installAllowed(context)) {
                    Intents.safeStart(context, Intents.unknownSources(context), "先允许安装未知应用。")
                } else {
                    Intents.safeStart(context, Intents.installApk(Uri.parse(file.uri)), "没有应用能安装这个安装包。")
                }
            }) { Text("安装") }
        }
        IconButton(onClick = {
            Intents.safeStart(context, Intents.shareFile(Uri.parse(file.uri), file.mime), "没有应用能分享这个文件。")
        }) { Icon(Icons.Outlined.Share, contentDescription = "分享") }
    }
}

@Composable
private fun FileThumb(file: FileItem) {
    val visual = file.mime.startsWith("image/") || file.mime.startsWith("video/") || file.bucket == "image" || file.bucket == "video"
    if (!visual) return
    val context = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, file.uri) {
        value = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.loadThumbnail(Uri.parse(file.uri), Size(192, 192), null).asImageBitmap()
            } catch (_: Throwable) {
                null
            }
        }
    }
    if (bmp != null) {
        Image(
            bmp!!,
            contentDescription = null,
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        androidx.compose.material3.Surface(
            modifier = Modifier.size(56.dp),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {}
    }
}

internal fun treeTitle(raw: String): String {
    return try {
        val id = android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(raw))
        val path = android.net.Uri.decode(id).substringAfter(':')
        path.ifBlank { if (id.startsWith("primary")) "内部存储" else id }
    } catch (_: Throwable) {
        "已授权文件夹"
    }
}

private fun filesFor(state: Snapshot, bucket: String): List<FileItem> {
    val raw = when (bucket) {
        "large" -> state.files.filter { it.bucket != "trash" && it.bytes >= 100L * 1024 * 1024 }
        "dup" -> state.files.filter { it.bucket != "trash" && it.note.isNotBlank() }
        "shot" -> state.files.filter {
            it.bucket != "trash" && (it.bucket == "shot" || it.relativePath.contains("Screenshot", true) || it.relativePath.contains("截图") || it.relativePath.contains("截屏"))
        }
        "apk" -> state.files.filter { it.bucket != "trash" && (it.bucket == "apk" || it.name.endsWith(".apk", true)) }
        else -> state.files.filter { it.bucket == bucket }
    }
    return raw.distinctBy { fileIdentity(it) }
}

private fun fileIdentity(item: FileItem): String {
    var path = item.relativePath.replace('\\', '/').trim().lowercase()
    val name = item.name.trim().lowercase()
    if (name.isNotEmpty() && path.endsWith("/$name")) path = path.removeSuffix("/$name")
    path = path.trim('/')
    return "${item.bucket == "trash"}|$name|${item.bytes}|$path"
}

private fun fileBucket(state: Snapshot, uri: String): String {
    return state.files.find { it.uri == uri }?.bucket ?: "large"
}

private fun emptyCopy(state: Snapshot, bucket: String): String {
    return when (bucket) {
        "image", "video" -> if (state.visual.name == "NONE") "图片和视频需授权后分析。这里不是 0 个文件的结论。" else "这个分类里没有读到项目。"
        "audio" -> if (!state.audioGranted) "音频需授权后分析。" else "没有读到音频。"
        "download", "document" -> if (!state.mesGranted && state.safCount == 0) "不完整。未授予所有文件访问，也没有选择文件夹。不会显示成 0。" else "这个范围里没有读到项目。"
        "dup" -> "还没有标出哈希相同的文件。点上面的检查之后，结果会出现在这里。"
        "trash" -> "没有读到回收站文件。三星相册的 Android/.Trash 会单独出现在这里。"
        "apk" -> "没有读到安装包。下载目录里的 apk 会出现在这里。"
        "shot" -> "没有读到截图。路径里带 Screenshot、截图或截屏的图片会出现在这里。"
        "dir" -> "没有目录结果。"
        "large" -> "没有超过 100 MB 的已列出文件。"
        else -> "没有项目。"
    }
}
