package com.dearbaoba.phonestorageanalyzer

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class Privilege(private val context: Context) {
    fun measureExternal(): String? {
        val service = bind() ?: return null
        return try {
            service.measureExternal()
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun measure(path: String): Measure {
        val service = bind() ?: return Measure.Denied("没有连上 Shizuku 用户服务")
        return try {
            when (val value = service.measure(path)) {
                in 0..Long.MAX_VALUE -> Measure.Scanned(value)
                ShellUserService.MISSING -> Measure.Denied("目录不存在或不是目录")
                ShellUserService.REFUSED -> Measure.Denied("路径不在允许范围内")
                else -> Measure.Denied("权限被拒绝、超时或无法区分空结果")
            }
        } catch (t: Throwable) {
            clear()
            Measure.Denied(t.javaClass.simpleName)
        }
    }

    fun shellUid(): Int? {
        val service = bind() ?: return null
        return try {
            service.shellUid()
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun appopsGet(packageName: String): String? {
        val service = bind() ?: return null
        return try {
            service.appopsGet(packageName)
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun appopsSet(packageName: String, op: String, mode: String): String? {
        val service = bind() ?: return null
        return try {
            service.appopsSet(packageName, op, mode)
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun appopsQuery(op: String): String? {
        val service = bind() ?: return null
        return try {
            service.appopsQuery(op)
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun packageCommand(action: String, packageName: String): String? {
        val service = bind() ?: return null
        return try {
            service.packageCommand(action, packageName)
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun runtimePerm(action: String, packageName: String, permission: String): String? {
        val service = bind() ?: return null
        return try {
            service.runtimePerm(action, packageName, permission)
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun clearAppCache(packageName: String): String? {
        val service = bind() ?: return null
        return try {
            service.clearAppCache(packageName)
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    fun trimCaches(): String? {
        val service = bind() ?: return null
        return try {
            service.trimCaches()
        } catch (_: Throwable) {
            clear()
            null
        }
    }

    private fun bind(): IShellService? {
        cached()?.let { return it }
        if (!ready()) return null
        val latch = CountDownLatch(1)
        val holder = AtomicReference<IBinder>()
        val args = Shizuku.UserServiceArgs(ComponentName(context, ShellUserService::class.java))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
            .tag("psa-shell")
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                holder.set(service)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName) {
                synchronized(lock) { service = null }
            }
        }
        return try {
            Shizuku.bindUserService(args, connection)
            if (!latch.await(8, TimeUnit.SECONDS)) {
                null
            } else {
                val bound = IShellService.Stub.asInterface(holder.get())
                synchronized(lock) { service = bound }
                bound
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun cached(): IShellService? {
        val current = service ?: return null
        return if (current.asBinder().isBinderAlive) current else {
            clear()
            null
        }
    }

    private fun clear() {
        synchronized(lock) { service = null }
    }

    private fun ready(): Boolean {
        return try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private val lock = Any()
        @Volatile private var service: IShellService? = null
    }
}

sealed class Measure {
    data class Scanned(val bytes: Long) : Measure()
    data class Denied(val why: String) : Measure()
}
