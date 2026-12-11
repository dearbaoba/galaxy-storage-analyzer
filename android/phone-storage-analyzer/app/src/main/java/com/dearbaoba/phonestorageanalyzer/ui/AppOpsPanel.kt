package com.dearbaoba.phonestorageanalyzer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dearbaoba.phonestorageanalyzer.AppRow
import com.dearbaoba.phonestorageanalyzer.Necessity
import com.dearbaoba.phonestorageanalyzer.Tone
import com.dearbaoba.phonestorageanalyzer.AppOpRow
import com.dearbaoba.phonestorageanalyzer.AppOpsClient
import com.dearbaoba.phonestorageanalyzer.AppOpsUi
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.Copy
import com.dearbaoba.phonestorageanalyzer.ShizukuKind
import com.dearbaoba.phonestorageanalyzer.Snapshot

@Composable
fun AppOpsPanel(pkg: String, state: Snapshot, vm: AppViewModel) {
    if (state.shizuku != ShizukuKind.CONNECTED) return
    val ops = state.appOps?.takeIf { it.packageName == pkg }
    var query by rememberSaveable(pkg) { mutableStateOf("") }
    var boundary by rememberSaveable(pkg) { mutableStateOf(false) }
    var pending by rememberSaveable(pkg) { mutableStateOf<String?>(null) }
    SectionCard {
        Text("当前经 Shizuku 读取或修改 AppOps", fontWeight = FontWeight.SemiBold)
        val uid = ops?.shellUid ?: state.shellUid
        Muted(
            when (uid) {
                0 -> "当前身份是 root。仍不扫描 /data/user/0，也不把模式当成风险分。"
                null -> "正在确认 shell 身份。"
                else -> "当前身份是 shell（UID $uid）。AppOps 与运行时权限不是一层。"
            },
        )
    }
    SectionCard {
        Text("能力边界", fontWeight = FontWeight.SemiBold)
        Text("AppOps 与运行时权限不是一层，最近访问不是完整审计。")
        if (boundary) {
            Muted("允许不等于已经拿到运行时授权。有的项只能忽略，系统页仍可能显示已允许，这不是本机定论。失败时仍可去系统设置。")
        }
        TextButton(onClick = { boundary = !boundary }) { Text(if (boundary) "收起" else "展开") }
    }
    if (ops == null || ops.loading) {
        Muted("正在读取 AppOps。")
        return
    }
    if (ops.failed) {
        SectionCard {
            Text(Copy.NO_RECENT, fontWeight = FontWeight.SemiBold)
            Muted("这次没有读到可显示的模式，不会编一个当前值。")
        }
        return
    }
    ops.note?.let { note ->
        SectionCard {
            Text(note, fontWeight = FontWeight.SemiBold)
            if (note.contains("无法确认") || note.contains("未能恢复") || note.contains("当前回读")) {
                Muted("请用上面的「${Copy.CHANGE_PERM}」到系统里核对。")
            }
        }
    }
    if (ops.rows.isEmpty()) {
        SectionCard { Text("系统未返回可列出的 AppOps。") }
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("搜索显示名、op 或别名") },
        singleLine = true,
    )
    val shown = ops.rows.filter { AppOpsClient.matches(it, query) }
    val app = state.apps.find { it.packageName == pkg }
    if (query.isNotBlank() && shown.isEmpty()) {
        SectionCard {
            Text("未找到与「$query」相符的 AppOps", fontWeight = FontWeight.SemiBold)
            Muted("没有符合的项目。可改用显示名、完整 op 名或常见别名再试。")
        }
    }
    shown.groupBy { it.group }.forEach { (group, rows) ->
        Text(group, fontWeight = FontWeight.SemiBold)
        rows.forEach { row -> OpRow(row, ops, app) { pending = row.op } }
    }
    val target = ops.rows.find { it.op == pending }
    if (target != null) {
        OpDialog(target, ops, onDismiss = { pending = null }, onConfirm = { mode ->
            vm.setAppOp(pkg, target.op, mode, target.modeRaw.takeIf { it in setOf("allow", "ignore", "deny", "default", "foreground") })
            pending = null
        }, onReload = {
            pending = null
            vm.reloadAppOps(pkg)
        })
    }
}

@Composable
private fun OpRow(row: AppOpRow, ops: AppOpsUi, app: AppRow?, onClick: () -> Unit) {
    val extra = if (app == null) null else Necessity.note(app.packageName, app.label, app.isSystem, app.appCategory, row.op, row.group)
    SectionCard {
        Text(row.label, fontWeight = FontWeight.Medium)
        if (extra != null) StatusChip("可能非必要", Tone.CAUTION)
        Muted(row.meaning)
        if (extra != null) Text(extra, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
        Text(row.modeLabel, fontWeight = FontWeight.SemiBold)
        Text(row.accessText)
        if (ops.matesIncomplete) {
            Muted(ops.incompleteReason ?: "名单可能列不全，不能修改。")
        } else {
            OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text("更改模式") }
        }
    }
}

@Composable
private fun OpDialog(
    row: AppOpRow,
    ops: AppOpsUi,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onReload: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(row.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("当前是「${row.modeLabel}」。确认后才会写入，并立刻回读。")
                Text("共用 UID")
                if (ops.mates.isEmpty()) Muted("没有可显示的包名。")
                ops.mates.forEach { mate ->
                    Text("${mate.label}  ${mate.packageName}" + if (mate.current) "  当前应用" else "")
                }
                if (ops.matesIncomplete) {
                    Text(ops.incompleteReason ?: "可能列不全", fontWeight = FontWeight.SemiBold)
                } else {
                    Muted("可选：允许、忽略、拒绝、系统默认、仅前台。写不进去就保持回读结果，不假装已经改成目标。")
                }
            }
        },
        confirmButton = {
            if (ops.matesIncomplete) {
                TextButton(onClick = onReload) { Text("重新查询") }
            } else {
                Column {
                    listOf(
                        "allow" to "允许",
                        "ignore" to "忽略",
                        "deny" to "拒绝",
                        "default" to "系统默认",
                        "foreground" to "仅前台",
                    ).forEach { (raw, label) ->
                        TextButton(onClick = { onConfirm(raw) }) { Text(label) }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
