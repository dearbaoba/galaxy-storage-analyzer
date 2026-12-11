package com.dearbaoba.phonestorageanalyzer

import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class Scanner(
    private val context: Context,
    private val prefs: Prefs,
) {
    private val permCache = ConcurrentHashMap<String, Result<PermissionInfo?>>()
    private val labelCache = ConcurrentHashMap<String, String>()
    suspend fun run(seed: Snapshot, onUpdate: (Snapshot) -> Unit) {
        withContext(Dispatchers.IO) {
            val notes = mutableListOf<String>()
            notes += Copy.MAIN_USER
            val usage = Access.usageGranted(context)
            val visual = Access.visual(context)
            val audio = Access.audioGranted(context)
            val mes = Access.mesGranted()
            val shizuku = Access.shizuku(context, prefs.shizukuWasConnected)
            if (shizuku == ShizukuKind.CONNECTED) prefs.shizukuWasConnected = true
            val visibilityIncomplete = !BuildConfig.FULL_VIS
            if (visibilityIncomplete) notes += Copy.LIST_MAYBE_INCOMPLETE
            if (visual == VisualAccess.PARTIAL) notes += "仅分析你选择的项目，${Copy.NOT_ALL_MEDIA}"
            if (visual == VisualAccess.NONE) notes += "图片和视频${Copy.NEED_AUTH}"
            if (!audio) notes += "音频${Copy.NEED_AUTH}"
            if (!usage) notes += "未授予使用情况访问，应用大小仅为安装包估计。"
            if (!mes && prefs.safUris.isEmpty()) notes += "文档和下载不完整：未开启所有文件访问，也未选择文件夹。"
            if (shizuku == ShizukuKind.DISCONNECTED) {
                notes += "Shizuku 已断开，已回到常规权限模型。曾经扫到的目录改为「不可用（Shizuku 已断开）」，旧大小作废。从未扫描成功的仍为「无法访问」。"
            }
            if (secureFolderPresent()) {
                notes += "检测到安全文件夹相关组件。安全文件夹、双开和工作资料不在范围内，本应用不越权扫描。"
            }

            var snap = seed.copy(
                running = true,
                cancelled = false,
                scanned = false,
                usageGranted = usage,
                visual = visual,
                audioGranted = audio,
                mesGranted = mes,
                safCount = prefs.safUris.size,
                shizuku = shizuku,
                visibilityIncomplete = visibilityIncomplete,
                researchEnabled = prefs.researchEnabled,
                themeMode = prefs.themeMode,
                onboardingDone = prefs.onboardingDone,
                notes = notes.toList(),
                steps = listOf(
                    ScanStep("vol", "容量", "等待", StepMark.PENDING),
                    ScanStep("apps", "应用", "等待", StepMark.PENDING),
                    ScanStep("media", "媒体", "等待", StepMark.PENDING),
                    ScanStep("trees", "已授权目录", "等待", StepMark.PENDING),
                    ScanStep("shizuku", "Shizuku（可选）", Access.scanPhrase(shizuku), StepMark.PENDING),
                ),
                message = null,
            )
            onUpdate(snap)

            snap = step(snap, "vol", StepMark.RUNNING, "正在读取主存储卷")
            onUpdate(snap)
            val volumes = readVolumes()
            val primary = volumes.firstOrNull { it.primary } ?: volumes.firstOrNull()
            if (primary == null) notes += "无法读取存储容量（设备卷不可用）。"
            snap = step(
                snap,
                "vol",
                if (primary == null) StepMark.FAILED else StepMark.DONE,
                if (primary == null) "无法读取存储容量" else "已读到主卷",
            ).copy(volumes = volumes, volumeError = if (primary == null) "无法读取存储容量（设备卷不可用）。" else null)
            onUpdate(snap)

            coroutineContext.ensureActive()
            snap = step(snap, "apps", StepMark.RUNNING, "正在列出可见应用")
            onUpdate(snap)
            val appsResult = withTimeoutOrNull(90_000) { loadApps(usage, shizuku == ShizukuKind.CONNECTED) }
            val apps: List<AppRow>
            val appsDetail: String
            val appsMark: StepMark
            if (appsResult == null) {
                apps = snap.apps
                appsDetail = "应用扫描超过 90 秒，已保留已完成部分"
                appsMark = StepMark.FAILED
                notes += appsDetail
            } else {
                apps = appsResult
                appsDetail = "可见应用 ${apps.size} 个"
                appsMark = StepMark.DONE
            }
            snap = step(snap, "apps", appsMark, appsDetail).copy(apps = apps)
            onUpdate(snap)

            coroutineContext.ensureActive()
            snap = step(snap, "media", StepMark.RUNNING, "正在统计已授权媒体")
            onUpdate(snap)
            val bundle = coroutineScope {
                val imagesD = async { if (visual == VisualAccess.NONE) null else sumMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI) }
                val videosD = async { if (visual == VisualAccess.NONE) null else sumMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI) }
                val audiosD = async { if (!audio) null else sumMedia(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI) }
                val imageItemsD = async { if (visual == VisualAccess.NONE) emptyList() else topMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image") }
                val videoItemsD = async { if (visual == VisualAccess.NONE) emptyList() else topMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video") }
                val audioItemsD = async { if (!audio) emptyList() else topMedia(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "audio") }
                val extraD = async { extraFiles(visual) }
                val trashD = async { trashItems() }
                val treeD = async { readNonMedia(mes) }
                val foldersD = async { scanFolders() }
                MediaBundle(
                    imagesD.await(),
                    videosD.await(),
                    audiosD.await(),
                    imageItemsD.await(),
                    videoItemsD.await(),
                    audioItemsD.await(),
                    extraD.await(),
                    trashD.await(),
                    treeD.await(),
                    foldersD.await(),
                )
            }
            val images = bundle.images
            val videos = bundle.videos
            val audios = bundle.audios
            val imageItems = bundle.imageItems
            val videoItems = bundle.videoItems
            val audioItems = bundle.audioItems
            val extraItems = bundle.extraItems
            val tree = bundle.tree
            val folders = bundle.folders
            val mediaNote = when (visual) {
                VisualAccess.NONE -> "未授予，没有把 0 写成全部媒体"
                VisualAccess.PARTIAL -> "仅已授权项目，${Copy.NOT_ALL_MEDIA}"
                VisualAccess.FULL -> "已授权的图片与视频"
            }
            snap = step(snap, "media", StepMark.DONE, mediaNote)
            onUpdate(snap)

            coroutineContext.ensureActive()
            snap = step(
                snap,
                "trees",
                if (tree.incomplete && tree.downloads == null && tree.documents == null) StepMark.SKIPPED else StepMark.DONE,
                tree.detail,
            )
            onUpdate(snap)

            val shizukuNow = Access.shizuku(context, prefs.shizukuWasConnected)
            val privilege = Privilege(context)
            val shellUid = if (shizukuNow == ShizukuKind.CONNECTED) privilege.shellUid() else null
            if (shellUid == 0) notes += "Shizuku 当前以 root 运行。仍不扫描 /data/user/0/<其他包>。"
            snap = step(
                snap,
                "shizuku",
                StepMark.RUNNING,
                if (shizukuNow == ShizukuKind.CONNECTED) Copy.CONNECTED_RUNNING else Access.scanPhrase(shizukuNow),
            ).copy(shizuku = shizukuNow, shellUid = shellUid)
            onUpdate(snap)
            val enriched = if (shizukuNow == ShizukuKind.CONNECTED) {
                probeExternalDirs(apps, privilege)
            } else {
                apps
            }
            val shizukuDetail = when (shizukuNow) {
                ShizukuKind.CONNECTED -> {
                    val ok = enriched.sumOf { row -> row.directories.count { it.viaShizuku && it.state == DirState.SCANNED } }
                    "已连接，已完成。成功进入 $ok 个 data/obb 目录才标已扫描，其余为无法访问。不扫描 /data/user/0。大小不加入总览。"
                }
                ShizukuKind.INSTALLED_NOT_STARTED -> "Shizuku 未启动。这不是必装，其余结果仍然保留。"
                ShizukuKind.DISCONNECTED -> "服务已断开。曾经扫到的目录已作废旧大小。其余结果仍然保留。"
                ShizukuKind.UNAUTHORIZED -> "Binder 可用，但尚未授权给本应用。这不是必装。"
                ShizukuKind.NOT_INSTALLED -> "未安装。这不是必装，扫描不会因此停止。"
            }
            snap = step(snap, "shizuku", if (shizukuNow == ShizukuKind.CONNECTED) StepMark.DONE else StepMark.SKIPPED, shizukuDetail)
                .copy(shizuku = shizukuNow, shellUid = shellUid, apps = enriched)
            onUpdate(snap)
            val appsFinal = enriched

            val used = primary?.let { (it.total - it.free).coerceAtLeast(0) }
            val appBytes = if (usage) appsFinal.mapNotNull { it.totalBytes }.sum() else appsFinal.mapNotNull { it.estimateApkBytes }.sum()
            val appCountForCat = appsFinal.size
            val explained = listOfNotNull(
                if (appsFinal.isEmpty()) null else appBytes,
                images?.first,
                videos?.first,
                audios?.first,
                tree.documents,
                tree.downloads,
                tree.other,
            ).sum()
            val system = if (used == null) null else (used - explained).coerceAtLeast(0)
            if (used != null && explained > used) {
                notes += "分类口径之和高于已用空间，系统与不可访问按 0 计，避免把差额写成可清理。"
            }
            val partial = visual == VisualAccess.PARTIAL
            val categories = listOf(
                CategoryStat(
                    "apps", "应用", if (appsFinal.isEmpty()) null else appBytes, appCountForCat, !usage,
                    if (!usage) "安装包估计，不含数据与缓存。${Copy.ESTIMATE_NE_SCAN}"
                    else "合计为应用体 + 用户数据（数据已含缓存，缓存不二次加总）",
                ),
                CategoryStat(
                    "images", "图片", images?.first, images?.second, false,
                    if (visual == VisualAccess.NONE) Copy.NEED_AUTH else if (partial) "仅已授权项目，${Copy.NOT_ALL_MEDIA}" else "媒体库",
                ),
                CategoryStat(
                    "videos", "视频", videos?.first, videos?.second, false,
                    if (visual == VisualAccess.NONE) Copy.NEED_AUTH else if (partial) "仅已授权项目，${Copy.NOT_ALL_MEDIA}" else "媒体库",
                ),
                CategoryStat(
                    "audio", "音频", audios?.first, audios?.second, false,
                    if (!audio) Copy.NEED_AUTH else "媒体库",
                ),
                CategoryStat("docs", "文档", tree.documents, tree.documentCount, false, tree.docNote),
                CategoryStat("downs", "下载", tree.downloads, tree.downloadCount, false, tree.downNote),
                CategoryStat("other", "其他可见文件", tree.other, tree.otherCount, false, tree.otherNote),
                CategoryStat(
                    "system", "系统与不可访问", system, null, true,
                    "估计值，非逐文件统计。${Copy.ESTIMATE_NE_SCAN}。不是可清理项。",
                ),
            )

            val files = (imageItems + videoItems + audioItems + tree.files + bundle.trash + extraItems)
                .map { item -> if (isTrash(item.relativePath)) item.copy(bucket = "trash") else item }
                .distinctBy { fileIdentity(it) }
                .sortedByDescending { it.bytes }
            val suggestions = buildSuggestions(appsFinal, files, system)
            val userApps = appsFinal.count { !it.isSystem }
            val sensitive = appsFinal.sumOf { it.grantedSensitive }
            snap = snap.copy(
                running = false,
                scanned = true,
                scannedAt = System.currentTimeMillis(),
                categories = categories,
                files = files,
                folders = folders,
                suggestions = suggestions,
                notes = notes.distinct(),
                userAppCount = userApps,
                sensitiveGranted = sensitive,
                safeSuggestBytes = suggestions.filter { it.level == Level.SAFE }.mapNotNull { it.bytes }.sum(),
                cautionBytes = suggestions.filter { it.level == Level.CAUTION }.mapNotNull { it.bytes }.sum(),
                apps = appsFinal.sortedByDescending { it.totalBytes ?: it.estimateApkBytes ?: 0L },
            )
            onUpdate(snap)
            Log.i("PSA", "scan done apps=${appsFinal.size} sensitive=$sensitive")
        }
    }

    private fun step(snap: Snapshot, id: String, mark: StepMark, detail: String): Snapshot {
        return snap.copy(
            steps = snap.steps.map { if (it.id == id) it.copy(mark = mark, detail = detail) else it },
        )
    }

    private fun readVolumes(): List<VolumeStat> {
        val sm = context.getSystemService(StorageManager::class.java) ?: return emptyList()
        val stats = context.getSystemService(StorageStatsManager::class.java) ?: return emptyList()
        val out = mutableListOf<VolumeStat>()
        val volumes = try {
            sm.storageVolumes
        } catch (_: Throwable) {
            emptyList()
        }
        if (volumes.isEmpty()) {
            try {
                val total = stats.getTotalBytes(StorageManager.UUID_DEFAULT)
                val free = stats.getFreeBytes(StorageManager.UUID_DEFAULT)
                out += VolumeStat("主存储", total, free, true)
            } catch (_: Throwable) {
            }
            return out
        }
        for (vol in volumes) {
            val uuid = vol.uuid?.let {
                try {
                    UUID.fromString(it)
                } catch (_: Throwable) {
                    null
                }
            } ?: if (vol.isPrimary) StorageManager.UUID_DEFAULT else null
            if (uuid == null) continue
            try {
                val total = stats.getTotalBytes(uuid)
                val free = stats.getFreeBytes(uuid)
                val label = vol.getDescription(context)?.toString()?.ifBlank { null } ?: if (vol.isPrimary) "主存储" else "其他卷"
                out += VolumeStat(label, total, free, vol.isPrimary)
            } catch (_: Throwable) {
            }
        }
        return out.distinctBy { it.label + it.primary }
    }

    private suspend fun loadApps(usage: Boolean, connected: Boolean): List<AppRow> = coroutineScope {
        permCache.clear()
        labelCache.clear()
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val installed = try {
            pm.getInstalledApplications(0)
        } catch (_: Throwable) {
            emptyList()
        }
        val gate = Semaphore(8)
        val used = usageMap()
        installed.map { ai ->
            async {
                gate.withPermit {
                    coroutineContext.ensureActive()
                    readApp(pm, ai, usage, connected, used[ai.packageName])
                }
            }
        }.awaitAll()
    }

    private fun usageMap(): Map<String, Pair<Long, Long>> {
        if (!Access.usageGranted(context)) return emptyMap()
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val end = System.currentTimeMillis()
        val start = end - 365L * 86_400_000L
        val rows = try {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, start, end)
        } catch (_: Throwable) {
            null
        } ?: return emptyMap()
        val out = HashMap<String, Pair<Long, Long>>()
        for (row in rows) {
            val pkg = row.packageName ?: continue
            val prev = out[pkg]
            val last = maxOf(prev?.first ?: 0L, row.lastTimeUsed)
            val foreground = (prev?.second ?: 0L) + row.totalTimeInForeground
            out[pkg] = last to foreground
        }
        return out
    }

    private fun readApp(
        pm: PackageManager,
        ai: ApplicationInfo,
        usage: Boolean,
        connected: Boolean,
        used: Pair<Long, Long>?,
    ): AppRow {
        val pkg = ai.packageName
        val label = try {
            ai.loadLabel(pm).toString()
        } catch (_: Throwable) {
            pkg
        }
        val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        val pi = try {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (_: Throwable) {
            null
        }
        val versionName = pi?.versionName ?: "—"
        val versionCode = if (pi != null) {
            pi.longVersionCode
        } else 0L
        var appBytes: Long? = null
        var dataBytes: Long? = null
        var cacheBytes: Long? = null
        var failed = false
        var appByteDetail: String? = null
        if (usage) {
            try {
                val ssm = context.getSystemService(StorageStatsManager::class.java)
                val user = android.os.UserHandle.getUserHandleForUid(ai.uid)
                val stats = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, user)
                appBytes = stats.appBytes
                dataBytes = stats.dataBytes
                cacheBytes = stats.cacheBytes
                appByteDetail = byteDetail(stats)
            } catch (_: Throwable) {
                failed = true
            }
        }
        val userData = if (dataBytes != null && cacheBytes != null) {
            (dataBytes - cacheBytes).coerceAtLeast(0)
        } else null
        val total = if (appBytes != null && dataBytes != null) appBytes + dataBytes else null
        val estimate = apkBytes(ai)
        val perms = permissionsOf(pm, pi)
        val sensitiveGranted = perms.count { it.sensitive && it.granted }
        val sensitiveMissing = perms.count { it.sensitive && !it.granted }
        val signatureCount = signatureCount(pm, pi)
        val installer = installerOf(pm, pkg)
        val canUninstall = !isSystem
        val enabled = try {
            val setting = pm.getApplicationEnabledSetting(pkg)
            setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
                setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER &&
                setting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
        } catch (_: Throwable) {
            true
        }
        return AppRow(
            packageName = pkg,
            label = label,
            isSystem = isSystem,
            versionName = versionName,
            versionCode = versionCode,
            hasUsageStats = usage && !failed && total != null,
            appBytes = appBytes,
            userDataBytes = userData,
            cacheBytes = cacheBytes,
            totalBytes = total,
            estimateApkBytes = estimate,
            grantedSensitive = sensitiveGranted,
            declaredNotGrantedSensitive = sensitiveMissing,
            installerPackage = installer.first,
            installerLabel = installer.second,
            canUninstall = canUninstall,
            statsFailed = failed,
            permissions = perms,
            signaturePermCount = signatureCount,
            directories = directoriesFor(pkg, label, connected),
            appByteDetail = appByteDetail,
            installedAt = pi?.firstInstallTime ?: 0L,
            lastUsedAt = used?.first ?: 0L,
            foregroundMs = used?.second ?: 0L,
            enabled = enabled,
            appCategory = ai.category,
        )
    }

    private fun apkBytes(ai: ApplicationInfo): Long {
        var n = fileLen(ai.sourceDir)
        ai.splitSourceDirs?.forEach { n += fileLen(it) }
        return n
    }

    private fun fileLen(path: String?): Long {
        if (path.isNullOrBlank()) return 0L
        return try {
            File(path).length()
        } catch (_: Throwable) {
            0L
        }
    }

    private fun permissionsOf(pm: PackageManager, pi: PackageInfo?): List<PermRow> {
        if (pi == null) return emptyList()
        val names = pi.requestedPermissions ?: return emptyList()
        val flags = pi.requestedPermissionsFlags ?: IntArray(names.size)
        val out = ArrayList<PermRow>()
        for (i in names.indices) {
            val name = names[i]
            val granted = i < flags.size && (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
            val info = permInfo(pm, name)
            val base = when {
                info == null -> -1
                else -> try {
                    info.getProtection()
                } catch (_: Throwable) {
                    info.protection and PermissionInfo.PROTECTION_MASK_BASE
                }
            }
            val special = name in SPECIAL
            val known = name in KNOWN_DANGEROUS
            val dangerous = base == PermissionInfo.PROTECTION_DANGEROUS || (known && base != PermissionInfo.PROTECTION_SIGNATURE)
            if (!dangerous && !special) continue
            val label = try {
                info?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() && it != name }
            } catch (_: Throwable) {
                null
            } ?: zhPerm(name)
            val desc = try {
                info?.loadDescription(pm)?.toString()?.takeIf { it.isNotBlank() }
            } catch (_: Throwable) {
                null
            } ?: "系统未提供说明。"
            out += PermRow(
                name = name,
                label = label,
                description = desc,
                granted = granted,
                sensitive = true,
                group = groupOf(name),
            )
        }
        return out.sortedWith(compareByDescending<PermRow> { it.granted }.thenBy { it.group })
    }

    private fun signatureCount(pm: PackageManager, pi: PackageInfo?): Int {
        if (pi == null) return 0
        val names = pi.requestedPermissions ?: return 0
        var n = 0
        for (name in names) {
            val info = permInfo(pm, name) ?: continue
            val base = info.protection and PermissionInfo.PROTECTION_MASK_BASE
            if (base == PermissionInfo.PROTECTION_SIGNATURE) n++
        }
        return n
    }

    private fun installerOf(pm: PackageManager, pkg: String): Pair<String?, String?> {
        return try {
            val info = pm.getInstallSourceInfo(pkg)
            val source = info.installingPackageName ?: info.initiatingPackageName
            val label = if (source == null) {
                null
            } else {
                labelCache.computeIfAbsent(source) {
                    try {
                        pm.getApplicationLabel(pm.getApplicationInfo(source, 0)).toString()
                    } catch (_: Throwable) {
                        source
                    }
                }
            }
            source to label
        } catch (_: Throwable) {
            null to null
        }
    }

    private fun directoriesFor(pkg: String, label: String, connected: Boolean): List<DirRow> {
        val mediaPath = "/storage/emulated/0/Android/media/$pkg"
        val media = probeMedia(mediaPath)
        val keys = prefs.scannedKeys()
        fun external(title: String, key: String): DirRow {
            val remembered = keys.contains("$pkg|$key")
            val dead = !connected && remembered
            return DirRow(
                title = title,
                path = "Android/$key/$pkg",
                reason = if (dead) {
                    "曾经扫到，现已断开。旧大小作废。"
                } else {
                    "还没有成功进入这个目录。不给大小，不用「仅知道路径」，也不写估计值。"
                },
                source = if (dead) "上次 Shizuku 列举" else "约定路径",
                state = if (dead) DirState.SHIZUKU_DEAD else DirState.INACCESSIBLE,
                bytes = null,
                overlapNote = null,
                viaShizuku = dead,
            )
        }
        return listOf(
            external("Android/data", "data"),
            external("Android/obb", "obb"),
            DirRow(
                title = "Android/media",
                path = "Android/media/$pkg",
                reason = media.second,
                source = "本机探测",
                state = if (media.first != null) DirState.SCANNED else DirState.INACCESSIBLE,
                bytes = media.first,
                overlapNote = if (media.first != null) "可能已计入上方用户数据或缓存。此处不加入总览，避免重复加总。" else null,
            ),
            DirRow(
                title = "应用私有数据",
                path = "/data/user/0/$pkg",
                reason = "默认不扫描其他应用私有目录，即使 Shizuku 以 root 启动也不扫描。",
                source = "产品红线",
                state = DirState.INACCESSIBLE,
                bytes = null,
                overlapNote = null,
            ),
        ) + customDirs(pkg, label)
    }

    private fun customDirs(pkg: String, label: String): List<DirRow> {
        val found = LinkedHashMap<String, String>()
        fun add(path: String) {
            val real = realDir(path) ?: return
            found.putIfAbsent(real.lowercase(), real)
        }
        knownSharedDirs[pkg].orEmpty().forEach { add(it) }
        val tokens = tokensFor(pkg, label)
        val roots = listOf(
            "/storage/emulated/0/Pictures",
            "/storage/emulated/0/Download",
            "/storage/emulated/0/Movies",
            "/storage/emulated/0/DCIM",
            "/storage/emulated/0/Documents",
            "/storage/emulated/0/tencent",
            "/storage/emulated/0/Android/media",
        )
        for (root in roots) {
            val kids = try {
                File(root).listFiles()
            } catch (_: Throwable) {
                null
            } ?: continue
            for (kid in kids) {
                if (!kid.isDirectory) continue
                if (kid.name.equals(pkg, ignoreCase = true) && root.endsWith("/Android/media")) continue
                if (tokens.any { token -> kid.name.contains(token, ignoreCase = true) }) add(kid.absolutePath)
            }
        }
        if (found.isEmpty()) {
            return listOf(
                DirRow(
                    title = "自定义目录",
                    path = "没有发现与「$label」对应的共享文件夹",
                    reason = "只列出实际存在、名称对得上的目录，例如图片或下载文件夹。不会编造路径。",
                    source = "本机探测",
                    state = DirState.INACCESSIBLE,
                    bytes = null,
                    overlapNote = null,
                ),
            )
        }
        return found.values.take(6).map { path ->
            val measured = probeMedia(path)
            val readable = measured.first != null
            DirRow(
                title = File(path).name,
                path = path.removePrefix("/storage/emulated/0/"),
                reason = if (readable) measured.second else "文件夹在，但当前权限读不进去。不是估计值。",
                source = "本机探测",
                state = if (readable) DirState.SCANNED else DirState.PATH_ONLY,
                bytes = measured.first,
                overlapNote = if (readable) "可能与上方媒体统计重叠。此处不加入总览。" else null,
            )
        }
    }

    private fun realDir(path: String): String? {
        val file = File(path)
        val parent = file.parentFile ?: return if (file.isDirectory) file.absolutePath else null
        val kids = try {
            parent.listFiles()
        } catch (_: Throwable) {
            null
        }
        val actual = kids?.firstOrNull { it.isDirectory && it.name.equals(file.name, ignoreCase = true) }
        return actual?.absolutePath
    }

    private fun tokensFor(pkg: String, label: String): List<String> {
        val raw = mutableListOf<String>()
        if (label.length >= 2 && label != "系统" && !label.all { it.isDigit() }) raw += label
        pkg.split('.').forEach { part ->
            if (part.length >= 4 && part !in GENERIC_TOKENS) raw += part
        }
        return raw.distinct()
    }

    private suspend fun probeExternalDirs(apps: List<AppRow>, privilege: Privilege): List<AppRow> {
        val raw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { privilege.measureExternal() }
        if (raw.isNullOrBlank() || raw.startsWith("ERR")) return apps
        val sizes = HashMap<String, Long>()
        for (line in raw.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size != 3) continue
            val bytes = parts[1].toLongOrNull() ?: continue
            sizes["${parts[2]}|${parts[0]}"] = bytes
        }
        val keys = prefs.scannedKeys().toMutableSet()
        val out = ArrayList<AppRow>(apps.size)
        for (app in apps) {
            coroutineContext.ensureActive()
            if (app.isSystem) {
                out += app
                continue
            }
            out += app.copy(
                directories = app.directories.map { row ->
                    val kind = when (row.title) {
                        "Android/data" -> "data"
                        "Android/obb" -> "obb"
                        else -> null
                    }
                    if (kind == null) {
                        row
                    } else {
                        val key = "${app.packageName}|$kind"
                        val bytes = sizes[key]
                        if (bytes == null) {
                            applyMeasure(row, Measure.Denied("目录不存在或无法进入"), key, keys)
                        } else {
                            applyMeasure(row, Measure.Scanned(bytes), key, keys)
                        }
                    }
                },
            )
        }
        prefs.replaceScannedKeys(keys)
        return out
    }

    private fun applyMeasure(row: DirRow, measure: Measure, key: String, keys: MutableSet<String>): DirRow {
        return when (measure) {
            is Measure.Scanned -> {
                keys += key
                row.copy(
                    state = DirState.SCANNED,
                    bytes = measure.bytes,
                    viaShizuku = true,
                    source = "Shizuku 用户服务列举",
                    reason = "已进入目录并合计大小。这是共享存储上的专属目录，不是私有数据解密，也不代表已扫描整机。",
                    overlapNote = "可能已计入上方用户数据或应用体。此处不加入总览。",
                )
            }
            is Measure.Denied -> {
                keys -= key
                row.copy(
                    state = DirState.INACCESSIBLE,
                    bytes = null,
                    viaShizuku = false,
                    source = "Shizuku 探测",
                    reason = "探测结果：${measure.why}。未标已扫描，不给大小，也不写估计值。",
                    overlapNote = null,
                )
            }
        }
    }

    private fun byteDetail(stats: android.app.usage.StorageStats): String? {
        val method = try {
            android.app.usage.StorageStats::class.java.getMethod("getAppBytesByDataType", Int::class.javaPrimitiveType)
        } catch (_: Throwable) {
            return null
        }
        val types = listOf(3 to "APK", 5 to "lib", 0 to "dexopt", 1 to "reference profile", 2 to "current profile", 4 to "dm")
        val parts = mutableListOf<String>()
        for ((id, name) in types) {
            val n = try {
                method.invoke(stats, id) as Long
            } catch (_: Throwable) {
                continue
            }
            if (n > 0) parts += "$name ${formatBytes(n)}"
        }
        return parts.joinToString(" · ").ifBlank { null }
    }

    private fun secureFolderPresent(): Boolean {
        val pm = context.packageManager
        val names = listOf(
            "com.samsung.knox.securefolder",
            "com.samsung.android.knox.containercore",
        )
        return names.any { name ->
            try {
                pm.getPackageInfo(name, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun probeMedia(path: String): Pair<Long?, String> {
        return try {
            val dir = File(path)
            if (!dir.isDirectory || !dir.canRead()) {
                null to "未能进入该目录，标为无法访问，不填写大小。"
            } else {
                var bytes = 0L
                var n = 0
                val walk = dir.walkTopDown().maxDepth(4)
                for (f in walk) {
                    if (n > 4000) break
                    if (f.isFile) {
                        bytes += f.length()
                        n++
                    }
                }
                bytes to "已进入目录并合计可见文件。不是整机扫描。"
            }
        } catch (_: Throwable) {
            null to "探测失败，标为无法访问。"
        }
    }

    private fun sumMedia(uri: Uri): Pair<Long, Int>? {
        val cols = arrayOf(MediaStore.MediaColumns.SIZE)
        return try {
            context.contentResolver.query(uri, cols, pendingTrash(), null, null)?.use { c ->
                var bytes = 0L
                var n = 0
                val idx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                while (c.moveToNext()) {
                    bytes += c.getLong(idx)
                    n++
                }
                bytes to n
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun topMedia(uri: Uri, bucket: String): List<FileItem> {
        val cols = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        return try {
            context.contentResolver.query(uri, cols, pendingTrash(), null, "${MediaStore.MediaColumns.SIZE} DESC")?.use { c ->
                val out = ArrayList<FileItem>()
                val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val rel = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                while (c.moveToNext() && out.size < 80) {
                    val itemId = c.getLong(id)
                    out += FileItem(
                        uri = Uri.withAppendedPath(uri, itemId.toString()).toString(),
                        name = c.getString(name) ?: "未命名",
                        bytes = c.getLong(size),
                        mime = c.getString(mime) ?: "",
                        bucket = bucket,
                        relativePath = c.getString(rel) ?: "",
                        added = addedMillis(c),
                    )
                }
                out
            } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun extraFiles(visual: VisualAccess): List<FileItem> {
        val out = ArrayList<FileItem>()
        if (visual != VisualAccess.NONE) {
            val rel = MediaStore.MediaColumns.RELATIVE_PATH
            val name = MediaStore.MediaColumns.DISPLAY_NAME
            val sel = "$rel LIKE ? OR $rel LIKE ? OR $rel LIKE ? OR $name LIKE ?"
            out += queryFiles(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "shot",
                sel,
                arrayOf("%Screenshot%", "%截屏%", "%截图%", "%Screenshot%"),
            )
        }
        val apk = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        out += queryFiles(MediaStore.Files.getContentUri("external"), "apk", apk, arrayOf("%.apk"))
        out += queryFiles(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "apk", apk, arrayOf("%.apk"))
        return out
    }

    private fun queryFiles(uri: Uri, bucket: String, selection: String, args: Array<String>): List<FileItem> {
        val cols = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        return try {
            context.contentResolver.query(
                uri,
                cols,
                "(${pendingTrash()}) AND ($selection)",
                args,
                "${MediaStore.MediaColumns.SIZE} DESC",
            )?.use { c ->
                val out = ArrayList<FileItem>()
                val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val rel = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                while (c.moveToNext() && out.size < 80) {
                    out += FileItem(
                        uri = Uri.withAppendedPath(uri, c.getLong(id).toString()).toString(),
                        name = c.getString(name) ?: "未命名",
                        bytes = c.getLong(size),
                        mime = c.getString(mime) ?: "",
                        bucket = bucket,
                        relativePath = c.getString(rel) ?: "",
                        added = addedMillis(c),
                    )
                }
                out
            } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private data class MediaBundle(
        val images: Pair<Long, Int>?,
        val videos: Pair<Long, Int>?,
        val audios: Pair<Long, Int>?,
        val imageItems: List<FileItem>,
        val videoItems: List<FileItem>,
        val audioItems: List<FileItem>,
        val extraItems: List<FileItem>,
        val trash: List<FileItem>,
        val tree: TreeResult,
        val folders: List<FolderStat>,
    )

    private fun permInfo(pm: PackageManager, name: String): PermissionInfo? {
        return permCache.computeIfAbsent(name) {
            try {
                kotlin.Result.success(pm.getPermissionInfo(name, 0))
            } catch (_: Throwable) {
                kotlin.Result.success(null)
            }
        }.getOrNull()
    }

    private suspend fun scanFolders(): List<FolderStat> = coroutineScope {
        val root = File("/storage/emulated/0")
        if (!root.isDirectory) {
            return@coroutineScope listOf(FolderStat("内部存储", root.path, null, null, "读不到内部存储这一层。"))
        }
        val children = root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
        if (children.isEmpty()) {
            return@coroutineScope listOf(FolderStat("内部存储", root.path, null, null, "这一层没有列出目录。没有所有文件访问时，系统可能不让看。"))
        }
        val gate = Semaphore(4)
        children.map { dir ->
            async {
                gate.withPermit {
                    if (dir.name == "Android") androidFolder(dir) else duOne(dir)
                }
            }
        }.awaitAll().sortedByDescending { it.bytes ?: -1L }
    }

    private fun androidFolder(dir: File): FolderStat {
        val kids = dir.listFiles()?.filter { it.isDirectory && it.name != "data" && it.name != "obb" }.orEmpty()
        if (kids.isEmpty()) {
            return FolderStat("Android", dir.path, null, null, "不含 Android/data 和 obb。没有其他可读子目录，不把进不去写成 0。")
        }
        var bytes = 0L
        var any = false
        for (kid in kids) {
            val part = runDu(kid) ?: continue
            bytes += part
            any = true
        }
        return if (!any) {
            FolderStat("Android", dir.path, null, null, "不含 Android/data 和 obb，其余子目录没有读到大小。")
        } else {
            FolderStat("Android", dir.path, bytes, null, "不含 Android/data 和 obb。块大小统计，可能略大于实际字节。")
        }
    }

    private fun duOne(dir: File): FolderStat {
        val bytes = runDu(dir)
        if (bytes != null) {
            return FolderStat(dir.name, dir.path, bytes, null, "系统 du 的可读大小。进不去的子目录没算。按 1 KB 块，可能略大。")
        }
        val kids = dir.listFiles()
            ?: return FolderStat(dir.name, dir.path, null, null, "列不出这个目录。")
        var direct = 0L
        var files = 0
        var dirs = 0
        for (child in kids) {
            if (child.isDirectory) dirs++ else {
                direct += child.length()
                files++
            }
        }
        val note = if (dirs > 0) "du 不可用或超时。只加了这一层 $files 个文件，还有 $dirs 个子目录没展开。" else "这一层文件合计。"
        return FolderStat(dir.name, dir.path, direct, files, note)
    }

    private fun runDu(dir: File): Long? {
        val commands = listOf(
            listOf("/system/bin/toybox", "du", "-s", "-k", dir.absolutePath),
            listOf("/system/bin/du", "-s", "-k", dir.absolutePath),
        )
        for (cmd in commands) {
            if (!File(cmd[0]).canExecute()) continue
            try {
                val pb = java.lang.ProcessBuilder()
                pb.command(cmd)
                pb.redirectErrorStream(true)
                val process = pb.start()
                if (!process.waitFor(2500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    continue
                }
                val text = process.inputStream.bufferedReader().readText()
                val line = text.lineSequence().firstOrNull { it.isNotBlank() } ?: continue
                val blocks = line.trim().takeWhile { it.isDigit() }.toLongOrNull() ?: continue
                return blocks * 1024L
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun fileIdentity(item: FileItem): String {
        var path = item.relativePath.replace('\\', '/').trim().lowercase()
        val name = item.name.trim().lowercase()
        if (name.isNotEmpty() && path.endsWith("/$name")) path = path.removeSuffix("/$name")
        path = path.trim('/')
        return "${item.bucket == "trash"}|$name|${item.bytes}|$path"
    }

    private fun addedMillis(c: android.database.Cursor): Long {
        val index = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
        if (index < 0 || c.isNull(index)) return 0L
        val raw = c.getLong(index)
        return if (raw > 10_000_000_000L) raw else raw * 1000L
    }

    private fun pendingTrash(): String {
        val pending = "${MediaStore.MediaColumns.IS_PENDING}=0"
        val rel = MediaStore.MediaColumns.RELATIVE_PATH
        val notBin = "($rel IS NULL OR ($rel NOT LIKE '%.Trash/%' AND $rel NOT LIKE '%.trash/%'))"
        val alive = if (Build.VERSION.SDK_INT >= 30) {
            "$pending AND ${MediaStore.MediaColumns.IS_TRASHED}=0"
        } else pending
        return "$alive AND $notBin"
    }

    private fun trashItems(): List<FileItem> {
        val rel = MediaStore.Files.FileColumns.RELATIVE_PATH
        val uri = MediaStore.Files.getContentUri("external")
        val cols = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            rel,
            MediaStore.Files.FileColumns.DATE_ADDED,
        )
        val sel = "($rel LIKE '%.Trash/%' OR $rel LIKE '%.trash/%') AND ${MediaStore.MediaColumns.SIZE}>0"
        return try {
            context.contentResolver.query(uri, cols, sel, null, "${MediaStore.MediaColumns.SIZE} DESC")?.use { c ->
                val out = ArrayList<FileItem>()
                val id = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val name = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val size = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val mime = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val path = c.getColumnIndexOrThrow(rel)
                while (c.moveToNext() && out.size < 80) {
                    val itemId = c.getLong(id)
                    out += FileItem(
                        uri = Uri.withAppendedPath(uri, itemId.toString()).toString(),
                        name = c.getString(name) ?: "未命名",
                        bytes = c.getLong(size),
                        mime = c.getString(mime) ?: "",
                        bucket = "trash",
                        relativePath = c.getString(path) ?: "",
                        added = addedMillis(c),
                    )
                }
                out
            } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun isTrash(path: String): Boolean {
        val p = path.replace('\\', '/')
        return p.contains("/.Trash/", ignoreCase = true) ||
            p.startsWith(".Trash/", ignoreCase = true) ||
            p.startsWith("Android/.Trash", ignoreCase = true)
    }

    private data class TreeResult(
        val documents: Long?,
        val documentCount: Int?,
        val downloads: Long?,
        val downloadCount: Int?,
        val other: Long?,
        val otherCount: Int?,
        val files: List<FileItem>,
        val incomplete: Boolean,
        val detail: String,
        val docNote: String,
        val downNote: String,
        val otherNote: String,
    )

    private fun readNonMedia(mes: Boolean): TreeResult {
        var docs: Long? = null
        var docN: Int? = null
        var downs: Long? = null
        var downN: Int? = null
        var other: Long? = null
        var otherN: Int? = null
        val files = mutableListOf<FileItem>()
        var incomplete = true
        if (mes) {
            val dl = sumMedia(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            if (dl != null) {
                downs = dl.first
                downN = dl.second
                incomplete = false
            }
            files += topMedia(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "download")
            val grouped = sumFiles()
            if (grouped != null) {
                docs = grouped.docs
                docN = grouped.docN
                other = grouped.other
                otherN = grouped.otherN
                files += grouped.files
                incomplete = false
            }
        }
        val saf = walkSaf()
        if (saf != null) {
            if (downs == null) {
                downs = saf.downloads
                downN = saf.downloadCount
            }
            if (docs == null) {
                docs = saf.documents
                docN = saf.documentCount
            }
            if (other == null) {
                other = saf.other
                otherN = saf.otherCount
            }
            files += saf.files
            incomplete = false
        }
        val detail = when {
            mes -> "已用所有文件访问读取可见的非媒体项。仍不能进入其他应用私有目录。"
            saf != null -> "只统计你授权的文件夹，不是全部下载或文档。"
            else -> "没有所有文件访问，也没有已授权文件夹。不把 0 写成已扫完。"
        }
        val docNote = when {
            docs == null -> "不完整。未把缺失写成 0。"
            mes -> "可见文档。不是全部私有文件。"
            else -> "仅已授权文件夹中的文档。"
        }
        val downNote = when {
            downs == null -> "不完整。未把缺失写成 0。"
            mes -> "系统下载集合中的可见项。"
            else -> "仅已授权文件夹中识别为下载的文件。"
        }
        val otherNote = when {
            other == null -> "不完整。未把缺失写成 0。"
            else -> "已识别、且不属于上面几类的可见文件。"
        }
        return TreeResult(docs, docN, downs, downN, other, otherN, files, incomplete, detail, docNote, downNote, otherNote)
    }

    private data class Grouped(val docs: Long, val docN: Int, val other: Long, val otherN: Int, val files: List<FileItem>)

    private fun sumFiles(): Grouped? {
        val cols = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=${MediaStore.Files.FileColumns.MEDIA_TYPE_NONE}"
        return try {
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                cols,
                sel,
                null,
                "${MediaStore.MediaColumns.SIZE} DESC",
            )?.use { c ->
                var docs = 0L
                var docN = 0
                var other = 0L
                var otherN = 0
                val files = ArrayList<FileItem>()
                val nameI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val mimeI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val relI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH)
                val idI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                var seen = 0
                while (c.moveToNext()) {
                    seen++
                    if (seen > 8000) break
                    val mime = c.getString(mimeI) ?: ""
                    val rel = c.getString(relI) ?: ""
                    val size = c.getLong(sizeI)
                    val isDown = rel.startsWith("Download")
                    val isDoc = !isDown && isDocMime(mime)
                    if (isDown) continue
                    if (isDoc) {
                        docs += size
                        docN++
                    } else {
                        other += size
                        otherN++
                    }
                    if (files.size < 60 && size > 0) {
                        val id = c.getLong(idI)
                        files += FileItem(
                            uri = Uri.withAppendedPath(MediaStore.Files.getContentUri("external"), id.toString()).toString(),
                            name = c.getString(nameI) ?: "未命名",
                            bytes = size,
                            mime = mime,
                            bucket = if (isDoc) "document" else "other",
                            relativePath = rel,
                        )
                    }
                }
                Grouped(docs, docN, other, otherN, files)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun walkSaf(): TreeResult? {
        val trees = prefs.safUris
        if (trees.isEmpty()) return null
        var docs = 0L
        var docN = 0
        var downs = 0L
        var downN = 0
        var other = 0L
        var otherN = 0
        val files = ArrayList<FileItem>()
        var seen = 0
        for (raw in trees) {
            val tree = Uri.parse(raw)
            val root = try {
                DocumentsContract.getTreeDocumentId(tree)
            } catch (_: Throwable) {
                continue
            }
            val stack = ArrayDeque<String>()
            stack.add(root)
            var depthGuard = 0
            while (stack.isNotEmpty() && seen < 4000 && depthGuard < 20000) {
                depthGuard++
                val parent = stack.removeFirst()
                val children = try {
                    DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
                } catch (_: Throwable) {
                    continue
                }
                try {
                    context.contentResolver.query(
                        children,
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_SIZE,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                        ),
                        null,
                        null,
                        null,
                    )?.use { c ->
                        val idI = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameI = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val sizeI = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                        val mimeI = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        while (c.moveToNext() && seen < 4000) {
                            seen++
                            val id = c.getString(idI) ?: continue
                            val mime = c.getString(mimeI) ?: ""
                            val name = c.getString(nameI) ?: "未命名"
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                stack.add(id)
                                continue
                            }
                            val size = c.getLong(sizeI).coerceAtLeast(0)
                            when {
                                mime.startsWith("image") || mime.startsWith("video") || mime.startsWith("audio") -> Unit
                                name.endsWith(".apk", true) || id.contains("Download", true) -> {
                                    downs += size
                                    downN++
                                }
                                isDocMime(mime) || isDocName(name) -> {
                                    docs += size
                                    docN++
                                }
                                else -> {
                                    other += size
                                    otherN++
                                }
                            }
                            if (files.size < 200) {
                                val uri = try {
                                    DocumentsContract.buildDocumentUriUsingTree(tree, id)
                                } catch (_: Throwable) {
                                    null
                                }
                                if (uri != null) {
                                    val shown = Uri.decode(id).substringAfter(':').ifBlank { name }
                                    files += FileItem(uri.toString(), name, size, mime, "saf", shown)
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return TreeResult(
            documents = docs,
            documentCount = docN,
            downloads = downs,
            downloadCount = downN,
            other = other,
            otherCount = otherN,
            files = files,
            incomplete = false,
            detail = "",
            docNote = "",
            downNote = "",
            otherNote = "",
        )
    }

    private fun buildSuggestions(apps: List<AppRow>, files: List<FileItem>, system: Long?): List<Suggestion> {
        val out = ArrayList<Suggestion>()
        val self = apps.find { it.packageName == context.packageName }
        val selfCache = self?.cacheBytes ?: 0L
        if (selfCache > 0) {
            out += Suggestion(
                id = "self-cache",
                level = Level.SAFE,
                title = "本应用缓存",
                reason = "只清除存储分析自己的缓存。不会动其他应用。",
                bytes = selfCache,
                packageName = context.packageName,
                fileUri = null,
            )
        }
        apps.filter { it.packageName != context.packageName && (it.cacheBytes ?: 0) >= 20L * 1024 * 1024 }
            .sortedByDescending { it.cacheBytes }
            .take(6)
            .forEach { app ->
                out += Suggestion(
                    id = "cache-${app.packageName}",
                    level = Level.SAFE,
                    title = "${app.label} 的缓存",
                    reason = "建议到系统设置中清理。本应用不会直接清除其他应用的缓存。",
                    bytes = app.cacheBytes,
                    packageName = app.packageName,
                    fileUri = null,
                )
            }
        files.filter { it.bytes >= 100L * 1024 * 1024 && it.bucket != "download" && it.bucket != "trash" }
            .take(8)
            .forEach { f ->
                out += Suggestion(
                    id = "big-${f.uri}",
                    level = Level.CAUTION,
                    title = f.name,
                    reason = "大文件需要你自己确认。相机原图和文档不会被自动列入安全可清。",
                    bytes = f.bytes,
                    packageName = null,
                    fileUri = f.uri,
                )
            }
        val dupes = files.filter { it.bucket == "download" && it.name.endsWith(".apk", true) }
            .groupBy { it.name + ":" + it.bytes }
            .filter { it.value.size > 1 }
            .flatMap { it.value }
            .take(6)
        dupes.forEach { f ->
            out += Suggestion(
                id = "dup-${f.uri}",
                level = Level.SAFE,
                title = "可能重复的安装包 ${f.name}",
                reason = "同名且大小相同。先预览，再经系统确认。不会静默删除。",
                bytes = f.bytes,
                packageName = null,
                fileUri = f.uri,
            )
        }
        out += Suggestion(
            id = "system",
            level = Level.FORBIDDEN,
            title = "系统与不可访问",
            reason = "这是估计差额，不是一份可以删除的文件清单。",
            bytes = system,
            packageName = null,
            fileUri = null,
        )
        return out
    }

    private fun isDocMime(mime: String): Boolean {
        return mime.startsWith("text/") ||
            mime == "application/pdf" ||
            mime.contains("word") ||
            mime.contains("excel") ||
            mime.contains("spreadsheet") ||
            mime.contains("presentation") ||
            mime.contains("officedocument")
    }

    private fun isDocName(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".pdf") || n.endsWith(".txt") || n.endsWith(".doc") ||
            n.endsWith(".docx") || n.endsWith(".xls") || n.endsWith(".xlsx") ||
            n.endsWith(".ppt") || n.endsWith(".pptx")
    }

    companion object {
        private val GENERIC_TOKENS = setOf("android", "google", "com", "app", "apps", "mobile", "system")
        private val knownSharedDirs = mapOf(
            "com.tencent.mm" to listOf(
                "/storage/emulated/0/Pictures/WeiXin",
                "/storage/emulated/0/Pictures/Weixin",
                "/storage/emulated/0/Download/WeiXin",
                "/storage/emulated/0/Download/Weixin",
                "/storage/emulated/0/tencent/MicroMsg",
            ),
            "com.tencent.mobileqq" to listOf(
                "/storage/emulated/0/Pictures/QQ",
                "/storage/emulated/0/tencent/QQfile_recv",
                "/storage/emulated/0/tencent/MobileQQ",
            ),
            "com.ss.android.article.news" to listOf(
                "/storage/emulated/0/Pictures/news_article",
                "/storage/emulated/0/news_article",
            ),
            "com.ss.android.ugc.aweme" to listOf(
                "/storage/emulated/0/Pictures/douyin",
                "/storage/emulated/0/DCIM/douyin",
            ),
            "com.smile.gifmaker" to listOf(
                "/storage/emulated/0/Pictures/kuaishou",
                "/storage/emulated/0/DCIM/kuaishou",
            ),
        )
        private val SPECIAL = setOf(
            android.Manifest.permission.PACKAGE_USAGE_STATS,
            android.Manifest.permission.MANAGE_EXTERNAL_STORAGE,
            android.Manifest.permission.SYSTEM_ALERT_WINDOW,
            android.Manifest.permission.REQUEST_INSTALL_PACKAGES,
            android.Manifest.permission.WRITE_SETTINGS,
        )
        private val KNOWN_DANGEROUS = setOf(
            android.Manifest.permission.CAMERA,
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
            android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.WRITE_CONTACTS,
            android.Manifest.permission.GET_ACCOUNTS,
            android.Manifest.permission.READ_SMS,
            android.Manifest.permission.SEND_SMS,
            android.Manifest.permission.RECEIVE_SMS,
            android.Manifest.permission.RECEIVE_MMS,
            android.Manifest.permission.RECEIVE_WAP_PUSH,
            android.Manifest.permission.READ_CALL_LOG,
            android.Manifest.permission.WRITE_CALL_LOG,
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.CALL_PHONE,
            android.Manifest.permission.ADD_VOICEMAIL,
            android.Manifest.permission.USE_SIP,
            android.Manifest.permission.READ_PHONE_NUMBERS,
            android.Manifest.permission.ANSWER_PHONE_CALLS,
            android.Manifest.permission.READ_CALENDAR,
            android.Manifest.permission.WRITE_CALENDAR,
            android.Manifest.permission.BODY_SENSORS,
            android.Manifest.permission.BODY_SENSORS_BACKGROUND,
            android.Manifest.permission.ACTIVITY_RECOGNITION,
            android.Manifest.permission.POST_NOTIFICATIONS,
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_VIDEO,
            android.Manifest.permission.READ_MEDIA_AUDIO,
            android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            android.Manifest.permission.READ_EXTERNAL_STORAGE,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
            android.Manifest.permission.BLUETOOTH_CONNECT,
            android.Manifest.permission.BLUETOOTH_SCAN,
            android.Manifest.permission.BLUETOOTH_ADVERTISE,
            android.Manifest.permission.NEARBY_WIFI_DEVICES,
            android.Manifest.permission.UWB_RANGING,
            "android.permission.ACCESS_LOCAL_NETWORK",
        )
    }
}

private fun groupOf(perm: String): String = when {
    "LOCATION" in perm -> "位置"
    "CAMERA" in perm -> "相机"
    "RECORD_AUDIO" in perm -> "麦克风"
    "CONTACTS" in perm -> "通讯录"
    "SMS" in perm || "MMS" in perm -> "短信"
    "CALL_LOG" in perm || "PHONE" in perm -> "电话与通话记录"
    "CALENDAR" in perm -> "日历"
    "BODY_SENSORS" in perm || "SENSORS" in perm -> "身体传感器"
    "ACTIVITY_RECOGNITION" in perm -> "身体活动"
    "MEDIA" in perm || "STORAGE" in perm || "EXTERNAL" in perm -> "媒体与文件"
    "NOTIFICATION" in perm || "POST_NOTIFICATIONS" in perm -> "通知"
    "BLUETOOTH" in perm || "NEARBY" in perm || "WIFI" in perm || "UWB" in perm -> "附近设备"
    "LOCAL_NETWORK" in perm -> "本地网络"
    "GET_ACCOUNTS" in perm -> "账号"
    else -> "其他"
}

private fun zhPerm(name: String): String = when (name) {
    android.Manifest.permission.CAMERA -> "相机"
    android.Manifest.permission.RECORD_AUDIO -> "麦克风"
    android.Manifest.permission.ACCESS_FINE_LOCATION -> "精确位置"
    android.Manifest.permission.ACCESS_COARSE_LOCATION -> "大致位置"
    android.Manifest.permission.ACCESS_BACKGROUND_LOCATION -> "后台位置"
    android.Manifest.permission.READ_CONTACTS -> "读取通讯录"
    android.Manifest.permission.WRITE_CONTACTS -> "修改通讯录"
    android.Manifest.permission.READ_SMS -> "读取短信"
    android.Manifest.permission.SEND_SMS -> "发送短信"
    android.Manifest.permission.RECEIVE_SMS -> "接收短信"
    android.Manifest.permission.READ_CALL_LOG -> "读取通话记录"
    android.Manifest.permission.READ_PHONE_STATE -> "读取电话状态"
    android.Manifest.permission.CALL_PHONE -> "拨打电话"
    android.Manifest.permission.READ_CALENDAR -> "读取日历"
    android.Manifest.permission.WRITE_CALENDAR -> "修改日历"
    android.Manifest.permission.BODY_SENSORS -> "身体传感器"
    android.Manifest.permission.ACTIVITY_RECOGNITION -> "身体活动"
    android.Manifest.permission.POST_NOTIFICATIONS -> "通知"
    android.Manifest.permission.READ_MEDIA_IMAGES -> "照片"
    android.Manifest.permission.READ_MEDIA_VIDEO -> "视频"
    android.Manifest.permission.READ_MEDIA_AUDIO -> "音频"
    android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED -> "选定的照片和视频"
    android.Manifest.permission.READ_EXTERNAL_STORAGE -> "读取存储"
    android.Manifest.permission.PACKAGE_USAGE_STATS -> "使用情况访问"
    android.Manifest.permission.MANAGE_EXTERNAL_STORAGE -> "所有文件访问"
    android.Manifest.permission.SYSTEM_ALERT_WINDOW -> "显示在其他应用上层"
    android.Manifest.permission.REQUEST_INSTALL_PACKAGES -> "安装未知应用"
    "android.permission.ACCESS_LOCAL_NETWORK" -> "访问本地网络"
    else -> name.substringAfterLast('.')
}
