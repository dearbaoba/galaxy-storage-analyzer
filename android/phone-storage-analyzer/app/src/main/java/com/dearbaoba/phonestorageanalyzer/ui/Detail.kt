package com.dearbaoba.phonestorageanalyzer.ui

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dearbaoba.phonestorageanalyzer.AppRow
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.Copy
import com.dearbaoba.phonestorageanalyzer.DirState
import com.dearbaoba.phonestorageanalyzer.Intents
import com.dearbaoba.phonestorageanalyzer.Necessity
import com.dearbaoba.phonestorageanalyzer.PermRow
import com.dearbaoba.phonestorageanalyzer.RuntimePerms
import com.dearbaoba.phonestorageanalyzer.ShizukuKind
import com.dearbaoba.phonestorageanalyzer.Snapshot
import com.dearbaoba.phonestorageanalyzer.StoreLink
import com.dearbaoba.phonestorageanalyzer.Tone
import com.dearbaoba.phonestorageanalyzer.displayBytes
import com.dearbaoba.phonestorageanalyzer.formatBytes
import com.dearbaoba.phonestorageanalyzer.formatDay
import com.dearbaoba.phonestorageanalyzer.formatUsed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(app: AppRow?, state: Snapshot, vm: AppViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val uninstallLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    var tab by remember { mutableIntStateOf(0) }
    var confirmDisable by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmRestrict by remember { mutableStateOf(false) }
    var confirmCacheOnly by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(app?.label ?: "应用详情") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                }
            },
        )
        if (app == null) {
            Text("这个应用不在当前可见列表里。", modifier = Modifier.padding(20.dp))
            return
        }
        LaunchedEffect(app.packageName, state.researchEnabled, state.shizuku) {
            if (state.researchEnabled) vm.ensureResearch(app.packageName)
            if (state.shizuku == ShizukuKind.CONNECTED) vm.ensureAppOps(app.packageName)
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.packageName, Modifier.size(56.dp))
                Column {
                    Text(app.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${app.versionName}（${app.versionCode}）", style = MaterialTheme.typography.bodySmall)
                    Text(app.displayBytes(), fontWeight = FontWeight.Medium)
                    Text(
                        if (app.lastUsedAt > 0L) formatUsed(app.lastUsedAt) else "没有使用记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (app.hasUsageStats) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    MiniStat("应用体", formatBytes(app.appBytes ?: 0), Modifier.weight(1f))
                    MiniStat("用户数据", formatBytes(app.userDataBytes ?: 0), Modifier.weight(1f))
                    MiniStat("缓存", formatBytes(app.cacheBytes ?: 0), Modifier.weight(1f))
                }
                Muted("合计是应用体 + 用户数据。用户数据已包含缓存，缓存不会再加一次。")
                app.appByteDetail?.let { Muted("按类型：${it}。系统不支持时不显示，也不另造数字。") }
            } else {
                SectionCard {
                    Text(app.displayBytes(), fontWeight = FontWeight.SemiBold)
                    Muted("没有使用情况访问，或这一项暂时读不到。不含数据与缓存，也不是权威占用。")
                }
            }
            if (remember(app.packageName) { context.packageManager.getLaunchIntentForPackage(app.packageName) } != null) {
                OutlinedButton(
                    onClick = {
                        val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
                        if (launch != null) Intents.safeStart(context, launch, "没能打开这个应用。")
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("打开应用") }
            }
            if (state.shizuku == ShizukuKind.CONNECTED && app.packageName != context.packageName) {
                ShizukuActions(
                    enabled = app.enabled,
                    onStop = { vm.shellPackage("force-stop", app.packageName) },
                    onRestrict = { confirmRestrict = true },
                    onUnrestrict = { vm.shellPackage("unrestrict", app.packageName) },
                    onDisable = { confirmDisable = true },
                    onCache = { confirmCacheOnly = true },
                    onClear = { confirmClear = true },
                )
            }
            val manage = remember(app.packageName) { Intents.hasManageSpace(context, app.packageName) }
            if (manage) {
                Button(
                    onClick = {
                        Toast.makeText(context, "正在打开清理空间", Toast.LENGTH_SHORT).show()
                        val ok = Intents.openManageSpace(context, app.packageName)
                        if (!ok) Intents.safeStart(context, Intents.appDetails(app.packageName), "没能打开管理空间，已打开应用信息。")
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Copy.MANAGE_SPACE) }
                Muted(Copy.MANAGE_SPACE_SUB)
            }
            OutlinedButton(
                onClick = { Intents.safeStart(context, Intents.appDetails(app.packageName), "没能打开系统应用信息。") },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(Copy.CLEAR_IN_SETTINGS) }
            Muted(Copy.CLEAR_SUB)
            if (app.canUninstall) {
                OutlinedButton(
                    onClick = {
                        Toast.makeText(context, "正在打开系统卸载确认", Toast.LENGTH_SHORT).show()
                        val launched = try {
                            uninstallLauncher.launch(Intents.uninstallIntent(context, app.packageName))
                            true
                        } catch (_: Throwable) {
                            false
                        }
                        if (!launched && !Intents.uninstallViaInstaller(context, app.packageName)) {
                            Intents.safeStart(context, Intents.appDetails(app.packageName), "没能打开系统卸载确认，已打开应用信息。请在页面里点卸载。")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(Copy.UNINSTALL) }
                Muted(Copy.UNINSTALL_SUB)
                if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
                    Muted("三星要弹出系统卸载确认才会继续。如果仍然没有窗口，到「设置 - 安全和隐私 - 自动拦截器」关掉后再点一次。")
                }
            } else {
                Muted(Copy.SYSTEM_HIDE_UNINSTALL)
            }
            TabRow(selectedTabIndex = tab) {
                listOf("存储详情", "权限与隐私", "安装来源").forEachIndexed { index, label ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) })
                }
            }
            when (tab) {
                0 -> Dirs(app, state.shizuku)
                1 -> Privacy(app, state, vm)
                else -> Stores(app, state, vm)
            }
        }
        if (confirmDisable) {
            AlertDialog(
                onDismissRequest = { confirmDisable = false },
                title = { Text(if (app.enabled) "停用 ${app.label}" else "启用 ${app.label}") },
                text = { Text(if (app.enabled) "停用后打不开，数据还在。系统界面、设置和电话会被拒绝。" else "重新允许这个应用打开。") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDisable = false
                        vm.shellPackage(if (app.enabled) "disable" else "enable", app.packageName)
                    }) { Text(if (app.enabled) "停用" else "启用") }
                },
                dismissButton = { TextButton(onClick = { confirmDisable = false }) { Text("取消") } },
            )
        }
        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("清除 ${app.label} 的数据") },
                text = { Text("会退出登录并删除这个应用里的数据，不能撤销。不会卸载应用。") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClear = false
                        vm.shellPackage("clear", app.packageName)
                    }) { Text("清除") }
                },
                dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
            )
        }
        if (confirmRestrict) {
            AlertDialog(
                onDismissRequest = { confirmRestrict = false },
                title = { Text("限制 ${app.label} 的后台") },
                text = { Text("把它放进系统的受限分组。后台更容易被停，不会卸载，也不会删数据。可以再恢复。") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmRestrict = false
                        vm.shellPackage("restrict", app.packageName)
                    }) { Text("限制") }
                },
                dismissButton = { TextButton(onClick = { confirmRestrict = false }) { Text("取消") } },
            )
        }
        if (confirmCacheOnly) {
            AlertDialog(
                onDismissRequest = { confirmCacheOnly = false },
                title = { Text("只清 ${app.label} 的缓存") },
                text = { Text("只删除缓存目录里的文件，账号和数据还在。需要 Shizuku 以 root 运行。如果当前只是 shell，会失败。") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmCacheOnly = false
                        vm.clearAppCache(app.packageName)
                    }) { Text("清除缓存") }
                },
                dismissButton = { TextButton(onClick = { confirmCacheOnly = false }) { Text("取消") } },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShizukuActions(
    enabled: Boolean,
    onStop: () -> Unit,
    onRestrict: () -> Unit,
    onUnrestrict: () -> Unit,
    onDisable: () -> Unit,
    onCache: () -> Unit,
    onClear: () -> Unit,
) {
    SectionCard {
        Text(if (enabled) "Shizuku 已连接" else "Shizuku：已停用", fontWeight = FontWeight.SemiBold)
        Muted("日常操作在上面，会改数据的在下面。系统界面、设置和电话会被拒绝。")
        Text("先处理", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShellChip("强行停止", false, onStop)
            ShellChip("限制后台", false, onRestrict)
            ShellChip("恢复后台", false, onUnrestrict)
        }
        Text("会改动", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShellChip(if (enabled) "停用" else "启用", true, onDisable)
            ShellChip("只清缓存", true, onCache)
            ShellChip("清除数据", true, onClear)
        }
    }
}

@Composable
private fun ShellChip(label: String, danger: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        colors = if (danger) {
            ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
        } else {
            ButtonDefaults.outlinedButtonColors()
        },
    ) { Text(label) }
}

@Composable
private fun MiniStat(title: String, value: String, modifier: Modifier) {
    SectionCard(modifier) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Dirs(app: AppRow, shizuku: ShizukuKind) {
    Muted("这些目录的大小不加入总览，避免和上面的占用重复计算。")
    app.directories.forEach { dir ->
        SectionCard {
            Text(dir.title, fontWeight = FontWeight.SemiBold)
            Text(
                when (dir.state) {
                    DirState.SCANNED -> "已扫描"
                    DirState.PATH_ONLY -> Copy.PATH_ONLY
                    DirState.INACCESSIBLE -> Copy.INACCESSIBLE
                    DirState.SHIZUKU_DEAD -> Copy.SHIZUKU_DEAD_DIR
                },
                color = MaterialTheme.colorScheme.primary,
            )
            Text(dir.path, style = MaterialTheme.typography.bodySmall)
            Muted(dir.reason)
            Muted("来源：${dir.source}")
            if (dir.bytes != null && dir.state == DirState.SCANNED) Text(formatBytes(dir.bytes))
            dir.overlapNote?.let { Muted(it) }
        }
    }
    if (shizuku == ShizukuKind.DISCONNECTED) {
        Muted("已断开，已回到未连接主态。曾经扫到的 data / obb 不再显示旧大小。")
    }
    Muted("Shizuku 的授权在「我的」，这里不再做一套授权。未连接时进不去的 data / obb 保持无法访问。")
}

@Composable
private fun Privacy(app: AppRow, state: Snapshot, vm: AppViewModel) {
    val context = LocalContext.current
    val connected = state.shizuku == ShizukuKind.CONNECTED
    var declaredOpen by remember(app.packageName) { mutableIntStateOf(if (connected) 0 else 1) }
    SectionCard {
        Text("分析不是安全鉴定。无法读取该应用私有数据，也无法取得运行时调用记录。", fontWeight = FontWeight.Medium)
        Text(Copy.NOT_AUDIT)
        Text(
            "本机已授予敏感权限 ${app.grantedSensitive} 项 · 声明未授予 ${app.declaredNotGrantedSensitive} · ${Copy.NOT_RISK}",
            fontWeight = FontWeight.SemiBold,
        )
        Muted("未授予的不计入上面的已授予数字。琥珀色「可能非必要」是按应用类型对照的，不是风险分。")
    }
    if (state.shizuku == ShizukuKind.DISCONNECTED) {
        Muted("已断开，已回到未连接主态。")
    }
    OutlinedButton(
        onClick = { Intents.safeStart(context, Intents.appDetails(app.packageName), "没能打开系统应用信息。") },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(Copy.CHANGE_PERM) }
    Muted(if (connected) "系统设置入口始终保留。下面的 AppOps 不是运行时权限本身。" else Copy.CHANGE_PERM_SUB)
    if (!connected) {
        OutlinedButton(
            onClick = { Intents.safeStart(context, Intents.privacy(), "没能打开系统隐私设置。") },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(Copy.VIEW_PRIVACY) }
        Muted(Copy.PRIVACY_JUMP_SUB)
        Muted("连接在「我的」完成。这里不另做一套授权。")
    }
    if (connected) {
        TextButton(onClick = { declaredOpen = if (declaredOpen == 1) 0 else 1 }) {
            Text(if (declaredOpen == 1) "收起已声明清单" else "展开已声明清单")
        }
    }
    if (!connected || declaredOpen == 1) {
        if (app.permissions.isEmpty()) {
            SectionCard { Text("这份可见清单里没有危险权限或特殊权限。") }
        }
        app.permissions.forEach { perm -> PermBlock(app, perm, connected, vm) }
        if (app.signaturePermCount > 0) {
            SectionCard {
                Text("系统或签名权限 ${app.signaturePermCount} 项", fontWeight = FontWeight.SemiBold)
                Muted("通常不由用户在运行时授予。这里不把它说成索权过多。")
            }
        }
    }
    if (connected) {
        AppOpsPanel(app.packageName, state, vm)
    }
    ResearchBlock(app, state, vm)
}

@Composable
private fun PermBlock(app: AppRow, perm: PermRow, connected: Boolean, vm: AppViewModel) {
    var confirm by remember { mutableStateOf(false) }
    val changeable = connected && perm.name in RuntimePerms.NAMES
    val extra = Necessity.note(app.packageName, app.label, app.isSystem, app.appCategory, perm.name, perm.group)
    SectionCard {
        if (extra != null) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("可能非必要", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    Text(extra, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(perm.label, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            StatusChip(if (perm.granted) "已授予" else "已声明未授予", if (perm.granted) Tone.GRANTED else Tone.MUTED)
        }
        StatusChip("敏感权限", Tone.INFO)
        Muted("${perm.group} · ${perm.name}")
        Text(perm.description, style = MaterialTheme.typography.bodySmall)
        Muted("来源：本机权限清单 · 置信度：高")
        if (!connected) Text(Copy.NO_RECENT, fontWeight = FontWeight.Medium)
        if (changeable) {
            TextButton(onClick = { confirm = true }) { Text(if (perm.granted) "收回这项权限" else "授予这项权限") }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (perm.granted) "收回${perm.label}" else "授予${perm.label}") },
            text = { Text("通过 Shizuku 改这一项运行时权限。改不了的系统权限会失败，不会假装已经改掉。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    vm.runtimePerm(if (perm.granted) "revoke" else "grant", app.packageName, perm.name)
                }) { Text(if (perm.granted) "收回" else "授予") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ResearchBlock(app: AppRow, state: Snapshot, vm: AppViewModel) {
    if (!state.researchEnabled) {
        SectionCard {
            Text(Copy.RESEARCH_OFF, fontWeight = FontWeight.SemiBold)
            Muted("研究开关默认关闭。这里不会出现已完成的对照，也不会联网。")
        }
        return
    }
    val report = state.research[app.packageName]
    SectionCard {
        Text("公开披露", fontWeight = FontWeight.SemiBold)
        if (state.researchBusy == app.packageName && report == null) {
            Text("正在查询公开页面。")
        } else if (report == null) {
            Text(Copy.INSUFFICIENT, fontWeight = FontWeight.SemiBold)
            Muted("还没有结果。失败时不会编造对照。")
        } else {
            Text(report.disclosure, fontWeight = FontWeight.SemiBold)
            Muted("更新于 ${formatDay(report.checkedAt)}${if (report.fromCache) " · 缓存" else ""}")
            if (report.disclosure == "未找到可信公开披露") {
                Muted("没有已完成对照。不会用来源不明的页面凑内容。")
            }
            report.mentions.forEach { mention ->
                Text("${mention.group} · ${mention.tag}", fontWeight = FontWeight.Medium)
                if (mention.excerpt.isNotBlank()) Muted(mention.excerpt)
                Muted("来源 ${mention.url}")
            }
        }
        OutlinedButton(onClick = { vm.ensureResearch(app.packageName, force = true) }, modifier = Modifier.fillMaxWidth()) {
            Text("重新查询")
        }
    }
}

@Composable
private fun Stores(app: AppRow, state: Snapshot, vm: AppViewModel) {
    val context = LocalContext.current
    val galaxy = app.installerPackage?.contains("samsungapps") == true ||
        app.installerPackage?.contains("samsung.android.apps") == true
    val report = if (state.researchEnabled) state.research[app.packageName] else null
    SectionCard {
        Text("当前已安装版本", fontWeight = FontWeight.SemiBold)
        Text(app.packageName)
        Text("${app.versionName}（${app.versionCode}）")
        Text("安装来源：${app.installerLabel ?: app.installerPackage ?: "系统没有提供"}")
        if (galaxy) Text(Copy.GALAXY_NOTE, fontWeight = FontWeight.Medium)
        Muted("置信度：中。安装来源不能当渠道定论，也不能代替官方链接。")
    }
    SectionCard { Text(Copy.NO_COVER) }
    StoreBlock(
        "国外版（国际版）",
        report?.stores?.filter { it.side == "foreign" }.orEmpty(),
    ) { url -> Intents.safeStart(context, Intents.view(url), "没能打开官方页面。") }
    StoreBlock(
        "国内版",
        report?.stores?.filter { it.side == "domestic" }.orEmpty(),
    ) { url -> Intents.safeStart(context, Intents.view(url), "没能打开官方页面。") }
    if (state.researchEnabled) {
        OutlinedButton(onClick = { vm.ensureResearch(app.packageName, force = true) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.researchBusy == app.packageName) "正在查询" else "重新核验官方页面")
        }
        Muted("包名对得上才当作已核验。按名称搜到的是其他包名，只表示可能是同一应用的国际版或国内版。")
        report?.tried?.takeIf { it.isNotBlank() }?.let { Muted(it) }
    } else {
        Muted("联网研究关闭时两侧都是信息不足，也没有「打开官方页面」。")
    }
}

@Composable
private fun StoreBlock(title: String, links: List<StoreLink>, onOpen: (String) -> Unit) {
    SectionCard {
        Text(title, fontWeight = FontWeight.SemiBold)
        if (links.isEmpty()) {
            Text(Copy.INSUFFICIENT, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            Muted("没有已核验的官方页面，所以这里不提供打开按钮。")
        } else {
            links.forEach { link ->
                Text(link.name, fontWeight = FontWeight.Medium)
                Text(link.url, style = MaterialTheme.typography.bodySmall)
                Muted(
                    if (link.basis == "名称") {
                        "按名称匹配，包名和当前安装的不同。可能是同一应用的其他版本，不能确认。置信度：${link.confidence}"
                    } else {
                        "按包名核验 · 置信度：${link.confidence} · 核验于 ${formatDay(link.checkedAt)}"
                    },
                )
                OutlinedButton(onClick = { onOpen(link.url) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (link.basis == "名称") "打开这个页面" else "打开官方页面")
                }
            }
        }
    }
}
