package com.dearbaoba.phonestorageanalyzer.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.NasEntry
import com.dearbaoba.phonestorageanalyzer.NasUi
import com.dearbaoba.phonestorageanalyzer.formatBytes
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NasScreen(vm: AppViewModel) {
    val state by vm.nasUi.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var manualShare by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var folderName by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<NasEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<NasEntry?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.uploadNas(uris)
    }
    LaunchedEffect(Unit) { vm.discoverNas() }
    LaunchedEffect(state.openPath) {
        val path = state.openPath ?: return@LaunchedEffect
        val file = File(path)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.nas", file)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, guessMime(file.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(Intent.createChooser(intent, "打开"))
        } catch (_: Throwable) {
        }
        vm.consumeNasOpen()
    }
    folderName?.let { current ->
        NameDialog("新建文件夹", current, { folderName = it }, { folderName = null }) {
            folderName = null
            vm.mkdirNas(it)
        }
    }
    renameTarget?.let { entry ->
        NameDialog("改名", renameText, { renameText = it }, { renameTarget = null }) {
            renameTarget = null
            vm.renameNas(entry, it)
        }
    }
    deleteTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除「${entry.name}」？") },
            text = { Text(if (entry.directory) "会删掉这个文件夹里面的内容。NAS 上通常没有回收站。" else "这个文件会从 NAS 删掉。") },
            confirmButton = { TextButton(onClick = { deleteTarget = null; vm.deleteNas(entry) }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("NAS") })
        if (state.scanning || state.connecting || state.listing || state.opening || state.analyzing || state.transfer != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 20.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Muted("自动查找本网段的 SMB2/SMB3。这是应用里的连接，不会变成系统磁盘，也不会算进手机容量。")
                state.note?.let { Muted(it) }
                state.transfer?.let { Muted(it) }
            }
            if (state.connectedHost == null) {
                if (state.hosts.isNotEmpty()) {
                    item { Text("发现的设备", fontWeight = FontWeight.SemiBold) }
                    items(state.hosts, key = { it.host + it.name }) { item ->
                        Surface(onClick = { host = item.host }, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(item.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Muted(item.host)
                            }
                        }
                    }
                }
                item {
                    OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("地址") })
                    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("用户名，空着表示来宾") })
                    OutlinedTextField(
                        password,
                        { password = it },
                        Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    OutlinedTextField(domain, { domain = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("域，可空") })
                    Button(
                        onClick = { vm.connectNas(host, user, password, domain, save = true) },
                        enabled = host.isNotBlank() && !state.connecting,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) { Text("连接并记住") }
                }
            } else {
                item {
                    Text(state.connectedHost ?: "", fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { vm.disconnectNas() }) { Text("断开") }
                }
                if (state.share == null) {
                    item {
                        OutlinedTextField(manualShare, { manualShare = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("共享名，可手填") })
                        TextButton(onClick = { vm.openNasShare(manualShare) }, enabled = manualShare.isNotBlank()) { Text("打开这个共享") }
                    }
                    items(state.shares, key = { it }) { share ->
                        Surface(onClick = { vm.openNasShare(share) }, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(share, Modifier.padding(16.dp), fontWeight = FontWeight.Medium)
                        }
                    }
                } else {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(state.page == "browse", { vm.setNasPage("browse") }, { Text("浏览") })
                            FilterChip(state.page == "analyze", { vm.setNasPage("analyze") }, { Text("占用") })
                            FilterChip(state.page == "search", { vm.setNasPage("search") }, { Text("搜索") })
                        }
                    }
                    when (state.page) {
                        "analyze" -> analyzePage(state, vm)
                        "search" -> searchPage(state, query, { query = it }, vm)
                        else -> browsePage(state, vm, { picker.launch(arrayOf("*/*")) }, { folderName = "" }, { entry ->
                            renameTarget = entry
                            renameText = entry.name
                        }, { deleteTarget = it })
                    }
                }
            }
        }
    }
}

private fun LazyListScope.browsePage(
    state: NasUi,
    vm: AppViewModel,
    onUpload: () -> Unit,
    onMkdir: () -> Unit,
    onRename: (NasEntry) -> Unit,
    onDelete: (NasEntry) -> Unit,
) {
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.upNas() }) { Text(if (state.path.isEmpty()) "共享列表" else "上一级") }
            Text(
                buildString {
                    append(state.share)
                    if (state.path.isNotEmpty()) append(" / ").append(state.path.replace('\\', '/'))
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Row {
            TextButton(onClick = onUpload) { Text("上传") }
            TextButton(onClick = onMkdir) { Text("新建文件夹") }
            if (state.analyzing || state.transfer != null) TextButton(onClick = { vm.cancelNasWork() }) { Text("取消") }
        }
    }
    if (!state.listing && state.entries.isEmpty()) {
        item { Muted("这个目录是空的，或者没有列出来。") }
    }
    items(state.entries, key = { it.path }) { entry ->
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Muted(if (entry.directory) "文件夹" else formatBytes(entry.size))
                Row {
                    if (entry.directory) {
                        TextButton(onClick = { vm.openNasDir(entry) }) { Text("打开") }
                    } else {
                        TextButton(onClick = { vm.openNasFile(entry) }) { Text("打开") }
                        TextButton(onClick = { vm.downloadNas(entry) }) { Text("下载") }
                    }
                    TextButton(onClick = { onRename(entry) }) { Text("改名") }
                    TextButton(onClick = { onDelete(entry) }) { Text("删除") }
                }
            }
        }
    }
}

private fun LazyListScope.analyzePage(state: NasUi, vm: AppViewModel) {
    item {
        Button(onClick = { vm.analyzeNas() }, enabled = !state.analyzing, modifier = Modifier.fillMaxWidth()) { Text("统计这个共享") }
        if (state.analyzing) TextButton(onClick = { vm.cancelNasWork() }) { Text("取消") }
        val report = state.report
        if (report == null) {
            Muted("会列出一级目录占用、最大的文件，以及可能重复的文件。共享很大时不会一次看完。")
        } else {
            Text("共 ${report.files} 个文件，${formatBytes(report.bytes)}", fontWeight = FontWeight.SemiBold)
            if (report.capped) Muted("没看完。下面不是全部。")
            Muted("内容相同只校验了不超过 32MB、最多 40 个同大小文件。没校验的只表示同名同大小。")
        }
    }
    val report = state.report ?: return
    if (report.folders.isNotEmpty()) {
        item { Text("一级目录", fontWeight = FontWeight.SemiBold) }
        items(report.folders, key = { "dir-${it.name}" }) { folder ->
            Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(folder.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatBytes(folder.bytes))
                }
            }
        }
    }
    if (report.large.isNotEmpty()) {
        item { Text("最大的文件", fontWeight = FontWeight.SemiBold) }
        items(report.large, key = { "big-${it.path}" }) { file ->
            Surface(onClick = { vm.downloadNas(file) }, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Muted("${formatBytes(file.size)} · ${file.path}")
                }
            }
        }
    }
    if (report.dupes.isNotEmpty()) {
        item { Text("可能重复", fontWeight = FontWeight.SemiBold) }
        items(report.dupes.size) { index ->
            val dupe = report.dupes[index]
            Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(if (dupe.verified) "内容相同 ${formatBytes(dupe.bytes)}" else "同名同大小 ${formatBytes(dupe.bytes)}", fontWeight = FontWeight.Medium)
                    dupe.paths.forEach { Muted(it) }
                }
            }
        }
    }
}

private fun LazyListScope.searchPage(state: NasUi, query: String, onQuery: (String) -> Unit, vm: AppViewModel) {
    item {
        val ready = state.report != null
        if (!ready) {
            Muted("先统计这个共享，再用文件名搜索。不会每次重新把网盘走一遍。")
            Button(onClick = { vm.analyzeNas() }, enabled = !state.analyzing, modifier = Modifier.fillMaxWidth()) { Text("统计后搜索") }
        } else {
            OutlinedTextField(query, onQuery, Modifier.fillMaxWidth(), singleLine = true, label = { Text("文件名") })
        }
    }
    val report = state.report ?: return
    val needle = query.trim()
    if (needle.isEmpty()) return
    val hits = report.names.filter { it.name.contains(needle, ignoreCase = true) }.take(100)
    item { Muted(if (hits.isEmpty()) "没有同名文件。" else "显示 ${hits.size} 条。点一下下载。") }
    items(hits, key = { "hit-${it.path}" }) { file ->
        Surface(onClick = { vm.downloadNas(file) }, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Muted("${formatBytes(file.size)} · ${file.path}")
            }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    value: String,
    onChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value, onChange, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onConfirm(value.trim()) }, enabled = value.isNotBlank()) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun NasRow(entry: NasEntry, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Muted(if (entry.directory) "文件夹" else formatBytes(entry.size))
            }
        }
    }
}

private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "mp4" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "mp3" -> "audio/mpeg"
    "pdf" -> "application/pdf"
    "txt", "log", "md" -> "text/plain"
    "apk" -> "application/vnd.android.package-archive"
    else -> "*/*"
}
