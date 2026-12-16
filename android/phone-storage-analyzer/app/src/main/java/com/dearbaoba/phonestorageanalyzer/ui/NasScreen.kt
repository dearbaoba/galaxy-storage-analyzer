package com.dearbaoba.phonestorageanalyzer.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.dearbaoba.phonestorageanalyzer.formatBytes
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NasScreen(vm: AppViewModel, onBack: () -> Unit) {
    val state by vm.nasUi.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var manualShare by remember { mutableStateOf("") }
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
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("局域网 NAS") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, contentDescription = "返回") }
            },
        )
        if (state.scanning || state.connecting || state.listing || state.opening) {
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { vm.upNas() }) { Text("上一级") }
                            Text(
                                buildString {
                                    append(state.share)
                                    if (state.path.isNotEmpty()) append(" / ").append(state.path.replace('\\', '/'))
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!state.listing && state.entries.isEmpty()) {
                        item { Muted("这个目录是空的，或者没有列出来。") }
                    }
                    items(state.entries, key = { it.path }) { entry ->
                        NasRow(entry) {
                            if (entry.directory) vm.openNasDir(entry) else vm.openNasFile(entry)
                        }
                    }
                }
            }
        }
    }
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
