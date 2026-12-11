package com.dearbaoba.phonestorageanalyzer

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "—"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) {
        "$bytes B"
    } else {
        String.format(Locale.US, "%.2f %s", value, units[unit])
    }
}

fun formatWhen(epochMillis: Long?): String {
    if (epochMillis == null || epochMillis <= 0) return "尚未扫描"
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
    fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
    return fmt.format(Date(epochMillis))
}

fun formatDay(epochMillis: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
    fmt.timeZone = ResearchEngine.ZONE
    return fmt.format(Date(epochMillis))
}

fun formatUsed(epochMillis: Long): String {
    if (epochMillis <= 0L) return "没有使用记录"
    val days = ((System.currentTimeMillis() - epochMillis) / 86_400_000L).coerceAtLeast(0)
    return when {
        days <= 0L -> "今天用过"
        days == 1L -> "昨天用过"
        else -> "${days} 天前用过"
    }
}

fun AppRow.idle30(): Boolean {
    if (isSystem || !canUninstall) return false
    val now = System.currentTimeMillis()
    val month = 30L * 86_400_000L
    return if (lastUsedAt > 0L) now - lastUsedAt >= month else installedAt > 0L && now - installedAt >= month
}
