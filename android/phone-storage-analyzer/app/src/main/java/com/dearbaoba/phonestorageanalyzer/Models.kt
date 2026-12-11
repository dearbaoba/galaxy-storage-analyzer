package com.dearbaoba.phonestorageanalyzer

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class ShizukuKind {
    NOT_INSTALLED,
    INSTALLED_NOT_STARTED,
    UNAUTHORIZED,
    CONNECTED,
    DISCONNECTED,
}

enum class VisualAccess { FULL, PARTIAL, NONE }

enum class DirState { SCANNED, PATH_ONLY, INACCESSIBLE, SHIZUKU_DEAD }

enum class Level { SAFE, CAUTION, FORBIDDEN }

enum class StepMark { PENDING, RUNNING, DONE, SKIPPED, FAILED }

enum class Tone { GRANTED, AMBER, MUTED, INFO, SAFE, CAUTION, FORBIDDEN }

data class PermRow(
    val name: String,
    val label: String,
    val description: String,
    val granted: Boolean,
    val sensitive: Boolean,
    val group: String,
)

data class DirRow(
    val title: String,
    val path: String,
    val reason: String,
    val source: String,
    val state: DirState,
    val bytes: Long?,
    val overlapNote: String?,
    val viaShizuku: Boolean = false,
)

data class AppRow(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val versionName: String,
    val versionCode: Long,
    val hasUsageStats: Boolean,
    val appBytes: Long?,
    val userDataBytes: Long?,
    val cacheBytes: Long?,
    val totalBytes: Long?,
    val estimateApkBytes: Long?,
    val grantedSensitive: Int,
    val declaredNotGrantedSensitive: Int,
    val installerPackage: String?,
    val installerLabel: String?,
    val canUninstall: Boolean,
    val statsFailed: Boolean,
    val permissions: List<PermRow>,
    val signaturePermCount: Int,
    val directories: List<DirRow>,
    val appByteDetail: String? = null,
    val installedAt: Long = 0L,
    val lastUsedAt: Long = 0L,
    val foregroundMs: Long = 0L,
    val enabled: Boolean = true,
    val appCategory: Int = -1,
)

data class CategoryStat(
    val id: String,
    val label: String,
    val bytes: Long?,
    val count: Int?,
    val estimate: Boolean,
    val note: String,
)

data class FileItem(
    val uri: String,
    val name: String,
    val bytes: Long,
    val mime: String,
    val bucket: String,
    val relativePath: String,
    val note: String = "",
    val added: Long = 0L,
)

data class Suggestion(
    val id: String,
    val level: Level,
    val title: String,
    val reason: String,
    val bytes: Long?,
    val packageName: String?,
    val fileUri: String?,
)

data class ScanStep(
    val id: String,
    val title: String,
    val detail: String,
    val mark: StepMark,
)

data class VolumeStat(
    val label: String,
    val total: Long,
    val free: Long,
    val primary: Boolean,
)

data class FolderStat(
    val name: String,
    val path: String,
    val bytes: Long?,
    val files: Int?,
    val note: String,
)

data class OpPackage(val packageName: String, val mode: String)

data class OpQuery(
    val op: String,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val packages: List<OpPackage> = emptyList(),
    val note: String? = null,
)

data class Snapshot(
    val scanned: Boolean = false,
    val scannedAt: Long? = null,
    val cancelled: Boolean = false,
    val running: Boolean = false,
    val volumes: List<VolumeStat> = emptyList(),
    val volumeError: String? = null,
    val categories: List<CategoryStat> = emptyList(),
    val apps: List<AppRow> = emptyList(),
    val files: List<FileItem> = emptyList(),
    val folders: List<FolderStat> = emptyList(),
    val suggestions: List<Suggestion> = emptyList(),
    val steps: List<ScanStep> = emptyList(),
    val notes: List<String> = emptyList(),
    val userAppCount: Int = 0,
    val sensitiveGranted: Int = 0,
    val safeSuggestBytes: Long = 0,
    val cautionBytes: Long = 0,
    val usageGranted: Boolean = false,
    val visual: VisualAccess = VisualAccess.NONE,
    val audioGranted: Boolean = false,
    val mesGranted: Boolean = false,
    val mediaManage: Boolean = false,
    val installAllowed: Boolean = false,
    val safCount: Int = 0,
    val safUris: List<String> = emptyList(),
    val shizuku: ShizukuKind = ShizukuKind.NOT_INSTALLED,
    val visibilityIncomplete: Boolean = false,
    val researchEnabled: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val onboardingDone: Boolean = false,
    val message: String? = null,
    val pendingSenderToken: Int = 0,
    val research: Map<String, ResearchReport> = emptyMap(),
    val researchBusy: String? = null,
    val appOps: AppOpsUi? = null,
    val shellUid: Int? = null,
    val permBusy: Boolean = false,
    val opQuery: OpQuery? = null,
    val opBlocks: Set<String> = emptySet(),
    val actionLog: List<String> = emptyList(),
)

fun AppRow.displayBytes(): String {
    return if (hasUsageStats && totalBytes != null) {
        formatBytes(totalBytes)
    } else if (estimateApkBytes != null) {
        "约 ${formatBytes(estimateApkBytes)}（安装包估计）"
    } else {
        "暂时无法获取"
    }
}
