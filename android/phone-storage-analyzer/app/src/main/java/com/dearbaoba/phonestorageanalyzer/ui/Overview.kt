package com.dearbaoba.phonestorageanalyzer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dearbaoba.phonestorageanalyzer.Access
import com.dearbaoba.phonestorageanalyzer.CategoryStat
import com.dearbaoba.phonestorageanalyzer.Copy
import com.dearbaoba.phonestorageanalyzer.Snapshot
import com.dearbaoba.phonestorageanalyzer.Tone
import com.dearbaoba.phonestorageanalyzer.VisualAccess
import com.dearbaoba.phonestorageanalyzer.formatBytes
import com.dearbaoba.phonestorageanalyzer.formatWhen
import com.dearbaoba.phonestorageanalyzer.idle30

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OverviewScreen(state: Snapshot, onScan: () -> Unit, onOpenCategory: (String) -> Unit) {
    var help by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }
    val primary = state.volumes.firstOrNull { it.primary } ?: state.volumes.firstOrNull()
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("存储分析") },
            actions = {
                IconButton(onClick = { help = true }) {
                    Icon(Icons.Outlined.Info, contentDescription = "为何和系统数字不完全相同")
                }
                IconButton(onClick = onScan) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新并重新扫描")
                }
            },
        )
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (state.scanned) "上次扫描 ${formatWhen(state.scannedAt)}" else "尚未扫描",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
            if (!state.scanned) {
                SectionCard {
                    Text("还没有本机结果", fontWeight = FontWeight.SemiBold)
                    Muted("不会用示例数字冒充你的手机。可以先扫现在能读到的范围，权限以后再补。")
                    TextButton(onClick = onScan) { Text("开始扫描") }
                }
            }
            if (state.scanned && (state.notes.isNotEmpty() || state.cancelled)) {
                TextButton(onClick = { showNotes = !showNotes }) {
                    Text(if (showNotes) "收起范围说明" else if (state.cancelled) "扫描未完成，查看说明" else "查看范围说明")
                }
                if (showNotes) {
                    SectionCard {
                        state.notes.take(6).forEach { Muted(it) }
                        Muted(Copy.NOT_FULL_SCAN)
                        Muted(Copy.FREE_NOTE)
                        Muted(Copy.NOT_RISK)
                    }
                }
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusChip(
                    if (state.usageGranted) "使用情况" else "使用情况未开",
                    if (state.usageGranted) Tone.GRANTED else Tone.MUTED,
                )
                StatusChip(
                    "媒体 ${Access.visualLabel(state.visual)}",
                    when (state.visual) {
                        VisualAccess.FULL -> Tone.GRANTED
                        VisualAccess.PARTIAL -> Tone.AMBER
                        VisualAccess.NONE -> Tone.MUTED
                    },
                )
                StatusChip(
                    if (state.mesGranted) "所有文件" else "所有文件未开",
                    if (state.mesGranted) Tone.GRANTED else Tone.MUTED,
                )
                StatusChip(
                    if (state.safCount > 0) "文件夹 ${state.safCount}" else "文件夹 0",
                    if (state.safCount > 0) Tone.GRANTED else Tone.MUTED,
                )
                StatusChip("Shizuku ${Access.shizukuChip(state.shizuku)}", Access.shizukuTone(state.shizuku))
            }
            SectionCard {
                if (primary == null) {
                    Text(state.volumeError ?: "还没有容量数字", fontWeight = FontWeight.SemiBold)
                } else {
                    val used = (primary.total - primary.free).coerceAtLeast(0)
                    val percent = if (primary.total > 0) used * 100 / primary.total else 0
                    StorageRing(state, used, primary.total, primary.free)
                    Text("已用 ${formatBytes(used)}", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                    Text("总共 ${formatBytes(primary.total)}  ·  剩余 ${formatBytes(primary.free)}  ·  ${percent}%")
                }
                Muted("可清 ${formatBytes(state.safeSuggestBytes)}（需确认） · 谨慎 ${formatBytes(state.cautionBytes)}")
                Muted("敏感权限 ${state.sensitiveGranted} · 用户应用 ${state.userAppCount} · ${Copy.NOT_RISK}")
                val idle = state.apps.filter { it.idle30() }
                if (state.usageGranted && idle.isNotEmpty()) {
                    val idleBytes = idle.sumOf { it.totalBytes ?: it.estimateApkBytes ?: 0L }
                    TextButton(onClick = { onOpenCategory("idle") }) {
                        Text("30 天未打开 ${idle.size} 个 · ${formatBytes(idleBytes)}")
                    }
                }
            }
            state.volumes.filter { !it.primary }.takeIf { it.isNotEmpty() }?.let { extras ->
                SectionCard {
                    Text("其他卷", fontWeight = FontWeight.SemiBold)
                    extras.forEach {
                        Text("${it.label}  总共 ${formatBytes(it.total)} · 剩余 ${formatBytes(it.free)}")
                    }
                }
            }
            if (state.folders.isNotEmpty()) {
                SectionCard {
                    Text("目录占用", fontWeight = FontWeight.SemiBold)
                    state.folders.take(4).forEach { folder ->
                        Text("${folder.name}  ${if (folder.bytes == null) "—" else formatBytes(folder.bytes)}")
                    }
                    TextButton(onClick = { onOpenCategory("dirs") }) { Text("全部目录") }
                }
            }
            val usedTotal = primary?.let { (it.total - it.free).coerceAtLeast(0) } ?: 0L
            Text("构成", style = MaterialTheme.typography.titleMedium)
            state.categories.forEach { cat ->
                CategoryRow(cat, usedTotal) { onOpenCategory(cat.id) }
            }
        }
    }
    if (help) {
        AlertDialog(
            onDismissRequest = { help = false },
            confirmButton = { TextButton(onClick = { help = false }) { Text("知道了") } },
            title = { Text("为何和系统设置不完全相同") },
            text = {
                Text("系统存储页可能使用特权接口，缓存口径也不一定相同。这里只使用公开 API，不声称比系统更权威。估计值会标明，不能当成可清理按钮。")
            },
        )
    }
}

@Composable
private fun CategoryRow(cat: CategoryStat, usedTotal: Long, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).background(categoryColor(cat.id), CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(cat.label, fontWeight = FontWeight.Medium)
                    Text(
                        (if (cat.estimate) "估计 · " else "") + cat.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                val value = when {
                    cat.bytes == null -> "—"
                    cat.estimate && cat.id == "apps" -> "约 ${formatBytes(cat.bytes)}"
                    else -> formatBytes(cat.bytes)
                }
                Text(value, fontWeight = FontWeight.Medium)
            }
            val bytes = cat.bytes
            if (bytes != null && usedTotal > 0) {
                val share = (bytes.toFloat() / usedTotal.toFloat()).coerceIn(0f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(share)
                            .height(4.dp)
                            .background(categoryColor(cat.id)),
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageRing(state: Snapshot, used: Long, total: Long, free: Long) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val freeColor = if (dark) FreeDark else FreeLight
    val explained = state.categories.filter { it.id != "system" && (it.bytes ?: 0) > 0 }
    val slices = buildList {
        if (explained.isEmpty() && used > 0) add("system" to used)
        else explained.forEach { add(it.id to (it.bytes ?: 0)) }
        val system = state.categories.find { it.id == "system" }?.bytes ?: 0
        if (explained.isNotEmpty() && system > 0) add("system" to system)
        if (free > 0) add("free" to free)
    }
    val desc = "已用 ${formatBytes(used)}，总共 ${formatBytes(total)}，剩余 ${formatBytes(free)}。剩余含可回收缓存。"
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(240.dp).semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                if (slices.isEmpty()) return@Canvas
                val stroke = 28.dp.toPx()
                val diameter = size.minDimension - stroke
                val top = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                val sweeps = sweepDegrees(slices.map { it.second })
                var start = -90f
                slices.forEachIndexed { index, slice ->
                    drawArc(
                        color = if (slice.first == "free") freeColor else categoryColor(slice.first),
                        startAngle = start,
                        sweepAngle = sweeps[index],
                        useCenter = false,
                        topLeft = top,
                        size = Size(diameter, diameter),
                        style = Stroke(width = stroke, cap = StrokeCap.Butt),
                    )
                    start += sweeps[index]
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("已用", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatBytes(used), fontWeight = FontWeight.SemiBold)
                Text("共 ${formatBytes(total)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun sweepDegrees(bytes: List<Long>): List<Float> {
    val sum = bytes.sum().toFloat().coerceAtLeast(1f)
    val raw = bytes.map { it / sum * 360f }
    val boosted = raw.mapIndexed { i, value -> if (bytes[i] > 0) maxOf(value, 1.5f) else 0f }
    val scale = 360f / boosted.sum().coerceAtLeast(1f)
    return boosted.map { it * scale }
}

@Suppress("unused")
private val keepColor: Color = Color.Unspecified
