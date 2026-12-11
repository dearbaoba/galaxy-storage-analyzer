package com.dearbaoba.phonestorageanalyzer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dearbaoba.phonestorageanalyzer.AppRow
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.Necessity
import com.dearbaoba.phonestorageanalyzer.PermRow
import com.dearbaoba.phonestorageanalyzer.RuntimePerms
import com.dearbaoba.phonestorageanalyzer.ShizukuKind
import com.dearbaoba.phonestorageanalyzer.Snapshot

private val groupOrder = listOf(
    "位置", "相机", "麦克风", "通讯录", "电话与通话记录", "短信", "媒体与文件",
    "通知", "附近设备", "本地网络", "日历", "账号", "身体传感器", "身体活动",
)

private data class PermHit(
    val app: AppRow,
    val granted: List<PermRow>,
    val missing: List<PermRow>,
    val extraLabels: List<String>,
    val reason: String?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermsScreen(state: Snapshot, vm: AppViewModel, onOpen: (String) -> Unit) {
    val self = LocalContext.current.packageName
    val connected = state.shizuku == ShizukuKind.CONNECTED
    val groups = remember(state.apps) {
        state.apps.flatMap { it.permissions.map { perm -> perm.group } }
            .distinct()
            .sortedWith(compareBy({ name -> groupOrder.indexOf(name).let { if (it < 0) 100 else it } }, { it }))
    }
    var group by remember(groups.joinToString()) { mutableStateOf(groups.firstOrNull().orEmpty()) }
    var mode by remember { mutableStateOf("granted") }
    var query by remember { mutableStateOf("") }
    var selected by remember(group, mode) { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val hits = remember(state.apps, group) {
        state.apps.mapNotNull { app -> hitOf(app, group) }
    }
    val grantedCount = hits.count { it.granted.isNotEmpty() }
    val extraCount = hits.count { it.extraLabels.isNotEmpty() }
    val q = query.trim()
    val rows = hits.filter { hit ->
        val visible = when (mode) {
            "extra" -> hit.extraLabels.isNotEmpty()
            "missing" -> hit.missing.isNotEmpty()
            else -> hit.granted.isNotEmpty()
        }
        visible && (q.isEmpty() || hit.app.label.contains(q, true) || hit.app.packageName.contains(q, true))
    }.sortedWith(compareByDescending<PermHit> { it.extraLabels.size }.thenBy { it.app.isSystem }.thenBy { it.app.label.lowercase() })
    val selectedHits = rows.filter { it.app.packageName in selected }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("权限") })
        if (!state.scanned) {
            Muted("先在总览里扫描。这里不会编一份权限清单。")
            return
        }
        if (groups.isEmpty()) {
            Muted("这次扫描没有读到敏感权限。")
            return
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { name ->
                    val count = state.apps.count { app -> app.permissions.any { it.group == name && it.granted } }
                    FilterChip(selected = group == name, onClick = { group = name }, label = { Text(if (count > 0) "$name $count" else name) })
                }
            }
            Text(group, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            Muted("已授予 $grantedCount 个应用" + if (extraCount > 0) " · 可能非必要 $extraCount" else "")
            Muted(
                if (connected) "收回和授予通过 Shizuku 修改这一组的运行时权限。改不了的不会当成已改。"
                else "未连接 Shizuku，现在只能查看。到「我的」连接后才能批量改。",
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                label = { Text("搜索应用") },
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == "granted", onClick = { mode = "granted" }, label = { Text("已授予") })
                FilterChip(selected = mode == "extra", onClick = { mode = "extra" }, label = { Text("可能非必要") })
                FilterChip(selected = mode == "missing", onClick = { mode = "missing" }, label = { Text("未授予") })
            }
        }
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 20.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (rows.isEmpty()) {
                item { Muted(if (mode == "missing") "这一组没有已声明但未授予、并且能改的权限。" else "这一组没有符合条件的应用。") }
            }
            items(rows, key = { it.app.packageName + group + mode }) { hit ->
                val checked = hit.app.packageName in selected
                Surface(
                    onClick = { onOpen(hit.app.packageName) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { on ->
                                selected = if (on) selected + hit.app.packageName else selected - hit.app.packageName
                            },
                        )
                        AppIcon(hit.app.packageName, Modifier.size(40.dp))
                        Column(Modifier.weight(1f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    hit.app.label,
                                    modifier = Modifier.weight(1f, fill = false),
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (hit.extraLabels.isNotEmpty() && mode != "missing") {
                                    Text("可能非必要", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            val labels = if (mode == "missing") hit.missing else hit.granted
                            Text(
                                labels.map { it.label }.distinct().joinToString(" · "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (mode != "missing" && hit.reason != null) {
                                Text(
                                    hit.reason,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
        Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        selected = if (selectedHits.size == rows.size && rows.isNotEmpty()) emptySet() else rows.map { it.app.packageName }.toSet()
                    },
                    enabled = rows.isNotEmpty() && !state.permBusy,
                ) { Text(if (rows.isNotEmpty() && selectedHits.size == rows.size) "取消" else "全选") }
                Text(
                    if (state.permBusy) "正在修改" else "已选 ${selectedHits.size}",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(
                    onClick = { confirm = "grant" },
                    enabled = connected && selectedHits.isNotEmpty() && !state.permBusy,
                ) { Text("授予") }
                Button(
                    onClick = { confirm = "revoke" },
                    enabled = connected && selectedHits.isNotEmpty() && !state.permBusy,
                ) { Text("收回") }
            }
        }
    }
    val pending = confirm
    if (pending != null) {
        val targets = targetsOf(selectedHits, pending, self)
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (pending == "revoke") "收回「$group」" else "授予「$group」") },
            text = {
                Text(
                    if (targets.isEmpty()) {
                        "所选应用在这一组里没有能改的运行时权限。系统权限和签名权限不会在这里改。"
                    } else {
                        "通过 Shizuku ${if (pending == "revoke") "收回" else "授予"} ${selectedHits.size} 个应用的 ${targets.size} 项运行时权限。改不了的会跳过。重新打开那些应用后才会生效。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = null
                        if (targets.isNotEmpty()) {
                            selected = emptySet()
                            vm.runtimePermBatch(pending, targets)
                        }
                    },
                    enabled = targets.isNotEmpty(),
                ) { Text(if (pending == "revoke") "收回" else "授予") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
}

private fun hitOf(app: AppRow, group: String): PermHit? {
    val inGroup = app.permissions.filter { it.group == group }
    if (inGroup.isEmpty()) return null
    val granted = inGroup.filter { it.granted }
    val missing = inGroup.filter { !it.granted && it.name in RuntimePerms.NAMES }
    val extras = granted.mapNotNull { perm ->
        Necessity.note(app.packageName, app.label, app.isSystem, app.appCategory, perm.name, perm.group)?.let { perm.label to it }
    }
    return PermHit(app, granted, missing, extras.map { it.first }.distinct(), extras.firstOrNull()?.second)
}

private fun targetsOf(hits: List<PermHit>, action: String, self: String): List<Pair<String, String>> {
    return hits.filter { it.app.packageName != self }.flatMap { hit ->
        val perms = if (action == "revoke") hit.granted else hit.missing
        perms.filter { it.name in RuntimePerms.NAMES }.map { hit.app.packageName to it.name }
    }.distinct()
}
