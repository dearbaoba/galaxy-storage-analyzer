package com.dearbaoba.phonestorageanalyzer

import android.app.Application
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Properties
import kotlin.coroutines.resume

data class NasHost(val name: String, val host: String)

data class NasEntry(val name: String, val directory: Boolean, val size: Long, val path: String)

data class NasFolderSize(val name: String, val bytes: Long)

data class NasDupe(val bytes: Long, val paths: List<String>, val verified: Boolean)

data class NasReport(
    val files: Int,
    val bytes: Long,
    val capped: Boolean,
    val folders: List<NasFolderSize>,
    val large: List<NasEntry>,
    val dupes: List<NasDupe>,
    val names: List<NasEntry>,
)

data class NasDir(val share: String, val path: String, val name: String, val bytes: Long)

data class NasFile(val share: String, val dir: String, val name: String, val bytes: Long)

data class NasCategory(val id: String, val label: String, val bytes: Long, val count: Int)

data class NasOverview(
    val bytes: Long,
    val files: Int,
    val capped: Boolean,
    val categories: List<NasCategory>,
    val dirs: List<NasDir>,
    val skipped: List<String>,
    val listed: List<NasFile> = emptyList(),
)

private val nasLabels = listOf(
    "images" to "图片",
    "videos" to "视频",
    "audio" to "音频",
    "docs" to "文档",
    "archive" to "压缩包",
    "apk" to "安装包",
    "other" to "其他",
)

fun okNasName(name: String): Boolean {
    if (name.isBlank() || name.length > 180) return false
    if (name == "." || name == ".." || name.endsWith(".")) return false
    return !name.any { it == '/' || it == '\\' || it == '\u0000' }
}

data class NasTask(
    val id: Long,
    val kind: String,
    val name: String,
    val done: Long = 0,
    val total: Long = 0,
    val state: String = "wait",
    val detail: String = "",
)

data class NasCred(val user: String, val domain: String, val password: String)

data class NasUi(
    val scanning: Boolean = false,
    val hosts: List<NasHost> = emptyList(),
    val connecting: Boolean = false,
    val connectedHost: String? = null,
    val shares: List<String> = emptyList(),
    val share: String? = null,
    val path: String = "",
    val entries: List<NasEntry> = emptyList(),
    val listing: Boolean = false,
    val opening: Boolean = false,
    val openPath: String? = null,
    val note: String? = null,
    val page: String = "browse",
    val report: NasReport? = null,
    val analyzing: Boolean = false,
    val seen: Int = 0,
    val transfer: String? = null,
    val tasks: List<NasTask> = emptyList(),
    val overview: NasOverview? = null,
    val focusShare: String? = null,
    val focusPath: String = "",
)

class NasSecrets(context: Context) {
    private val prefs = try {
        val master = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context,
            "psa_nas",
            master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (_: Throwable) {
        null
    }

    fun get(host: String): NasCred? {
        val raw = prefs?.getString(host, null) ?: return null
        val parts = raw.split("\u0000", limit = 3)
        if (parts.size < 3) return null
        return NasCred(parts[0], parts[1], parts[2])
    }

    fun save(host: String, cred: NasCred) {
        prefs?.edit()?.putString(host, listOf(cred.user, cred.domain, cred.password).joinToString("\u0000"))?.apply()
        prefs?.edit()?.putString("last", host)?.apply()
    }

    fun lastHost(): String? = prefs?.getString("last", null)
}

class NasSession {
    private var context: CIFSContext? = null
    private var root: SmbFile? = null
    private val nodes = HashMap<String, SmbFile>()

    fun close() {
        nodes.clear()
        root = null
        try { context?.close() } catch (_: Throwable) {}
        context = null
    }

    fun connect(address: String, cred: NasCred): List<String> {
        close()
        val props = Properties()
        props.setProperty("jcifs.smb.client.minVersion", "SMB202")
        props.setProperty("jcifs.smb.client.maxVersion", "SMB311")
        props.setProperty("jcifs.smb.client.enableSMB2", "true")
        props.setProperty("jcifs.smb.client.dfs.disabled", "false")
        props.setProperty("jcifs.smb.client.responseTimeout", "12000")
        props.setProperty("jcifs.smb.client.connTimeout", "8000")
        val base = BaseContext(PropertyConfiguration(props))
        val auth = if (cred.user.isBlank()) {
            NtlmPasswordAuthenticator("", "", "")
        } else {
            NtlmPasswordAuthenticator(cred.domain.ifBlank { null }, cred.user, cred.password)
        }
        context = base.withCredentials(auth)
        val baseFile = SmbFile("smb://$address/", context)
        root = baseFile
        return baseFile.listFiles().orEmpty().mapNotNull { file ->
            val name = clean(file.name)
            if (name.isBlank() || name.equals("IPC$", true)) null else {
                nodes[key(name, "")] = file
                name
            }
        }.distinct().sorted()
    }

    fun list(share: String, path: String): List<NasEntry> {
        val dir = nodes[key(share, path)] ?: if (path.isEmpty()) rememberShare(share) else error("请从上一级重新进去")
        return dir.listFiles().orEmpty().mapNotNull { file ->
            val name = clean(file.name)
            if (name.isBlank() || name == "." || name == "..") return@mapNotNull null
            val child = if (path.isEmpty()) name else "$path/$name"
            nodes[key(share, child)] = file
            val directory = try {
                file.isDirectory
            } catch (_: Throwable) {
                file.name.endsWith("/")
            }
            val size = if (directory) 0L else try { file.length() } catch (_: Throwable) { 0L }
            NasEntry(name, directory, size, child)
        }.sortedWith(compareBy<NasEntry> { !it.directory }.thenBy { it.name.lowercase() })
    }

    fun copy(share: String, path: String, dest: File) {
        val remote = nodes[key(share, path)] ?: error("请从列表里重新打开这个文件")
        dest.parentFile?.mkdirs()
        remote.inputStream.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
    }

    fun writeTo(share: String, path: String, output: OutputStream, onBytes: (Long) -> Unit) {
        val remote = nodes[key(share, path)] ?: error("请从列表里重新打开这个文件")
        remote.inputStream.use { input -> copyStream(input, output, onBytes) }
    }

    fun upload(share: String, path: String, name: String, input: InputStream, onBytes: (Long) -> Unit) {
        if (!okNasName(name)) error("文件名不对")
        val parent = nodes[key(share, path)] ?: error("请先打开这个目录")
        val dest = SmbFile(parent, name)
        dest.outputStream.use { output -> copyStream(input, output, onBytes) }
        nodes[key(share, childPath(path, name))] = dest
    }

    fun mkdir(share: String, path: String, name: String) {
        if (!okNasName(name)) error("文件夹名不对")
        val parent = nodes[key(share, path)] ?: error("请先打开这个目录")
        val dest = SmbFile(parent, "$name/")
        dest.mkdir()
        nodes[key(share, childPath(path, name))] = dest
    }

    fun rename(share: String, entry: NasEntry, name: String) {
        if (!okNasName(name)) error("名字不对")
        val remote = nodes[key(share, entry.path)] ?: error("请重新打开这一项")
        val parentPath = entry.path.substringBeforeLast('/', "")
        val parent = nodes[key(share, parentPath)] ?: error("找不到上一级")
        val dest = SmbFile(parent, if (entry.directory) "$name/" else name)
        remote.renameTo(dest)
        nodes.remove(key(share, entry.path))
        nodes[key(share, childPath(parentPath, name))] = dest
    }

    fun delete(share: String, entry: NasEntry) {
        val remote = nodes[key(share, entry.path)] ?: error("请重新打开这一项")
        if (entry.directory) deleteTree(remote) else remote.delete()
        val prefix = key(share, entry.path)
        nodes.keys.filter { it == prefix || it.startsWith("$prefix/") }.forEach { nodes.remove(it) }
    }

    fun analyze(share: String, alive: () -> Boolean, progress: (Int, Long) -> Unit): NasReport {
        rememberShare(share)
        val files = ArrayList<NasEntry>()
        val folderBytes = HashMap<String, Long>()
        val seenDirs = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.add("")
        var seen = 0
        var bytes = 0L
        var capped = false
        while (stack.isNotEmpty() && alive() && !capped) {
            val dir = stack.removeFirst()
            if (!seenDirs.add(dir)) continue
            val entries = try {
                list(share, dir)
            } catch (_: Throwable) {
                continue
            }
            for (entry in entries) {
                if (!alive()) break
                seen++
                if (entry.directory) {
                    stack.add(entry.path)
                } else {
                    files.add(entry)
                    bytes += entry.size
                    var parent = entry.path.substringBeforeLast('/', "")
                    while (true) {
                        folderBytes[parent] = (folderBytes[parent] ?: 0L) + entry.size
                        if (parent.isEmpty()) break
                        parent = parent.substringBeforeLast('/', "")
                    }
                }
                if (seen % 25 == 0) progress(seen, bytes)
            }
        }
        if (!alive()) capped = true
        progress(seen, bytes)
        val folders = folderBytes
            .filter { (path, _) -> path.isNotEmpty() && '/' !in path }
            .map { (path, size) -> NasFolderSize(path, size) }
            .sortedByDescending { it.bytes }
            .take(30)
        val dupes = if (alive()) findDupes(share, files, alive) else emptyList()
        return NasReport(
            files = files.size,
            bytes = bytes,
            capped = capped,
            folders = folders,
            large = files.sortedByDescending { it.size }.take(30),
            dupes = dupes,
            names = files,
        )
    }

    fun analyzeAll(shares: List<String>, alive: () -> Boolean, progress: (NasOverview, Int) -> Unit): NasOverview {
        val cats = linkedMapOf("images" to 0L, "videos" to 0L, "audio" to 0L, "docs" to 0L, "archive" to 0L, "apk" to 0L, "other" to 0L)
        val counts = linkedMapOf("images" to 0, "videos" to 0, "audio" to 0, "docs" to 0, "archive" to 0, "apk" to 0, "other" to 0)
        val finished = ArrayList<NasDir>()
        val found = ArrayList<NasFile>()
        val skipped = ArrayList<String>()
        var files = 0
        var bytes = 0L
        var seen = 0
        for (share in shares) {
            if (!alive()) break
            val folderBytes = HashMap<String, Long>()
            val folderNames = HashMap<String, String>()
            folderBytes[""] = 0L
            folderNames[""] = share
            try {
                rememberShare(share)
            } catch (_: Throwable) {
                skipped.add(share)
                continue
            }
            val seenDirs = HashSet<String>()
            val stack = ArrayDeque<String>()
            stack.add("")
            var rootFailed = false
            while (stack.isNotEmpty() && alive()) {
                val dir = stack.removeFirst()
                if (!seenDirs.add(dir)) continue
                val entries = try {
                    list(share, dir)
                } catch (_: Throwable) {
                    if (dir.isEmpty()) rootFailed = true
                    continue
                }
                for (entry in entries) {
                    if (!alive()) break
                    seen++
                    if (entry.directory) {
                        folderNames[entry.path] = entry.name
                        folderBytes.putIfAbsent(entry.path, 0L)
                        stack.add(entry.path)
                    } else {
                        files++
                        bytes += entry.size
                        val parent = entry.path.substringBeforeLast('/', "")
                        found.add(NasFile(share, parent, entry.name, entry.size))
                        val kind = nasKind(entry.name)
                        cats[kind] = (cats[kind] ?: 0L) + entry.size
                        counts[kind] = (counts[kind] ?: 0) + 1
                        var folder = parent
                        while (true) {
                            folderBytes[folder] = (folderBytes[folder] ?: 0L) + entry.size
                            if (folder.isEmpty()) break
                            folder = folder.substringBeforeLast('/', "")
                        }
                    }
                    if (seen % 200 == 0) {
                        progress(overviewOf(finished + currentDirs(share, folderBytes, folderNames), cats, counts, files, bytes, skipped), seen)
                    }
                }
            }
            if (rootFailed) skipped.add(share)
            finished.addAll(currentDirs(share, folderBytes, folderNames))
        }
        val overview = overviewOf(finished, cats, counts, files, bytes, skipped, found)
        if (alive()) progress(overview, seen)
        return overview
    }

    private fun currentDirs(share: String, bytes: Map<String, Long>, names: Map<String, String>): List<NasDir> {
        return bytes.map { (path, size) ->
            NasDir(share, path, names[path] ?: path.substringAfterLast('/', share), size)
        }
    }

    private fun overviewOf(
        dirs: List<NasDir>,
        cats: Map<String, Long>,
        counts: Map<String, Int>,
        fileCount: Int,
        bytes: Long,
        skipped: List<String>,
        found: List<NasFile> = emptyList(),
    ): NasOverview {
        val categories = nasLabels.mapNotNull { (id, label) ->
            val size = cats[id] ?: 0L
            val count = counts[id] ?: 0
            if (size <= 0L && count == 0) null else NasCategory(id, label, size, count)
        }
        return NasOverview(bytes, fileCount, false, categories, dirs, skipped.distinct(), found)
    }

    private fun nasKind(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng", "raw", "cr2", "nef" -> "images"
            "mp4", "mkv", "mov", "avi", "webm", "m4v", "ts", "wmv", "flv" -> "videos"
            "mp3", "flac", "wav", "aac", "m4a", "ogg", "opus" -> "audio"
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "rtf" -> "docs"
            "zip", "rar", "7z", "tar", "gz", "bz2", "xz" -> "archive"
            "apk" -> "apk"
            else -> "other"
        }
    }

    private fun findDupes(share: String, files: List<NasEntry>, alive: () -> Boolean): List<NasDupe> {
        val out = ArrayList<NasDupe>()
        var hashed = 0
        files.filter { it.size in 1..(32L * 1024 * 1024) }
            .groupBy { it.size }
            .filter { it.value.size in 2..6 }
            .toList()
            .sortedByDescending { it.first }
            .forEach { (_, group) ->
                if (!alive() || hashed >= 40 || out.size >= 20) return@forEach
                val digests = group.mapNotNull { entry ->
                    if (!alive() || hashed >= 40) return@mapNotNull null
                    hashed++
                    val hash = sha(share, entry.path) ?: return@mapNotNull null
                    hash to entry.path
                }
                digests.groupBy({ it.first }, { it.second }).filter { it.value.size > 1 }.forEach { (_, paths) ->
                    out.add(NasDupe(group.first().size, paths, true))
                }
            }
        if (out.size < 20) {
            files.filter { it.size > 0 }
                .groupBy { it.size to it.name.lowercase() }
                .filter { it.value.size > 1 }
                .values
                .take(20 - out.size)
                .forEach { group ->
                    out.add(NasDupe(group.first().size, group.map { it.path }, false))
                }
        }
        return out
    }

    private fun sha(share: String, path: String): String? {
        val remote = nodes[key(share, path)] ?: return null
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            remote.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun deleteTree(file: SmbFile) {
        val kids = try { file.listFiles() } catch (_: Throwable) { null }
        kids?.forEach { kid ->
            val directory = try { kid.isDirectory } catch (_: Throwable) { kid.name.endsWith("/") }
            if (directory) deleteTree(kid) else kid.delete()
        }
        file.delete()
    }

    private fun copyStream(input: InputStream, output: OutputStream, onBytes: (Long) -> Unit) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
            total += n
            if (total % (256 * 1024) < 64 * 1024) onBytes(total)
        }
        onBytes(total)
    }

    private fun childPath(path: String, name: String) = if (path.isEmpty()) name else "$path/$name"

    private fun rememberShare(share: String): SmbFile {
        val base = root ?: error("没有连上")
        val file = SmbFile(base, if (share.endsWith("/")) share else "$share/")
        nodes[key(share, "")] = file
        return file
    }

    private fun key(share: String, path: String) = "$share\u0000$path"

    private fun clean(name: String) = name.trim().trimEnd('/', '\\')
}

object NasFinder {
    suspend fun find(app: Application): List<NasHost> = withContext(Dispatchers.IO) {
        val self = localV4(app)
        val prefix = self?.substringBeforeLast('.', "")?.takeIf { it.isNotBlank() }?.let { "$it." }
        val announced = announce(app)
        val probed = if (prefix == null) emptyList() else probe(prefix, self)
        val merged = linkedMapOf<String, NasHost>()
        announced.forEach { merged[it.host] = it }
        probed.forEach { host -> if (host !in merged) merged[host] = NasHost(host, host) }
        merged.values.toList()
    }

    private fun localV4(app: Application): String? {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return null
        val network = cm.activeNetwork ?: return null
        val props = cm.getLinkProperties(network) ?: return null
        return props.linkAddresses
            .map { it.address }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?.hostAddress
    }

    private suspend fun announce(app: Application): List<NasHost> {
        val found = java.util.Collections.synchronizedList(mutableListOf<NasHost>())
        val nsd = app.getSystemService(NsdManager::class.java) ?: return emptyList()
        withTimeoutOrNull(4_000) {
            suspendCancellableCoroutine { cont ->
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                    override fun onDiscoveryStarted(serviceType: String) {}
                    override fun onDiscoveryStopped(serviceType: String) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        val handler = Handler(Looper.getMainLooper())
                        handler.post {
                            try {
                                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                                    override fun onServiceResolved(info: NsdServiceInfo) {
                                        val host = info.host?.hostAddress ?: return
                                        found.add(NasHost(info.serviceName ?: host, host))
                                    }
                                })
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
                try {
                    nsd.discoverServices("_smb._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
                } catch (_: Throwable) {
                    if (cont.isActive) cont.resume(Unit)
                    return@suspendCancellableCoroutine
                }
                cont.invokeOnCancellation {
                    try { nsd.stopServiceDiscovery(listener) } catch (_: Throwable) {}
                }
            }
        }
        return found.distinctBy { it.host }
    }

    private suspend fun probe(prefix: String, self: String?): List<String> = coroutineScope {
        val gate = Semaphore(48)
        (1..254).map { index ->
            async(Dispatchers.IO) {
                val host = "$prefix$index"
                if (host == self) return@async null
                gate.withPermit {
                    try {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress(host, 445), 280)
                            host
                        }
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull()
    }
}
