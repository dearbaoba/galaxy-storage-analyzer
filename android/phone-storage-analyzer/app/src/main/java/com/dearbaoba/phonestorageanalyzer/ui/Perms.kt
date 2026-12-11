package com.dearbaoba.phonestorageanalyzer.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dearbaoba.phonestorageanalyzer.AppOpsClient
import com.dearbaoba.phonestorageanalyzer.AppRow
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.Necessity
import com.dearbaoba.phonestorageanalyzer.RuntimePerms
import com.dearbaoba.phonestorageanalyzer.ShizukuKind
import com.dearbaoba.phonestorageanalyzer.ShellUserService
import com.dearbaoba.phonestorageanalyzer.Snapshot

private val categoryOrder = listOf(
    "位置", "相机", "麦克风", "通讯录", "电话与通话记录", "短信", "媒体与文件",
    "通知", "附近设备", "剪贴板", "日历", "账号", "身体传感器", "身体活动", "系统项", "其他",
)

private val opModes = listOf(
    "allow" to "允许",
    "ignore" to "忽略",
    "deny" to "拒绝",
    "foreground" to "仅前台",
    "default" to "系统默认",
)

private data class Choice(
    val id: String,
    val kind: String,
    val key: String,
    val label: String,
    val group: String,
    val blurb: String,
)

private data class Listed(val app: AppRow?, val packageName: String, val detail: String, val extra: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermsScreen(state: Snapshot, vm: AppViewModel, onOpen: (String) -> Unit) {
    val self = LocalContext.current.packageName
    val connected = state.shizuku == ShizukuKind.CONNECTED
    val choices = remember(state.apps) { choicesOf(state.apps) }
    val categories = remember(choices) {
        choices.map { it.group }.distinct().sortedWith(compareBy({ name -> categoryOrder.indexOf(name).let { if (it < 0) 100 else it } }, { it }))
    }
    var category by remember(categories.joinToString()) { mutableStateOf(categories.firstOrNull().orEmpty()) }
    var picked by remember(categories.joinToString()) {
        mutableStateOf(choices.firstOrNull { it.group == categories.firstOrNull().orEmpty() }?.id)
    }
    var bucket by remember(picked) { mutableStateOf<String?>(null) }
    var selected by remember(picked, bucket) { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val choice = choices.find { it.id == picked }
    val visibleChoices = choices.filter { it.group == category }
    LaunchedEffect(choice?.id, connected) {
        if (choice?.kind == "op") vm.loadOpModes(choice.key)
    }
    val rows = rowsOf(state, choice, self)
    val buckets = if (choice?.kind == "op") {
        opModes
    } else {
        val base = listOf("granted" to "已授予", "extra" to "可能非必要", "missing" to "未授予")
        if (rows.any { it.bucket == "blocked" }) base + ("blocked" to "已限制") else base
    }
    val counts = buckets.associate { (id, _) -> id to rows.count { it.bucket == id } }
    val active = bucket?.takeIf { it in counts } ?: buckets.firstOrNull { (counts[it.first] ?: 0) > 0 }?.first ?: buckets.first().first
    val shown = rows.filter { it.bucket == active }
    val pickedPkgs = shown.map { it.row.packageName }.filter { it in selected }.toSet()
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("权限") })
        if (!state.scanned) {
            Text(
                "先在总览里扫描。这里不会编一份权限清单。",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).padding(horizontal = 20.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        categories.forEach { name ->
                            FilterChip(
                                selected = category == name,
                                onClick = {
                                    category = name
                                    picked = choices.firstOrNull { it.group == name }?.id
                                },
                                label = { Text(name, maxLines = 1) },
                            )
                        }
                    }
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        visibleChoices.forEach { item ->
                            FilterChip(
                                selected = picked == item.id,
                                onClick = { picked = item.id },
                                label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 148.dp)) },
                            )
                        }
                    }
                }
                if (choice == null) {
                    item {
                        Text(
                            "这个分类里没有可列出的权限。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    item {
                        Text(choice.label, fontWeight = FontWeight.SemiBold)
                        Text(choice.blurb, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val loadingOp = choice.kind == "op" && state.opQuery?.let { it.op == choice.key && it.loading } == true
                            buckets.forEach { (id, label) ->
                                FilterChip(
                                    selected = active == id,
                                    onClick = { bucket = id },
                                    label = { Text(if (loadingOp) label else "$label ${counts[id] ?: 0}") },
                                )
                            }
                        }
                        if (choice.kind == "op" && !connected) Muted("未连接 Shizuku。到「我的」连接后才能读取和批量修改这一项。")
                        else if (choice.kind == "op") Muted("和详情同一套：只看这个应用自己的模式，不看 UID 上的另一套。")
                        state.opQuery?.takeIf { choice.kind == "op" && it.op == choice.key }?.note?.let { Muted(it) }
                    }
                    if (choice.kind == "op" && state.opQuery?.op == choice.key && state.opQuery.loading) {
                        item {
                            Text(
                                "正在读取。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        val failedOp = choice.kind == "op" && state.opQuery?.op == choice.key && state.opQuery.failed
                        if (!failedOp && shown.isEmpty()) item { Muted(if (choice.kind == "op") "这一分类里没有单独记录的应用。" else "这一分类里没有应用。") }
                        items(shown, key = { it.row.packageName + active + choice.id }) { item ->
                            val on = item.row.packageName in selected
                            Surface(
                                onClick = { item.row.app?.let { onOpen(it.packageName) } },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = on,
                                        onCheckedChange = { checked ->
                                            selected = if (checked) selected + item.row.packageName else selected - item.row.packageName
                                        },
                                    )
                                    AppIcon(item.row.packageName, Modifier.size(40.dp))
                                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                item.row.app?.label ?: item.row.packageName,
                                                modifier = Modifier.weight(1f, fill = false),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            if (item.row.extra != null && active != "missing") {
                                                Text("可能非必要", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                        Text(item.row.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                        if (active != "missing") {
                                            item.row.extra?.let {
                                                Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (choice != null && !(choice.kind == "op" && state.opQuery?.op == choice.key && state.opQuery.loading)) {
                Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    selected = if (pickedPkgs.size == shown.size && shown.isNotEmpty()) emptySet() else shown.map { it.row.packageName }.toSet()
                                },
                                enabled = shown.isNotEmpty() && !state.permBusy,
                            ) { Text(if (shown.isNotEmpty() && pickedPkgs.size == shown.size) "取消" else "全选") }
                            Text(if (state.permBusy) "正在修改" else "已选 ${pickedPkgs.size}", modifier = Modifier.weight(1f))
                            if (choice.kind == "rt") {
                                TextButton(
                                    onClick = { confirm = "grant" },
                                    enabled = connected && (active == "missing" || active == "blocked") && pickedPkgs.isNotEmpty() && !state.permBusy,
                                ) { Text("授予") }
                                Button(
                                    onClick = { confirm = "revoke" },
                                    enabled = connected && active != "missing" && pickedPkgs.isNotEmpty() && !state.permBusy,
                                ) { Text("收回") }
                            } else {
                                Button(
                                    onClick = { confirm = "mode" },
                                    enabled = connected && pickedPkgs.isNotEmpty() && !state.permBusy,
                                ) { Text("改为") }
                            }
                        }
                    }
                }
            }
    }
    val pending = confirm
    if (pending == "mode" && choice?.kind == "op") {
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("改为「${choice.label}」") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("把 ${pickedPkgs.size} 个应用改成下面一种。回读对不上的不会当成已改。")
                    opModes.filter { it.first != active }.forEach { (mode, label) ->
                        TextButton(onClick = {
                            confirm = null
                            selected = emptySet()
                            vm.appopsBatch(choice.key, pickedPkgs.toList(), mode)
                        }) { Text(label) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    } else if ((pending == "grant" || pending == "revoke") && choice?.kind == "rt") {
        val targets = pickedPkgs.filter { it != self }.map { it to choice.key }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (pending == "revoke") "收回${choice.label}" else "授予${choice.label}") },
            text = {
                Text(
                    if (choice.key in RuntimePerms.NAMES) {
                        if (pending == "revoke") "先尝试收回 ${targets.size} 个应用的运行时权限。三星若拒绝，就改为把对应 AppOps 设为忽略，回读一致才算改成。"
                        else "先尝试授予 ${targets.size} 个应用的运行时权限。系统拒绝时，改为把对应 AppOps 设为允许。"
                    } else "这一项不是能批量改的运行时权限。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    selected = emptySet()
                    vm.runtimePermBatch(pending, targets)
                }, enabled = targets.isNotEmpty() && choice.key in RuntimePerms.NAMES) { Text(if (pending == "revoke") "收回" else "授予") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
}

private data class RowItem(val bucket: String, val row: Listed)

private fun choicesOf(apps: List<AppRow>): List<Choice> {
    val runtime = apps.flatMap { it.permissions }
        .filter { it.sensitive || it.name in RuntimePerms.NAMES }
        .distinctBy { it.name }
        .map { perm ->
            Choice(
                "rt:${perm.name}",
                "rt",
                perm.name,
                RuntimePerms.short(perm.name, perm.label),
                perm.group,
                perm.description,
            )
        }
    val labels = runtime.map { it.label }.toSet()
    val ops = AppOpsClient.catalog().map { op ->
        val described = AppOpsClient.describe(op)
        val label = if (described.first in labels) "${described.first} · 系统项" else described.first
        Choice("op:$op", "op", op, label, AppOpsClient.opGroup(op), described.second)
    }
    return runtime + ops
}

private fun rowsOf(state: Snapshot, choice: Choice?, self: String): List<RowItem> {
    if (choice == null) return emptyList()
    if (choice.kind == "rt") {
        return state.apps.mapNotNull { app ->
            if (app.packageName == self) return@mapNotNull null
            val perm = app.permissions.find { it.name == choice.key } ?: return@mapNotNull null
            val extra = if (perm.granted) Necessity.note(app.packageName, app.label, app.isSystem, app.appCategory, perm.name, perm.group) else null
            val blocked = perm.granted && "${app.packageName}|${perm.name}" in state.opBlocks
            val label = RuntimePerms.short(perm.name, perm.label)
            if (blocked) {
                return@mapNotNull listOf(RowItem("blocked", Listed(app, app.packageName, "AppOps 已忽略", extra)))
            }
            val bucket = when {
                extra != null -> "extra"
                perm.granted -> "granted"
                perm.name in RuntimePerms.NAMES -> "missing"
                else -> return@mapNotNull null
            }
            val also = if (bucket == "extra") "granted" else null
            listOf(RowItem(bucket, Listed(app, app.packageName, label, extra))) +
                (also?.let { listOf(RowItem(it, Listed(app, app.packageName, label, extra))) } ?: emptyList())
        }.flatten()
    }
    val query = state.opQuery?.takeIf { it.op == choice.key && !it.loading && !it.failed } ?: return emptyList()
    val apps = state.apps.associateBy { it.packageName }
    return query.packages.mapNotNull { item ->
        if (item.packageName == self || item.mode !in ShellUserService.MODES) return@mapNotNull null
        val app = apps[item.packageName]
        val extra = app?.let { Necessity.note(it.packageName, it.label, it.isSystem, it.appCategory, choice.key, choice.group) }
        RowItem(item.mode, Listed(app, item.packageName, AppOpsClient.modeLabel(item.mode), extra))
    }
}
