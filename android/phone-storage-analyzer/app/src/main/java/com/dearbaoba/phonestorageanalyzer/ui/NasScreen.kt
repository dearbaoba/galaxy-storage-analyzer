package com.dearbaoba.phonestorageanalyzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.NasDir
import com.dearbaoba.phonestorageanalyzer.NasUi
import com.dearbaoba.phonestorageanalyzer.formatBytes

fun LazyListScope.nasPage(
    state: NasUi,
    vm: AppViewModel,
    host: String,
    onHost: (String) -> Unit,
    user: String,
    onUser: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    domain: String,
    onDomain: (String) -> Unit,
    manualShare: String,
    onManualShare: (String) -> Unit,
) {
    item {
        Muted("只读查看 NAS 占用。不会上传、下载、改名或删除。")
        state.note?.let { Muted(it) }
        if (state.scanning || state.connecting || state.analyzing) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
    if (state.connectedHost == null) {
        if (state.hosts.isNotEmpty()) {
            item { Text("发现的设备", fontWeight = FontWeight.SemiBold) }
            items(state.hosts, key = { "host-${it.host}-${it.name}" }) { item ->
                Surface(onClick = { onHost(item.host) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(item.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Muted(item.host)
                    }
                }
            }
        }
        item {
            OutlinedTextField(host, onHost, Modifier.fillMaxWidth(), singleLine = true, label = { Text("地址") })
            OutlinedTextField(user, onUser, Modifier.fillMaxWidth(), singleLine = true, label = { Text("用户名，空着表示来宾") })
            OutlinedTextField(
                password,
                onPassword,
                Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("密码") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            OutlinedTextField(domain, onDomain, Modifier.fillMaxWidth(), singleLine = true, label = { Text("域，可空") })
            Button(
                onClick = { vm.connectNas(host, user, password, domain, save = true) },
                enabled = host.isNotBlank() && !state.connecting,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("连接并统计") }
        }
        return
    }
    item {
        Text(state.connectedHost, fontWeight = FontWeight.SemiBold)
        val overview = state.overview
        if (overview != null) {
            Text(formatBytes(overview.bytes), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Muted("${overview.files} 个文件")
        }
        Row {
            TextButton(onClick = { vm.scanNasShares() }, enabled = !state.analyzing && state.shares.isNotEmpty()) {
                Text(if (state.overview == null) "开始统计" else "重新扫描")
            }
            if (state.analyzing) TextButton(onClick = { vm.cancelNasWork() }) { Text("停止") }
            TextButton(onClick = { vm.disconnectNas() }) { Text("断开") }
        }
    }
    val overview = state.overview
    if (state.shares.isEmpty()) {
        item {
            OutlinedTextField(manualShare, onManualShare, Modifier.fillMaxWidth(), singleLine = true, label = { Text("共享名") })
            TextButton(onClick = { vm.addNasShare(manualShare) }, enabled = manualShare.isNotBlank()) { Text("加上并统计") }
        }
        return
    }
    if (overview == null) {
        item { Muted(if (state.analyzing) "正在看各个共享，大小会陆续出现。" else "连接后会自动统计。也可以手动开始。") }
        return
    }
    val focus = state.focusShare
    if (focus == null) {
        if (overview.categories.isNotEmpty()) {
            item { Text("分类", fontWeight = FontWeight.SemiBold) }
            items(overview.categories, key = { "cat-${it.id}" }) { cat ->
                NasBar(
                    label = cat.label,
                    note = "${cat.count} 个",
                    bytes = cat.bytes,
                    total = overview.bytes,
                    color = categoryColor(if (cat.id == "archive") "downs" else if (cat.id == "apk") "apps" else cat.id),
                    onClick = null,
                )
            }
        }
        item { Text("共享和目录", fontWeight = FontWeight.SemiBold) }
        val roots = state.shares.map { name ->
            overview.dirs.find { it.share == name && it.path.isEmpty() } ?: NasDir(name, "", name, 0)
        }.sortedByDescending { it.bytes }
        items(roots, key = { "share-${it.share}" }) { dir ->
            val skipped = dir.share in overview.skipped
            NasBar(
                label = dir.name,
                note = if (skipped) "这个共享没读完" else "点进去看下一级",
                bytes = dir.bytes,
                total = overview.bytes.coerceAtLeast(1),
                color = MaterialTheme.colorScheme.tertiary,
                onClick = if (skipped) null else ({ vm.openNasLevel(dir.share, "") }),
            )
        }
    } else {
        val here = overview.dirs.find { it.share == focus && it.path == state.focusPath }
        val total = (here?.bytes ?: 0L).coerceAtLeast(1)
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { vm.upNasLevel() }) { Text(if (state.focusPath.isEmpty()) "全部共享" else "上一级") }
                Text(
                    if (state.focusPath.isEmpty()) focus else "$focus / ${state.focusPath}",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(formatBytes(here?.bytes ?: 0L), fontWeight = FontWeight.SemiBold)
        }
        val children = overview.dirs
            .filter { it.share == focus && it.path.isNotEmpty() && parentPath(it.path) == state.focusPath }
            .sortedByDescending { it.bytes }
        val filesHere = overview.listed
            .filter { it.share == focus && it.dir == state.focusPath }
            .sortedByDescending { it.bytes }
        if (children.isEmpty() && filesHere.isEmpty()) {
            item { Muted("这一层是空的。") }
        }
        items(children, key = { "dir-${it.share}-${it.path}" }) { dir ->
            NasBar(
                label = dir.name,
                note = "目录",
                bytes = dir.bytes,
                total = total,
                color = MaterialTheme.colorScheme.tertiary,
                onClick = { vm.openNasLevel(dir.share, dir.path) },
            )
        }
        if (filesHere.isNotEmpty()) {
            item { Text("文件", fontWeight = FontWeight.SemiBold) }
        }
        items(filesHere, key = { "file-${it.share}-${it.dir}-${it.name}" }) { file ->
            NasBar(
                label = file.name,
                note = "文件",
                bytes = file.bytes,
                total = total,
                color = MaterialTheme.colorScheme.primary,
                onClick = null,
            )
        }
    }
}

@Composable
private fun NasBar(
    label: String,
    note: String,
    bytes: Long,
    total: Long,
    color: androidx.compose.ui.graphics.Color,
    onClick: (() -> Unit)?,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).background(color, RoundedCornerShape(5.dp)))
                Column(Modifier.weight(1f)) {
                    Text(label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(formatBytes(bytes), fontWeight = FontWeight.Medium)
            }
            if (total > 0 && bytes > 0) {
                val share = (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(Modifier.fillMaxWidth(share).height(4.dp).background(color))
                }
            }
        }
    }
    if (onClick == null) {
        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(), content = body)
    } else {
        Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(), content = body)
    }
}

private fun parentPath(path: String) = if ('/' in path) path.substringBeforeLast('/') else ""
