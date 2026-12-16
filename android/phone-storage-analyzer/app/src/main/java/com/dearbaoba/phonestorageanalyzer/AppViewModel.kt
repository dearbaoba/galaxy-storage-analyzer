package com.dearbaoba.phonestorageanalyzer

import android.app.Application
import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.asCoroutineDispatcher

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val scanner = Scanner(app, prefs)
    private val _ui = MutableStateFlow(initial())
    val ui: StateFlow<Snapshot> = _ui.asStateFlow()
    private var job: Job? = null
    private var pending: PendingIntent? = null
    private var pendingUris: List<String> = emptyList()
    private var pendingTrash: Boolean = false
    private var pendingUntrash: Boolean = false

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        if (result == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.shizukuWasConnected = true
        }
        refreshAccess()
    }

    private val deadListener = Shizuku.OnBinderDeadListener { refreshAccess() }
    private val receivedListener = Shizuku.OnBinderReceivedListener { refreshAccess() }

    init {
        try {
            Shizuku.addRequestPermissionResultListener(permListener)
            Shizuku.addBinderDeadListener(deadListener)
            Shizuku.addBinderReceivedListener(receivedListener)
        } catch (_: Throwable) {
        }
        refreshAccess()
    }

    fun refreshAccess() {
        val app = getApplication<Application>()
        val previous = _ui.value
        val kind = Access.shizuku(app, prefs.shizukuWasConnected)
        if (kind == ShizukuKind.CONNECTED) prefs.shizukuWasConnected = true
        val dropped = previous.shizuku == ShizukuKind.CONNECTED && kind != ShizukuKind.CONNECTED
        val apps = if (dropped) invalidateDirs(previous.apps) else previous.apps
        val banner = if (dropped) "已断开，已回到未连接主态" else previous.message
        _ui.value = previous.copy(
            usageGranted = Access.usageGranted(app),
            visual = Access.visual(app),
            audioGranted = Access.audioGranted(app),
            mesGranted = Access.mesGranted(),
            mediaManage = Access.mediaManageGranted(app),
            installAllowed = Access.installAllowed(app),
            safCount = prefs.safUris.size,
            safUris = prefs.safUris.toList(),
            shizuku = kind,
            researchEnabled = prefs.researchEnabled,
            themeMode = prefs.themeMode,
            onboardingDone = prefs.onboardingDone,
            visibilityIncomplete = !BuildConfig.FULL_VIS,
            apps = apps,
            appOps = if (kind == ShizukuKind.CONNECTED) previous.appOps else null,
            shellUid = if (kind == ShizukuKind.CONNECTED) previous.shellUid else null,
            actionLog = prefs.actionLog,
            message = banner,
        )
    }

    fun finishOnboarding() {
        prefs.onboardingDone = true
        refreshAccess()
    }

    fun setResearch(enabled: Boolean) {
        prefs.researchEnabled = enabled
        if (!enabled) {
            _ui.value = _ui.value.copy(researchEnabled = false, research = emptyMap(), researchBusy = null)
        }
        refreshAccess()
    }

    fun setTheme(mode: ThemeMode) {
        prefs.themeMode = mode
        refreshAccess()
    }

    fun rememberTree(uri: Uri) {
        val app = getApplication<Application>()
        try {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: Throwable) {
        }
        prefs.safUris = prefs.safUris + uri.toString()
        refreshAccess()
        _ui.value = _ui.value.copy(message = "已记住这个文件夹，开始扫描。文件会出现在「已授权目录」。")
        startScan()
    }

    fun forgetTree(uri: String) {
        val app = getApplication<Application>()
        try {
            app.contentResolver.releasePersistableUriPermission(
                Uri.parse(uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: Throwable) {
        }
        prefs.safUris = prefs.safUris - uri
        refreshAccess()
        val left = prefs.safUris.isNotEmpty()
        _ui.value = _ui.value.copy(
            files = _ui.value.files.filterNot { it.bucket == "saf" },
            message = if (left) "已撤销这个文件夹。正在重新扫描其余授权目录。" else "已撤销文件夹。已授权目录里的文件已从列表去掉。",
        )
        if (left) startScan()
    }

    private var openedScan = false

    fun scanOnOpen(): Boolean {
        if (openedScan || _ui.value.running) {
            openedScan = true
            return false
        }
        openedScan = true
        startScan()
        return true
    }

    private val nasSession = NasSession()
    private val nasSecrets = NasSecrets(app)
    private val nasDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val _nas = MutableStateFlow(NasUi())
    val nasUi: StateFlow<NasUi> = _nas.asStateFlow()
    private var nasJob: Job? = null
    private var transferJob: Job? = null
    private var taskSeq = 1L
    private var activeTask = 0L
    private var progressTick = 0L
    private val waiting = ArrayDeque<Transfer>()

    private data class Transfer(
        val id: Long,
        val kind: String,
        val name: String,
        val share: String,
        val remotePath: String,
        val dir: String,
        val total: Long,
        val uri: Uri? = null,
    )

    fun discoverNas() {
        if (_nas.value.connectedHost != null || _nas.value.scanning) return
        nasJob?.cancel()
        _nas.value = _nas.value.copy(scanning = true, note = "正在查找本局域网的 SMB 服务。")
        nasJob = viewModelScope.launch(Dispatchers.IO) {
            val hosts = try {
                NasFinder.find(getApplication())
            } catch (_: Throwable) {
                emptyList()
            }
            val last = nasSecrets.lastHost()
            val cred = last?.let { nasSecrets.get(it) }
            withContext(Dispatchers.Main) {
                _nas.value = _nas.value.copy(scanning = false, hosts = hosts, note = if (hosts.isEmpty()) "没有自动找到。可以手动填写地址。" else "找到 ${hosts.size} 台开了 445 端口的设备。")
            }
            if (cred != null && last != null && _nas.value.connectedHost == null) {
                connectNas(last, cred.user, cred.password, cred.domain, save = false)
            }
        }
    }

    fun connectNas(host: String, user: String, password: String, domain: String, save: Boolean) {
        val target = host.trim()
        if (target.isEmpty() || target.length > 200 || target.any { it.isWhitespace() }) {
            _nas.value = _nas.value.copy(note = "地址不对。")
            return
        }
        nasJob?.cancel()
        _nas.value = _nas.value.copy(connecting = true, note = "正在连接 $target")
        val cred = NasCred(user.trim(), domain.trim(), password)
        nasJob = viewModelScope.launch(nasDispatcher) {
            val shares = try {
                nasSession.connect(target, cred)
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    _nas.value = _nas.value.copy(connecting = false, note = nasError(t))
                }
                return@launch
            }
            if (save) nasSecrets.save(target, cred)
            withContext(Dispatchers.Main) {
                _nas.value = _nas.value.copy(
                    connecting = false,
                    scanning = false,
                    connectedHost = target,
                    shares = shares,
                    share = null,
                    path = "",
                    entries = emptyList(),
                    report = null,
                    overview = null,
                    focusShare = null,
                    focusPath = "",
                    analyzing = false,
                    transfer = null,
                    page = "browse",
                    note = if (shares.isEmpty()) "已连接，但没有列出磁盘共享。可以手动填共享名。" else "已连接。正在统计所有共享，只读。",
                )
            }
            if (shares.isNotEmpty()) runScan(shares)
        }
    }

    fun scanNasShares() {
        val shares = _nas.value.shares
        if (_nas.value.connectedHost == null) return
        if (shares.isEmpty()) {
            _nas.value = _nas.value.copy(note = "没有共享可统计。")
            return
        }
        nasJob?.cancel()
        _nas.value = _nas.value.copy(analyzing = true, note = "正在重新统计所有共享。")
        nasJob = viewModelScope.launch(nasDispatcher) { runScan(shares) }
    }

    fun addNasShare(name: String) {
        val clean = name.trim()
        if (clean.isBlank() || clean.length > 80 || clean.any { it == '/' || it == '\\' || it == '\u0000' }) {
            _nas.value = _nas.value.copy(note = "共享名不对。")
            return
        }
        val shares = (_nas.value.shares + clean).distinct()
        _nas.value = _nas.value.copy(shares = shares)
        scanNasShares()
    }

    fun openNasLevel(share: String, path: String) {
        if (share.length > 200 || path.length > 4000 || path.split('/').any { it == ".." }) return
        _nas.value = _nas.value.copy(focusShare = share, focusPath = path)
    }

    fun upNasLevel() {
        val state = _nas.value
        if (state.focusShare == null) return
        if (state.focusPath.isEmpty()) {
            _nas.value = state.copy(focusShare = null, focusPath = "")
        } else {
            _nas.value = state.copy(focusPath = state.focusPath.substringBeforeLast('/', ""))
        }
    }

    private suspend fun runScan(shares: List<String>) {
        val job = coroutineContext[Job]
        val alive = { job?.isActive != false }
        _nas.value = _nas.value.copy(analyzing = true)
        try {
            val overview = nasSession.analyzeAll(shares, alive) { snap, seen ->
                if (!alive() || _nas.value.connectedHost == null) return@analyzeAll
                _nas.value = _nas.value.copy(analyzing = true, seen = seen, overview = snap, note = "正在统计，已看 $seen 项，${formatBytes(snap.bytes)}")
            }
            if (!alive() || _nas.value.connectedHost == null) return
            _nas.value = _nas.value.copy(
                analyzing = false,
                overview = overview,
                seen = overview.files,
                note = when {
                    overview.capped -> "没有看完，最多统计 8 万个文件。下面不是全部。"
                    overview.skipped.isNotEmpty() -> "有 ${overview.skipped.size} 个共享没读完。其余是只读统计。"
                    else -> "统计完成。只读，没有改动 NAS。"
                },
            )
        } catch (_: kotlinx.coroutines.CancellationException) {
            if (_nas.value.connectedHost != null) {
                _nas.value = _nas.value.copy(analyzing = false, note = "已停止。已经统计到的大小还在。")
            }
        } catch (t: Throwable) {
            if (_nas.value.connectedHost != null) {
                _nas.value = _nas.value.copy(analyzing = false, note = nasError(t))
            }
        }
    }

    fun openNasShare(share: String) {
        browse(share.trim(), "")
    }

    fun openNasDir(entry: NasEntry) {
        if (!entry.directory) return
        val share = _nas.value.share ?: return
        browse(share, entry.path)
    }

    fun upNas() {
        val state = _nas.value
        val share = state.share ?: return
        if (state.path.isEmpty()) {
            _nas.value = state.copy(share = null, entries = emptyList(), note = null)
            return
        }
        val parent = if ('/' in state.path || '\\' in state.path) {
            state.path.replace('\\', '/').substringBeforeLast('/')
        } else {
            ""
        }
        browse(share, parent)
    }

    fun disconnectNas() {
        nasJob?.cancel()
        transferJob?.cancel()
        waiting.clear()
        _nas.value = _nas.value.copy(
            connecting = false,
            connectedHost = null,
            shares = emptyList(),
            share = null,
            path = "",
            entries = emptyList(),
            listing = false,
            report = null,
            overview = null,
            focusShare = null,
            focusPath = "",
            analyzing = false,
            transfer = null,
            tasks = emptyList(),
            page = "browse",
            note = "已断开。",
        )
        viewModelScope.launch(nasDispatcher) { nasSession.close() }
    }

    fun enqueueNas(entry: NasEntry, openAfter: Boolean) {
        val share = _nas.value.share ?: return
        if (entry.directory) {
            _nas.value = _nas.value.copy(note = "文件夹不整包下载。进去后可以逐个文件下载。")
            return
        }
        if (!openAfter && entry.size > 8L * 1024 * 1024 * 1024) {
            _nas.value = _nas.value.copy(note = "超过 8GB，没有加入队列。")
            return
        }
        val kind = if (openAfter) "open" else "down"
        val detail = if (openAfter) "等待下载到缓存，完成后打开" else "等待下载到「下载/NAS」"
        val id = addTask(kind, entry.name, entry.size, detail)
        if (openAfter && entry.size > 512L * 1024 * 1024) {
            patch(id) { it.copy(state = "fail", detail = "超过 512MB，不先下到缓存。请改用下载。") }
            return
        }
        waiting.add(Transfer(id, kind, entry.name, share, entry.path, _nas.value.path, entry.size))
        pump()
    }

    fun uploadNas(uris: List<Uri>) {
        val state = _nas.value
        val share = state.share ?: return
        if (uris.isEmpty()) return
        uris.forEach { uri ->
            val name = queryName(uri)
            val total = querySize(uri)
            if (!okNasName(name)) {
                addTask("up", name.ifBlank { "未命名" }, total, "文件名不能上传").let { id ->
                    patch(id) { it.copy(state = "fail", detail = "文件名不能有斜杠。") }
                }
            } else {
                val id = addTask("up", name, total, "等待上传到当前目录")
                waiting.add(Transfer(id, "up", name, share, "", state.path, total, uri))
            }
        }
        pump()
    }

    fun cancelNasTask(id: Long) {
        waiting.removeAll { it.id == id }
        val task = _nas.value.tasks.find { it.id == id } ?: return
        if (task.state == "wait") patch(id) { it.copy(state = "stop", detail = "已取消") }
        if (task.state == "run" && activeTask == id) transferJob?.cancel()
    }

    fun cancelAllNasTasks() {
        waiting.clear()
        _nas.value.tasks.filter { it.state == "wait" }.forEach { task ->
            patch(task.id) { it.copy(state = "stop", detail = "已取消") }
        }
        transferJob?.cancel()
    }

    fun clearFinishedNas() {
        _nas.value = _nas.value.copy(tasks = _nas.value.tasks.filter { it.state == "wait" || it.state == "run" })
    }

    private fun addTask(kind: String, name: String, total: Long, detail: String): Long {
        val id = taskSeq++
        _nas.value = _nas.value.copy(tasks = listOf(NasTask(id, kind, name, 0, total, "wait", detail)) + _nas.value.tasks.take(19))
        return id
    }

    private fun patch(id: Long, block: (NasTask) -> NasTask) {
        if (_nas.value.connectedHost == null) return
        _nas.value = _nas.value.copy(tasks = _nas.value.tasks.map { if (it.id == id) block(it) else it })
    }

    private fun pump() {
        if (transferJob?.isActive == true) return
        while (true) {
            val next = waiting.removeFirstOrNull() ?: return
            if (_nas.value.tasks.find { it.id == next.id }?.state == "stop") continue
            activeTask = next.id
            patch(next.id) { it.copy(state = "run", detail = "正在开始") }
            transferJob = viewModelScope.launch(nasDispatcher) {
                try {
                    when (next.kind) {
                        "up" -> runUpload(next)
                        "open" -> runOpen(next)
                        else -> runDownload(next)
                    }
                } catch (_: kotlinx.coroutines.CancellationException) {
                    patch(next.id) { it.copy(state = "stop", detail = "已取消") }
                } catch (t: Throwable) {
                    patch(next.id) { it.copy(state = "fail", detail = nasError(t)) }
                }
            }
            transferJob?.invokeOnCompletion {
                viewModelScope.launch {
                    if (activeTask == next.id) activeTask = 0
                    pump()
                }
            }
            return
        }
    }

    private fun runDownload(item: Transfer) {
        val app = getApplication<Application>()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, item.name)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NAS")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("没能写入系统的下载目录")
        try {
            app.contentResolver.openOutputStream(uri)?.use { output ->
                nasSession.writeTo(item.share, item.remotePath, output) { sent ->
                    tick(item.id, sent, item.total, "下载到「下载/NAS」")
                }
            } ?: error("没有输出")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            app.contentResolver.update(uri, values, null, null)
            patch(item.id) { it.copy(state = "done", done = item.total.coerceAtLeast(it.done), detail = "已保存到「下载/NAS」") }
        } catch (t: Throwable) {
            app.contentResolver.delete(uri, null, null)
            throw t
        }
    }

    private fun runOpen(item: Transfer) {
        val dest = File(getApplication<Application>().cacheDir, "nas/${item.id}-${item.name}")
        try {
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            dest.outputStream().use { output ->
                nasSession.writeTo(item.share, item.remotePath, output) { sent ->
                    tick(item.id, sent, item.total, "下载到缓存，完成后打开")
                }
            }
            patch(item.id) { it.copy(state = "done", done = item.total.coerceAtLeast(it.done), detail = "已打开") }
            _nas.value = _nas.value.copy(openPath = dest.absolutePath)
        } catch (t: Throwable) {
            dest.delete()
            throw t
        }
    }

    private fun runUpload(item: Transfer) {
        val uri = item.uri ?: error("没有要上传的文件")
        val app = getApplication<Application>()
        app.contentResolver.openInputStream(uri)?.use { input ->
            nasSession.upload(item.share, item.dir, item.name, input) { sent ->
                tick(item.id, sent, item.total, "上传到当前目录")
            }
        } ?: error("读不到这个文件")
        patch(item.id) { it.copy(state = "done", done = item.total.coerceAtLeast(it.done), detail = "已上传到当前目录") }
        if (_nas.value.share == item.share && _nas.value.path == item.dir) {
            val entries = try { nasSession.list(item.share, item.dir) } catch (_: Throwable) { null }
            if (entries != null) _nas.value = _nas.value.copy(entries = entries)
        }
    }

    private fun tick(id: Long, sent: Long, total: Long, label: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - progressTick < 200 && (total <= 0 || sent < total)) return
        progressTick = now
        val text = if (total > 0) "$label ${formatBytes(sent)} / ${formatBytes(total)}" else "$label ${formatBytes(sent)}"
        patch(id) { it.copy(done = sent, total = total, detail = text) }
    }

    private fun querySize(uri: Uri): Long {
        val app = getApplication<Application>()
        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0)
        }
        return 0L
    }

    fun consumeNasOpen() {
        _nas.value = _nas.value.copy(openPath = null)
    }

    fun setNasPage(page: String) {
        if (page == "browse" || page == "analyze" || page == "search") {
            _nas.value = _nas.value.copy(page = page)
        }
    }

    fun cancelNasWork() {
        nasJob?.cancel()
        _nas.value = _nas.value.copy(analyzing = false, transfer = null, opening = false, note = "已取消。")
    }

    fun analyzeNas() {
        val share = _nas.value.share ?: return
        nasJob?.cancel()
        _nas.value = _nas.value.copy(analyzing = true, seen = 0, page = "analyze", note = "正在统计这个共享。文件很多时会比较久。")
        nasJob = viewModelScope.launch(nasDispatcher) {
            try {
                val report = nasSession.analyze(share, { isActive }) { seen, bytes ->
                    _nas.value = _nas.value.copy(seen = seen, note = "已看 $seen 项，${formatBytes(bytes)}")
                }
                _nas.value = _nas.value.copy(
                    analyzing = false,
                    report = report,
                    note = if (report.capped) "统计没有看完，结果不完整。" else "统计完成。搜索可以用这批文件名。",
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                _nas.value = _nas.value.copy(analyzing = false, note = "已取消。")
            } catch (t: Throwable) {
                _nas.value = _nas.value.copy(analyzing = false, note = nasError(t))
            }
        }
    }

    fun mkdirNas(name: String) {
        val state = _nas.value
        val share = state.share ?: return
        if (!okNasName(name)) {
            _nas.value = state.copy(note = "文件夹名不能有斜杠。")
            return
        }
        viewModelScope.launch(nasDispatcher) {
            try {
                nasSession.mkdir(share, state.path, name.trim())
                val entries = nasSession.list(share, state.path)
                _nas.value = _nas.value.copy(entries = entries, note = "已新建「${name.trim()}」。")
            } catch (t: Throwable) {
                _nas.value = _nas.value.copy(note = nasError(t))
            }
        }
    }

    fun renameNas(entry: NasEntry, name: String) {
        val share = _nas.value.share ?: return
        if (!okNasName(name)) {
            _nas.value = _nas.value.copy(note = "名字不能有斜杠。")
            return
        }
        viewModelScope.launch(nasDispatcher) {
            try {
                nasSession.rename(share, entry, name.trim())
                val parent = entry.path.substringBeforeLast('/', "")
                val entries = nasSession.list(share, parent)
                _nas.value = _nas.value.copy(path = parent, entries = entries, note = "已改名为「${name.trim()}」。")
            } catch (t: Throwable) {
                _nas.value = _nas.value.copy(note = nasError(t))
            }
        }
    }

    fun deleteNas(entry: NasEntry) {
        val share = _nas.value.share ?: return
        viewModelScope.launch(nasDispatcher) {
            try {
                nasSession.delete(share, entry)
                val parent = entry.path.substringBeforeLast('/', "")
                val entries = nasSession.list(share, parent)
                _nas.value = _nas.value.copy(path = parent, entries = entries, note = "已删除「${entry.name}」。")
            } catch (t: Throwable) {
                _nas.value = _nas.value.copy(note = nasError(t))
            }
        }
    }

    private fun queryName(uri: Uri): String {
        val app = getApplication<Application>()
        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val raw = cursor.getString(0).orEmpty()
                return raw.substringAfterLast('/').substringAfterLast('\\').trim()
            }
        }
        return "未命名"
    }

    private fun browse(share: String, path: String) {
        if (share.isEmpty() || share.length > 200 || path.length > 4000 || path.split('/', '\\').any { it == ".." }) {
            _nas.value = _nas.value.copy(note = "路径不对。")
            return
        }
        val previous = _nas.value
        val label = path.substringAfterLast('/').ifBlank { share }
        _nas.value = previous.copy(listing = true, note = null)
        viewModelScope.launch(nasDispatcher) {
            val entries = try {
                nasSession.list(share, path)
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    _nas.value = previous.copy(listing = false, note = "进不了「$label」。${nasError(t)}")
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                val report = if (previous.share == share) _nas.value.report else null
                _nas.value = _nas.value.copy(listing = false, share = share, path = path, entries = entries, report = report, note = null)
            }
        }
    }

    private fun nasError(t: Throwable): String {
        val raw = t.message?.replace('\n', ' ').orEmpty()
        return when {
            raw.contains("STATUS_LOGON_FAILURE", true) || raw.contains("LOGON_FAILURE", true) -> "登录被拒绝。检查用户名和密码。"
            raw.contains("ACCESS_DENIED", true) || raw.contains("STATUS_ACCESS_DENIED", true) -> "没有权限。"
            raw.contains("STATUS_BAD_NETWORK_NAME", true) -> "没有这个共享名。"
            raw.contains("cannot find the file", true) || raw.contains("OBJECT_NAME_NOT_FOUND", true) || raw.contains("NO_SUCH_FILE", true) || raw.contains("PATH_NOT_FOUND", true) -> "服务器上没有这个路径。"
            else -> "没有打开。"
        }
    }

    fun startScan() {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                scanner.run(_ui.value) { snap -> _ui.value = snap }
            } catch (_: kotlinx.coroutines.CancellationException) {
                _ui.value = _ui.value.copy(
                    running = false,
                    cancelled = true,
                    message = "扫描未完成。已保留完成的部分。",
                )
            } catch (t: Throwable) {
                _ui.value = _ui.value.copy(
                    running = false,
                    message = "扫描中断：${t.javaClass.simpleName}。已保留完成的部分。",
                )
            }
        }
    }

    fun cancelScan() {
        job?.cancel()
    }

    fun consumeMessage() {
        _ui.value = _ui.value.copy(message = null)
    }

    fun clearOwnCache() {
        val app = getApplication<Application>()
        try {
            app.cacheDir?.deleteRecursively()
            app.codeCacheDir?.deleteRecursively()
            app.externalCacheDir?.deleteRecursively()
            _ui.value = _ui.value.copy(message = "已清除本应用缓存。其他应用未改动。容量请再扫描一次核对。")
            log("清除了本应用自己的缓存")
        } catch (_: Throwable) {
            _ui.value = _ui.value.copy(message = "没能清除本应用缓存。没有改动其他文件。")
        }
    }

    fun stageTrash(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val (media, rest) = uris.partition { trashable(it) }
        if (rest.isEmpty()) {
            if (!openTrash(media)) openDelete(uris, "这些项目不能移入回收站，改为请系统确认永久删除。")
            return
        }
        if (media.isEmpty()) {
            openDelete(rest, "下载文件和安装包不能进回收站，改为请系统确认永久删除。")
            return
        }
        if (openTrash(media)) {
            _ui.value = _ui.value.copy(message = "图片、视频、音频会进回收站。其余 ${rest.size} 个下载文件请再点永久删除。")
        } else {
            openDelete(uris, "不能移入回收站，改为请系统确认永久删除。")
        }
    }

    private fun trashable(uri: Uri): Boolean {
        val value = uri.toString()
        return "/images/" in value || "/video/" in value || "/audio/" in value
    }

    private fun openTrash(uris: List<Uri>): Boolean {
        val app = getApplication<Application>()
        return try {
            pendingUris = uris.map { it.toString() }
            pendingTrash = true
            pendingUntrash = false
            pending = MediaStore.createTrashRequest(app.contentResolver, uris, true)
            _ui.value = _ui.value.copy(pendingSenderToken = _ui.value.pendingSenderToken + 1)
            true
        } catch (_: Throwable) {
            pending = null
            pendingUris = emptyList()
            pendingTrash = false
            false
        }
    }

    fun stageUntrash(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        pendingUris = uris.map { it.toString() }
        pendingTrash = false
        pendingUntrash = true
        try {
            pending = MediaStore.createTrashRequest(app.contentResolver, uris, false)
            _ui.value = _ui.value.copy(pendingSenderToken = _ui.value.pendingSenderToken + 1)
        } catch (_: Throwable) {
            pending = null
            pendingUris = emptyList()
            pendingUntrash = false
            _ui.value = _ui.value.copy(message = "这些项目不能移出回收站。未更改任何文件。")
        }
    }

    fun stageDelete(uris: List<Uri>) {
        openDelete(uris, null)
    }

    private fun openDelete(uris: List<Uri>, note: String?) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        pendingUris = uris.map { it.toString() }
        pendingTrash = false
        pendingUntrash = false
        try {
            pending = MediaStore.createDeleteRequest(app.contentResolver, uris)
            _ui.value = _ui.value.copy(
                pendingSenderToken = _ui.value.pendingSenderToken + 1,
                message = note,
            )
            return
        } catch (_: Throwable) {
            pending = null
        }
        val gone = deleteNow(uris)
        if (pending != null) {
            if (gone.isNotEmpty()) {
                _ui.value = _ui.value.copy(
                    files = _ui.value.files.filterNot { it.uri in gone },
                    message = note ?: "有的文件需要系统再确认一次。",
                )
            }
            return
        }
        pendingUris = emptyList()
        if (gone.isEmpty()) {
            _ui.value = _ui.value.copy(message = note ?: "系统拒绝了删除请求。未更改任何文件。")
            return
        }
        _ui.value = _ui.value.copy(
            files = _ui.value.files.filterNot { it.uri in gone },
            suggestions = _ui.value.suggestions.filterNot { it.fileUri != null && it.fileUri in gone },
            message = "系统不能把这些文件放进回收站，已直接删除 ${gone.size} 个。",
        )
    }

    private fun deleteNow(uris: List<Uri>): Set<String> {
        val app = getApplication<Application>()
        val byUri = _ui.value.files.associateBy { it.uri }
        val gone = mutableSetOf<String>()
        for (uri in uris) {
            val raw = uri.toString()
            val item = byUri[raw]
            var removed = false
            if (Access.mesGranted() && item != null) {
                val rel = item.relativePath.trim().trim('/')
                val file = File(Environment.getExternalStorageDirectory(), if (rel.isEmpty()) item.name else "$rel/${item.name}")
                if (file.isFile && file.delete()) removed = true
            }
            if (!removed) {
                try {
                    if (app.contentResolver.delete(uri, null, null) > 0) removed = true
                } catch (e: RecoverableSecurityException) {
                    if (pending == null) {
                        pending = e.userAction.actionIntent
                        pendingUris = listOf(raw)
                        _ui.value = _ui.value.copy(pendingSenderToken = _ui.value.pendingSenderToken + 1)
                    }
                } catch (_: Throwable) {
                }
            }
            if (removed) gone += raw
        }
        return gone
    }

    fun emptyTrash() {
        viewModelScope.launch(Dispatchers.IO) {
            val uris = trashUris()
            withContext(Dispatchers.Main) {
                if (uris.isEmpty()) {
                    val removed = deleteTrashFiles()
                    _ui.value = _ui.value.copy(
                        files = if (removed > 0) _ui.value.files.filterNot { it.bucket == "trash" } else _ui.value.files,
                        message = if (removed > 0) "已清掉回收站里 $removed 个能直接删除的文件。" else "没有读到可清空的回收站文件。",
                    )
                } else {
                    stageDelete(uris)
                    if (pending == null && Access.mesGranted()) {
                        val removed = deleteTrashFiles()
                        _ui.value = _ui.value.copy(
                            files = _ui.value.files.filterNot { it.bucket == "trash" },
                            message = if (removed > 0) "系统窗口没打开，已直接清掉 Android/.Trash 里 $removed 个文件。" else "系统拒绝了删除请求。未更改任何文件。",
                        )
                    }
                }
            }
        }
    }

    private fun trashUris(): List<Uri> {
        val app = getApplication<Application>()
        val out = LinkedHashSet<String>()
        _ui.value.files.filter { it.bucket == "trash" }.forEach { out += it.uri }
        val rel = MediaStore.Files.FileColumns.RELATIVE_PATH
        val base = MediaStore.Files.getContentUri("external")
        val trashed = if (android.os.Build.VERSION.SDK_INT >= 30) " OR ${MediaStore.MediaColumns.IS_TRASHED}=1" else ""
        val sel = "($rel LIKE '%.Trash/%' OR $rel LIKE '%.trash/%'$trashed)"
        try {
            app.contentResolver.query(base, arrayOf(MediaStore.Files.FileColumns._ID), sel, null, null)?.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                while (c.moveToNext() && out.size < 400) {
                    out += Uri.withAppendedPath(base, c.getLong(id).toString()).toString()
                }
            }
        } catch (_: Throwable) {
        }
        return out.map { Uri.parse(it) }
    }

    private fun deleteTrashFiles(): Int {
        if (!Access.mesGranted()) return 0
        val root = File("/storage/emulated/0/Android/.Trash")
        if (!root.isDirectory) return 0
        var n = 0
        root.walkTopDown().forEach { file ->
            if (file.isFile && file.delete()) n++
        }
        return n
    }

    fun shellPackage(action: String, pkg: String) {
        val self = getApplication<Application>().packageName
        if (pkg == self) {
            _ui.value = _ui.value.copy(message = "不能对本应用做这个操作。")
            return
        }
        if (_ui.value.shizuku != ShizukuKind.CONNECTED) {
            _ui.value = _ui.value.copy(message = "需要已连接的 Shizuku。没有连接时不会执行。")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val text = Privilege(getApplication()).packageCommand(action, pkg)?.trim().orEmpty()
            val failed = text.startsWith("ERR") || text.contains("Exception") || text.contains("Security") || text.contains("Error") || text.contains("Unknown")
            val success = !failed && when (action) {
                "disable", "enable", "clear" -> text.contains("Success", true) || text.contains("new state", true)
                else -> true
            }
            val message = if (!success) {
                "没有执行。${text.ifBlank { "没有返回结果" }.take(80)}"
            } else when (action) {
                "disable" -> "已停用。可以再启用。"
                "enable" -> "已启用。"
                "force-stop" -> "已强行停止。"
                "clear" -> "已清除该应用数据。账号需要重新登录。"
                "restrict" -> "已限制后台。没有卸载，也没有删数据。"
                "unrestrict" -> "已把后台分组改回活跃。"
                else -> "已完成。"
            }
            withContext(Dispatchers.Main) {
                val apps = if (success && action == "disable" || success && action == "enable") {
                    _ui.value.apps.map { if (it.packageName == pkg) it.copy(enabled = action == "enable") else it }
                } else {
                    _ui.value.apps
                }
                _ui.value = _ui.value.copy(apps = apps, message = message)
                log(message)
            }
        }
    }

    fun runtimePerm(action: String, pkg: String, permission: String) {
        runtimePermBatch(action, listOf(pkg to permission))
    }

    fun runtimePermBatch(action: String, items: List<Pair<String, String>>) {
        if (action != "grant" && action != "revoke") return
        if (_ui.value.permBusy) {
            _ui.value = _ui.value.copy(message = "上一批还在改，请等它结束。")
            return
        }
        val self = getApplication<Application>().packageName
        val unique = items
            .distinct()
            .filter { (pkg, permission) -> pkg != self && pkg.isNotBlank() && permission in RuntimePerms.NAMES }
        if (unique.isEmpty()) {
            _ui.value = _ui.value.copy(message = "所选应用在这一组里没有能改的运行时权限。")
            return
        }
        if (_ui.value.shizuku != ShizukuKind.CONNECTED) {
            _ui.value = _ui.value.copy(message = "需要已连接的 Shizuku。没有连接时不会改权限。")
            return
        }
        _ui.value = _ui.value.copy(permBusy = true, message = "正在通过 Shizuku 修改 ${unique.size} 项权限…")
        viewModelScope.launch(Dispatchers.IO) {
            val privilege = Privilege(getApplication())
            val runtimeOk = mutableSetOf<Pair<String, String>>()
            val appopsOk = mutableSetOf<Pair<String, String>>()
            var firstError = ""
            val mode = if (action == "grant") "allow" else "ignore"
            try {
                for ((pkg, permission) in unique) {
                    val text = privilege.runtimePerm(action, pkg, permission)?.trim().orEmpty()
                    if (text == "OK") {
                        runtimeOk += pkg to permission
                        for (op in RuntimePerms.ops(permission)) privilege.appopsSet(pkg, op, mode)
                    } else if (firstError.isBlank()) {
                        firstError = text.removePrefix("ERR").trim()
                    }
                }
                val pending = unique.filter { it !in runtimeOk }
                for ((permission, pairs) in pending.groupBy { it.second }) {
                    val ops = RuntimePerms.ops(permission)
                    if (ops.isEmpty()) continue
                    for ((pkg, _) in pairs) {
                        for (op in ops) privilege.appopsSet(pkg, op, mode)
                    }
                    val parsed = AppOpsClient.parseQuery(ops.first(), privilege.appopsQuery(ops.first()))
                    val want = if (action == "revoke") setOf("ignore", "deny") else setOf("allow")
                    if (parsed.failed && firstError.isBlank()) firstError = parsed.note.orEmpty()
                    for ((pkg, _) in pairs) {
                        val now = parsed.packages.find { it.packageName == pkg }?.mode
                        if (now in want) appopsOk += pkg to permission
                    }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                withContext(Dispatchers.Main) { _ui.value = _ui.value.copy(permBusy = false) }
                throw kotlinx.coroutines.CancellationException()
            } catch (_: Throwable) {
                if (firstError.isBlank()) firstError = "修改中断"
            }
            val granted = action == "grant"
            withContext(Dispatchers.Main) {
                val apps = _ui.value.apps.map { app ->
                    val hit = unique.filter { it.first == app.packageName }
                    if (hit.isEmpty()) app
                    else {
                        val perms = app.permissions.map { perm ->
                            if (app.packageName to perm.name in runtimeOk) perm.copy(granted = granted) else perm
                        }
                        app.copy(
                            permissions = perms,
                            grantedSensitive = perms.count { it.sensitive && it.granted },
                            declaredNotGrantedSensitive = perms.count { it.sensitive && !it.granted },
                        )
                    }
                }
                val blocks = _ui.value.opBlocks.toMutableSet()
                for ((pkg, permission) in unique) {
                    val key = "$pkg|$permission"
                    when {
                        pkg to permission in runtimeOk -> blocks.remove(key)
                        pkg to permission in appopsOk && !granted -> blocks.add(key)
                        pkg to permission in appopsOk && granted -> blocks.remove(key)
                    }
                }
                val failed = unique.size - runtimeOk.size - appopsOk.size
                val reason = firstError.replace('\n', ' ').take(80)
                val message = when {
                    runtimeOk.isNotEmpty() && failed <= 0 && appopsOk.isEmpty() ->
                        if (granted) "已授予 ${runtimeOk.size} 项。重新打开那些应用后才会生效。"
                        else "已收回 ${runtimeOk.size} 项。重新打开那些应用后才会生效。"
                    runtimeOk.isEmpty() && appopsOk.isNotEmpty() && failed <= 0 ->
                        if (granted) "系统拒绝直接授予。已把 ${appopsOk.size} 个应用的 AppOps 改成允许，回读一致。系统设置里可能仍显示未授予。"
                        else "系统拒绝直接收回。已把 ${appopsOk.size} 个应用的 AppOps 改成忽略，回读一致。应用再访问会被拒绝，系统设置里可能仍显示已授予。"
                    runtimeOk.isEmpty() && appopsOk.isEmpty() ->
                        "没有改成。${reason.ifBlank { "系统拒绝了这些权限" }} 不会当成已改。"
                    else -> "运行时改成 ${runtimeOk.size} 项，AppOps 改成 ${appopsOk.size} 项，没改成 $failed 项。${reason}"
                }
                _ui.value = _ui.value.copy(
                    apps = apps,
                    sensitiveGranted = apps.sumOf { it.grantedSensitive },
                    opBlocks = blocks,
                    permBusy = false,
                    message = message,
                )
                log(message)
            }
        }
    }

    private var opJob: kotlinx.coroutines.Job? = null

    fun loadOpModes(op: String) {
        if (op.isBlank()) return
        if (_ui.value.shizuku != ShizukuKind.CONNECTED) {
            _ui.value = _ui.value.copy(opQuery = OpQuery(op, failed = true, note = "需要已连接的 Shizuku。到「我的」连接后再看允许、忽略和系统默认。"))
            return
        }
        opJob?.cancel()
        _ui.value = _ui.value.copy(opQuery = OpQuery(op, loading = true))
        opJob = viewModelScope.launch(Dispatchers.IO) {
            val raw = Privilege(getApplication()).appopsQuery(op)
            val parsed = AppOpsClient.parseQuery(op, raw)
            withContext(Dispatchers.Main) {
                if (_ui.value.opQuery?.op == op) _ui.value = _ui.value.copy(opQuery = parsed)
            }
        }
    }

    fun appopsBatch(op: String, packages: List<String>, mode: String) {
        if (mode !in ShellUserService.MODES) return
        if (_ui.value.permBusy) {
            _ui.value = _ui.value.copy(message = "上一批还在改，请等它结束。")
            return
        }
        val self = getApplication<Application>().packageName
        val unique = packages.distinct().filter { it.isNotBlank() && it != self }
        if (unique.isEmpty()) {
            _ui.value = _ui.value.copy(message = "没有能改的应用。")
            return
        }
        if (_ui.value.shizuku != ShizukuKind.CONNECTED) {
            _ui.value = _ui.value.copy(message = "需要已连接的 Shizuku。没有连接时不会改权限。")
            return
        }
        _ui.value = _ui.value.copy(permBusy = true, message = "正在通过 Shizuku 修改 ${unique.size} 个应用…")
        viewModelScope.launch(Dispatchers.IO) {
            val privilege = Privilege(getApplication())
            var failed = 0
            for (pkg in unique) {
                val text = privilege.appopsSet(pkg, op, mode).orEmpty()
                val success = !text.contains("ERR") &&
                    !text.contains("Exception") &&
                    !text.contains("Error") &&
                    !text.contains("Security") &&
                    !text.contains("Unknown")
                if (!success) failed++
            }
            val parsed = AppOpsClient.parseQuery(op, privilege.appopsQuery(op))
            val landed = parsed.packages.count { it.packageName in unique.toSet() && it.mode == mode }
            val label = AppOpsClient.modeLabel(mode)
            val message = when {
                parsed.failed -> "已提交修改，但没能回读分类。不会把没确认的当成已改。"
                landed == 0 -> "没有改成「$label」。系统拒绝的不会当成已改。"
                failed == 0 && landed == unique.size -> "已把 $landed 个应用改成「$label」，回读一致。"
                else -> "回读有 $landed 个应用是「$label」。其余没改成，不会当成已改。"
            }
            withContext(Dispatchers.Main) {
                _ui.value = _ui.value.copy(opQuery = parsed, permBusy = false, message = message)
                log(message)
            }
        }
    }

    fun clearAppCache(pkg: String) {
        val self = getApplication<Application>().packageName
        if (pkg == self || _ui.value.shizuku != ShizukuKind.CONNECTED) {
            _ui.value = _ui.value.copy(message = "需要已连接的 Shizuku，并且不能清本应用。")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val text = Privilege(getApplication()).clearAppCache(pkg)?.trim().orEmpty()
            val message = when {
                text.startsWith("cleared") -> "已清掉缓存目录里的 ${text.substringAfter(" ").ifBlank { "0" }} 项。账号和文件还在。请再扫描核对。"
                text.contains("not root") -> "当前 Shizuku 不是 root，进不了这个应用的私有缓存。可以改用「修剪全部应用缓存」。"
                else -> "没有清掉缓存。${text.ifBlank { "没有返回结果" }.take(80)}"
            }
            withContext(Dispatchers.Main) {
                _ui.value = _ui.value.copy(message = message)
                log(message)
            }
        }
    }

    fun trimSystemCache() {
        if (_ui.value.shizuku != ShizukuKind.CONNECTED) {
            _ui.value = _ui.value.copy(message = "没有连接 Shizuku，不能修剪其他应用的缓存。")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val text = Privilege(getApplication()).trimCaches()
            val message = when {
                text == null -> "没连上 Shizuku，没有修剪缓存。"
                text.contains("ERR", true) || text.contains("Exception", true) || text.contains("Security", true) ->
                    "系统没有修剪缓存。${text.trim().take(80)}"
                else -> "已请求系统修剪各应用缓存，不会删除账号和文件。请再扫描一次看腾出多少。"
            }
            withContext(Dispatchers.Main) {
                _ui.value = _ui.value.copy(message = message)
                log(message)
            }
        }
    }

    fun takePending(): PendingIntent? {
        val value = pending
        pending = null
        return value
    }

    fun onSystemWriteResult(ok: Boolean) {
        val targeted = pendingUris
        val wasTrash = pendingTrash
        val wasUntrash = pendingUntrash
        pendingUris = emptyList()
        pendingTrash = false
        pendingUntrash = false
        if (targeted.isEmpty()) {
            _ui.value = _ui.value.copy(message = if (ok) "系统已确认，但没有对应的列表项。" else "系统未确认，未更改任何文件。")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val gone = if (wasUntrash) emptySet() else targeted.filter { !mediaStillThere(it) }.toSet()
            val acted = if (ok) targeted.toSet() else gone
            withContext(Dispatchers.Main) {
                if (acted.isEmpty()) {
                    _ui.value = _ui.value.copy(message = "系统未确认，未更改任何文件。")
                    return@withContext
                }
                val files = _ui.value.files.mapNotNull { item ->
                    if (item.uri !in acted) item
                    else if (wasUntrash) item.copy(bucket = restoredBucket(item))
                    else if (wasTrash) item.copy(bucket = "trash")
                    else null
                }
                val message = when {
                    wasUntrash -> "已把 ${acted.size} 个文件移出回收站。"
                    wasTrash -> "已从原分类移出 ${acted.size} 个文件，放到回收站。"
                    else -> "已从分类里去掉 ${acted.size} 个已删除的文件。"
                }
                _ui.value = _ui.value.copy(
                    files = files,
                    suggestions = _ui.value.suggestions.filterNot { it.fileUri != null && it.fileUri in acted && !wasTrash && !wasUntrash },
                    message = message,
                )
                log(message)
            }
        }
    }

    private fun restoredBucket(item: com.dearbaoba.phonestorageanalyzer.FileItem): String {
        return when {
            item.mime.startsWith("video") -> "video"
            item.mime.startsWith("audio") -> "audio"
            item.name.endsWith(".apk", true) -> "apk"
            item.mime.startsWith("image") || item.mime.isBlank() -> "image"
            else -> "document"
        }
    }

    private fun mediaStillThere(raw: String): Boolean {
        return try {
            getApplication<Application>().contentResolver.query(
                Uri.parse(raw),
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null,
            )?.use { it.moveToFirst() } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    fun requestShizukuPermission() {
        try {
            if (Shizuku.isPreV11()) {
                _ui.value = _ui.value.copy(message = "Shizuku 版本过旧，已保持降级。请更新官方版本后再试。")
                return
            }
            Shizuku.requestPermission(REQ)
        } catch (_: Throwable) {
            _ui.value = _ui.value.copy(message = "现在不能向 Shizuku 申请授权。请先在 Shizuku 里启动服务。")
        }
    }

    fun ensureResearch(pkg: String, force: Boolean = false) {
        if (!prefs.researchEnabled) return
        val app = _ui.value.apps.find { it.packageName == pkg } ?: return
        val existing = _ui.value.research[pkg]
        val fresh = existing != null && existing.versionCode == app.versionCode &&
            System.currentTimeMillis() - existing.checkedAt < 14L * 24 * 60 * 60 * 1000
        if (!force && fresh) return
        if (_ui.value.researchBusy == pkg) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.value = _ui.value.copy(researchBusy = pkg)
            val report = try {
                ResearchEngine(getApplication()).lookup(app, force)
            } catch (_: Throwable) {
                ResearchReport(pkg, app.versionCode, System.currentTimeMillis(), emptyList(), emptyList(), "未找到可信公开披露", "查询中断", false)
            }
            if (!prefs.researchEnabled) {
                _ui.value = _ui.value.copy(researchBusy = null, research = emptyMap())
                return@launch
            }
            _ui.value = _ui.value.copy(researchBusy = null, research = _ui.value.research + (pkg to report))
        }
    }

    fun ensureAppOps(pkg: String) {
        if (Access.shizuku(getApplication(), prefs.shizukuWasConnected) != ShizukuKind.CONNECTED) {
            _ui.value = _ui.value.copy(appOps = null)
            return
        }
        val current = _ui.value.appOps
        if (current != null && current.packageName == pkg && !current.loading) return
        _ui.value = _ui.value.copy(appOps = AppOpsUi(packageName = pkg, loading = true))
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = AppOpsClient(getApplication()).load(pkg)
            if (Access.shizuku(getApplication(), prefs.shizukuWasConnected) != ShizukuKind.CONNECTED) {
                _ui.value = _ui.value.copy(appOps = null)
            } else {
                _ui.value = _ui.value.copy(appOps = loaded, shellUid = loaded.shellUid)
            }
        }
    }

    fun reloadAppOps(pkg: String) {
        _ui.value = _ui.value.copy(appOps = null)
        ensureAppOps(pkg)
    }

    fun setAppOp(pkg: String, op: String, modeRaw: String, previous: String?) {
        val ops = _ui.value.appOps
        if (ops == null || ops.matesIncomplete || ops.failed) {
            _ui.value = _ui.value.copy(message = ops?.incompleteReason ?: "现在不能修改。")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = AppOpsClient(getApplication()).setAndRead(pkg, op, modeRaw, previous)
            if (Access.shizuku(getApplication(), prefs.shizukuWasConnected) != ShizukuKind.CONNECTED) {
                _ui.value = _ui.value.copy(appOps = null, message = "已断开，已回到未连接主态")
                return@launch
            }
            _ui.value = _ui.value.copy(appOps = result, message = result.note)
            log("尝试修改 $pkg 的 $op")
        }
    }

    fun writeExport(uri: Uri) {
        val snap = _ui.value
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val text = buildExport(snap)
                app.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    ?: error("no stream")
                withContext(Dispatchers.Main) {
                    _ui.value = _ui.value.copy(message = "已导出到你选择的位置。文件只含本次扫描摘要，没有上传。")
                }
                log("导出了本地扫描摘要")
            } catch (_: Throwable) {
                withContext(Dispatchers.Main) {
                    _ui.value = _ui.value.copy(message = "没能写入导出文件。扫描结果还在。")
                }
            }
        }
    }

    fun hashDuplicates() {
        val files = _ui.value.files
        if (files.isEmpty()) {
            _ui.value = _ui.value.copy(message = "还没有可核对的文件。先扫描，并且只对已经能读到的文件做哈希。")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val candidates = files
                .filter { it.bucket != "trash" && it.bytes in 1..200L * 1024 * 1024 }
                .groupBy { it.bytes }
                .filter { it.value.size > 1 }
                .values
                .flatten()
                .take(80)
            val groups = HashMap<String, MutableList<String>>()
            for (file in candidates) {
                val hash = sha256(app, Uri.parse(file.uri)) ?: continue
                groups.getOrPut(hash) { mutableListOf() }.add(file.uri)
            }
            val notes = HashMap<String, String>()
            var index = 1
            groups.filterValues { it.size > 1 }.forEach { (hash, uris) ->
                val label = "重复组 $index · ${uris.size} 个 · ${hash.take(8)} · 低置信度，不自动删除"
                uris.forEach { notes[it] = label }
                index++
            }
            val updated = _ui.value.files.map { item ->
                val note = notes[item.uri]
                if (note != null) item.copy(note = note) else item.copy(note = "")
            }
            withContext(Dispatchers.Main) {
                _ui.value = _ui.value.copy(
                    files = updated,
                    message = if (notes.isEmpty()) "大小相同的文件里没有相同哈希。没有删除任何文件。" else "标出 ${notes.size} 个哈希相同的文件，已按重复组分开。没有删除。",
                )
            }
        }
    }

    private fun invalidateDirs(apps: List<AppRow>): List<AppRow> {
        return apps.map { app ->
            app.copy(
                directories = app.directories.map { dir ->
                    if (dir.viaShizuku && dir.state == DirState.SCANNED) {
                        dir.copy(
                            state = DirState.SHIZUKU_DEAD,
                            bytes = null,
                            overlapNote = null,
                            reason = "曾经扫到，现已断开。旧大小作废。",
                        )
                    } else {
                        dir
                    }
                },
            )
        }
    }

    private fun log(line: String) {
        val stamp = formatWhen(System.currentTimeMillis())
        prefs.actionLog = prefs.actionLog + "$stamp $line"
        _ui.value = _ui.value.copy(actionLog = prefs.actionLog)
    }

    private fun buildExport(snap: Snapshot): String = buildString {
        appendLine("存储分析本地导出")
        appendLine("时间 ${formatWhen(snap.scannedAt)}")
        appendLine(Copy.NOT_FULL_SCAN)
        appendLine("Shizuku ${snap.shizuku}")
        snap.volumes.forEach { appendLine("卷 ${it.label} 总 ${it.total} 可用 ${it.free}") }
        snap.categories.forEach { appendLine("分类 ${it.label} ${it.bytes ?: "无"} ${it.note}") }
        appendLine("应用 ${snap.apps.size}")
        snap.apps.take(80).forEach { appendLine("${it.label}\t${it.packageName}\t${it.displayBytes()}") }
        appendLine("以上不是整机清单。")
    }

    private fun sha256(app: Application, uri: Uri): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            app.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            } ?: return null
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            null
        }
    }

    override fun onCleared() {
        try {
            Shizuku.removeRequestPermissionResultListener(permListener)
            Shizuku.removeBinderDeadListener(deadListener)
            Shizuku.removeBinderReceivedListener(receivedListener)
        } catch (_: Throwable) {
        }
        nasSession.close()
        nasDispatcher.close()
        super.onCleared()
    }

    private fun initial(): Snapshot {
        return Snapshot(
            researchEnabled = prefs.researchEnabled,
            themeMode = prefs.themeMode,
            onboardingDone = prefs.onboardingDone,
            visibilityIncomplete = !BuildConfig.FULL_VIS,
            actionLog = prefs.actionLog,
        )
    }

    companion object {
        private const val REQ = 2601
    }
}
