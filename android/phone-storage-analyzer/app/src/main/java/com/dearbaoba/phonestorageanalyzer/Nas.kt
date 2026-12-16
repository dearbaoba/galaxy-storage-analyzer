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
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Properties
import kotlin.coroutines.resume

data class NasHost(val name: String, val host: String)

data class NasEntry(val name: String, val directory: Boolean, val size: Long, val path: String)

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
