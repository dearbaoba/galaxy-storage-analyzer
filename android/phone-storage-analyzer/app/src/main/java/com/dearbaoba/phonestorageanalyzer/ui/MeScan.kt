package com.dearbaoba.phonestorageanalyzer.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dearbaoba.phonestorageanalyzer.Access
import com.dearbaoba.phonestorageanalyzer.AppViewModel
import com.dearbaoba.phonestorageanalyzer.BuildConfig
import com.dearbaoba.phonestorageanalyzer.Copy
import com.dearbaoba.phonestorageanalyzer.Intents
import com.dearbaoba.phonestorageanalyzer.ShizukuKind
import com.dearbaoba.phonestorageanalyzer.Snapshot
import com.dearbaoba.phonestorageanalyzer.StepMark
import com.dearbaoba.phonestorageanalyzer.ThemeMode
import com.dearbaoba.phonestorageanalyzer.VisualAccess
import com.dearbaoba.phonestorageanalyzer.Tone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeScreen(state: Snapshot, vm: AppViewModel, onScan: () -> Unit) {
    val context = LocalContext.current
    val mediaPerms = buildList {
        if (Build.VERSION.SDK_INT >= 34) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            add(Manifest.permission.READ_MEDIA_AUDIO)
        } else if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }.toTypedArray()
    val askMedia = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshAccess()
    }
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.rememberTree(uri)
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("我的") })
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PermRowCard(
                title = "使用情况访问",
                body = "用来读取其他应用的占用。拒绝后仍可看安装包估计。",
                chip = if (state.usageGranted) "已开启" else "未开启",
                tone = if (state.usageGranted) Tone.GRANTED else Tone.MUTED,
                action = "前往使用情况访问",
                onAction = { Intents.safeStart(context, Intents.usage(context), "没能打开使用情况设置。请在系统设置中自行查找。") },
            )
            if (!state.usageGranted) {
                SectionCard {
                    Text("如果开关是灰的", fontWeight = FontWeight.SemiBold)
                    Muted("侧载应用会被系统标成受限设置。这时使用情况访问的开关点不了，并提示「由受限设置控制」或「系统已拒绝向此应用授予权限」。本应用不能自己打开这个开关。")
                    Muted("请先打开本应用的系统信息，点右上角菜单，选择「允许受限设置」，确认后再回到使用情况访问里打开。")
                    OutlinedButton(
                        onClick = { Intents.safeStart(context, Intents.appDetails(context.packageName), "没能打开本应用的系统信息。") },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("打开本应用信息") }
                }
            }
            PermRowCard(
                title = "照片、视频和音频",
                body = "只统计已授权的媒体。部分允许不会被说成全部媒体。",
                chip = Access.visualLabel(state.visual) + if (!state.audioGranted) " · 音频未授予" else "",
                tone = when (state.visual) {
                    VisualAccess.FULL -> Tone.GRANTED
                    VisualAccess.PARTIAL -> Tone.AMBER
                    VisualAccess.NONE -> Tone.MUTED
                },
                action = "授予或更改",
                onAction = { askMedia.launch(mediaPerms) },
            )
            PermRowCard(
                title = "安装未知应用",
                body = "用来安装列表里的 apk。不授予就不能安装。",
                chip = if (state.installAllowed) "已开启" else "未开启",
                tone = if (state.installAllowed) Tone.GRANTED else Tone.MUTED,
                action = "前往系统设置",
                onAction = { Intents.safeStart(context, Intents.unknownSources(context), "没能打开安装未知应用设置。") },
            )
            PermRowCard(
                title = "媒体管理",
                body = "可选。授予后，删除和移入回收站不再被系统逐个拦住。仍会先在这里确认。",
                chip = if (state.mediaManage) "已开启" else "未开启",
                tone = if (state.mediaManage) Tone.GRANTED else Tone.MUTED,
                action = "前往系统设置",
                onAction = { Intents.safeStart(context, Intents.manageMedia(), "没能打开媒体管理设置。") },
            )
            PermRowCard(
                title = "所有文件访问",
                body = "可选。即使开启，也不能进入其他应用的 Android/data。",
                chip = if (state.mesGranted) "已开启" else "未开启",
                tone = if (state.mesGranted) Tone.GRANTED else Tone.MUTED,
                action = "前往系统设置",
                onAction = { Intents.safeStart(context, Intents.allFiles(context), "没能打开所有文件访问设置。") },
            )
            SectionCard {
                Text("已授权文件夹 ${state.safCount}", fontWeight = FontWeight.SemiBold)
                StatusChip(if (state.safCount > 0) "已选择" else "未选择", if (state.safCount > 0) Tone.GRANTED else Tone.MUTED)
                Muted("只在这里添加或撤销。文件页只显示这些文件夹里读到的文件。撤销后，下次扫描不再读取它。")
                OutlinedButton(onClick = { treeLauncher.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text("选择文件夹")
                }
                if (state.safUris.isEmpty()) {
                    Muted("还没有已授权文件夹。")
                }
                state.safUris.forEach { uri ->
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(treeTitle(uri), fontWeight = FontWeight.Medium)
                            Muted(if (state.running) "正在扫描" else "已授权")
                        }
                        TextButton(onClick = { vm.forgetTree(uri) }) { Text("撤销") }
                    }
                }
            }
            SectionCard {
                Text("Shizuku", fontWeight = FontWeight.SemiBold)
                StatusChip(Access.shizukuChip(state.shizuku), Access.shizukuTone(state.shizuku))
                Muted(
                    when (state.shizuku) {
                        ShizukuKind.NOT_INSTALLED -> "未安装。可选，不装也能用存储分析。"
                        ShizukuKind.INSTALLED_NOT_STARTED -> "${Copy.INSTALLED_NOT_STARTED}。请在 Shizuku 里启动。每次重启后通常要再启动一次。"
                        ShizukuKind.UNAUTHORIZED -> "服务已启动，但还没授权给本应用。"
                        ShizukuKind.CONNECTED -> "已安装、已启动，并且已授权。扫描时会尝试列举 Android/data 与 obb；进不去就标无法访问。不扫描其他应用的 /data/user/0。"
                        ShizukuKind.DISCONNECTED -> "已断开，已回到未连接主态。曾经扫到的目录不再保留旧大小。"
                    },
                )
                Muted("它通过无线调试或 ADB 以 shell 身份运行。可以随时在 Shizuku 里撤回。本应用不要求 root，也不使用无障碍或设备管理员。")
                when (state.shizuku) {
                    ShizukuKind.NOT_INSTALLED -> {
                        OutlinedButton(
                            onClick = { Intents.safeStart(context, Intents.view("https://shizuku.rikka.app/guide/setup/"), "没能打开浏览器。") },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("打开官方说明") }
                        OutlinedButton(
                            onClick = { Intents.safeStart(context, Intents.view("https://shizuku.rikka.app/download/"), "没能打开浏览器。") },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("打开官方下载页") }
                    }
                    ShizukuKind.UNAUTHORIZED -> Button(onClick = { vm.requestShizukuPermission() }, modifier = Modifier.fillMaxWidth()) {
                        Text("授权")
                    }
                    else -> OutlinedButton(onClick = { Intents.safeStart(context, Intents.shizukuApp(), "没能打开 Shizuku。") }, modifier = Modifier.fillMaxWidth()) {
                        Text("打开 Shizuku")
                    }
                }
            }
            SectionCard {
                Text("联网研究", fontWeight = FontWeight.SemiBold)
                androidx.compose.foundation.layout.Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.researchEnabled) "已开启" else "已关闭")
                    Switch(checked = state.researchEnabled, onCheckedChange = vm::setResearch)
                }
                Muted("默认关闭。关闭时详情只显示「${Copy.RESEARCH_OFF}」，不出现已完成对照，也不发起网络请求。打开后只查询公开的官方页面，用来对照权限披露和商店链接。查不到就保持「${Copy.INSUFFICIENT}」，不编造链接。")
            }
            SectionCard {
                Text("外观", fontWeight = FontWeight.SemiBold)
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = state.themeMode == ThemeMode.SYSTEM, onClick = { vm.setTheme(ThemeMode.SYSTEM) }, label = { Text("跟随系统") })
                    FilterChip(selected = state.themeMode == ThemeMode.LIGHT, onClick = { vm.setTheme(ThemeMode.LIGHT) }, label = { Text("浅色") })
                    FilterChip(selected = state.themeMode == ThemeMode.DARK, onClick = { vm.setTheme(ThemeMode.DARK) }, label = { Text("深色") })
                }
            }
            OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text("重新扫描") }
            val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
                if (uri != null) vm.writeExport(uri)
            }
            OutlinedButton(onClick = { export.launch("storage-scan.txt") }, modifier = Modifier.fillMaxWidth()) {
                Text("导出本次扫描（仅本地）")
            }
            if (state.actionLog.isNotEmpty()) {
                SectionCard {
                    Text("最近操作", fontWeight = FontWeight.SemiBold)
                    state.actionLog.takeLast(5).asReversed().forEach { Muted(it) }
                    Muted("只保存在本机，用来回看刚刚做过的确认操作。")
                }
            }
            SectionCard {
                Text("关于", fontWeight = FontWeight.SemiBold)
                Text("存储分析 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
                Muted("本机存储分析、应用与权限、文件清理。联网研究默认关闭。Shizuku 未连接时，不改其他应用。")
                Muted("研究关着时不会联网。目录只有真正进入才标已扫描。不扫描其他应用的 /data/user/0，也不提供未授权强制删除。")
                Muted(Copy.NOT_FULL_SCAN)
            }
        }
    }
}

@Composable
private fun PermRowCard(title: String, body: String, chip: String, tone: Tone, action: String, onAction: () -> Unit) {
    SectionCard {
        Text(title, fontWeight = FontWeight.SemiBold)
        StatusChip(chip, tone)
        Muted(body)
        OutlinedButton(onClick = onAction, modifier = Modifier.fillMaxWidth()) { Text(action) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(state: Snapshot, onCancel: () -> Unit, onDone: () -> Unit, onStart: () -> Unit) {
    BackHandler { }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(if (state.running) "正在分析" else "分析步骤") })
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.running) LinearProgressIndicator(Modifier.fillMaxWidth())
            Muted("这一页没有返回箭头。可以取消，取消后保留已经完成的部分。")
            if (!state.running && state.steps.isEmpty()) {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("开始扫描") }
            }
            state.steps.forEach { step ->
                SectionCard {
                    Text(step.title, fontWeight = FontWeight.SemiBold)
                    Text(
                        when (step.mark) {
                            StepMark.PENDING -> "等待"
                            StepMark.RUNNING -> "进行中"
                            StepMark.DONE -> "已完成"
                            StepMark.SKIPPED -> "已跳过"
                            StepMark.FAILED -> "未完成"
                        },
                    )
                    Muted(step.detail)
                }
            }
            if (state.running) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            } else if (state.steps.isNotEmpty()) {
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("查看总览") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(onSkip: () -> Unit, onScan: () -> Unit, vm: AppViewModel) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("开始之前") })
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("看清占用，分级清理，读懂权限清单。", style = androidx.compose.material3.MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Muted("不能读其他应用的私有目录，也不能做安全鉴定。已授予敏感权限不是滥用。")
            SectionCard {
                Text("1  使用情况访问", fontWeight = FontWeight.SemiBold)
                Muted("不给的话，应用大小只是安装包估计。这不是普通弹窗，要去系统设置打开。")
                TextButton(onClick = { Intents.safeStart(context, Intents.usage(context), "没能打开使用情况设置。") }) { Text("前往系统设置") }
            }
            SectionCard {
                Text("2  照片、视频和音频", fontWeight = FontWeight.SemiBold)
                Muted("拒绝后，对应分类显示需授权后分析，应用占用仍然可用。如果只允许部分项目，不会说成全部媒体。")
            }
            SectionCard {
                Text("3  所有文件访问（可选）", fontWeight = FontWeight.SemiBold)
                Muted("可以跳过。跳过后用你选择的文件夹来看文档和下载，不会反复逼你打开。")
                TextButton(onClick = { Intents.safeStart(context, Intents.allFiles(context), "没能打开所有文件访问设置。") }) { Text("前往系统设置") }
            }
            SectionCard {
                Text("Shizuku（可选，可跳过）", fontWeight = FontWeight.SemiBold)
                Muted("不装也能完成上面的分析。本应用不内置安装包，只打开官方说明。")
                TextButton(onClick = { Intents.safeStart(context, Intents.view("https://shizuku.rikka.app/guide/setup/"), "没能打开浏览器。") }) {
                    Text("打开官方说明")
                }
            }
            Button(
                onClick = { vm.finishOnboarding(); onScan() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("先扫描可访问的内容") }
            OutlinedButton(
                onClick = { vm.finishOnboarding(); onSkip() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("稍后再说") }
        }
    }
}
