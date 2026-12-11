package com.dearbaoba.phonestorageanalyzer

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Started by Shizuku as shell or root. Not a normal app process.
 * Refuses /data/user even when the uid is 0.
 */
class ShellUserService : IShellService.Stub() {
    override fun destroy() {
        System.exit(0)
    }

    override fun measureExternal(): String {
        val pool = Executors.newFixedThreadPool(2)
        return try {
            val data = pool.submit(Callable { depthOne("/storage/emulated/0/Android/data") })
            val obb = pool.submit(Callable { depthOne("/storage/emulated/0/Android/obb") })
            val sb = StringBuilder()
            data.get(18, TimeUnit.SECONDS)?.forEach { (pkg, bytes) ->
                sb.append("data\t").append(bytes).append('\t').append(pkg).append('\n')
            }
            obb.get(18, TimeUnit.SECONDS)?.forEach { (pkg, bytes) ->
                sb.append("obb\t").append(bytes).append('\t').append(pkg).append('\n')
            }
            if (sb.isEmpty()) "ERR empty" else sb.toString()
        } catch (_: Throwable) {
            "ERR timeout"
        } finally {
            pool.shutdownNow()
        }
    }

    private fun depthOne(root: String): Map<String, Long>? {
        val direct = readDu(arrayOf("du", "-d", "1", "-k", root), root)
        if (!direct.isNullOrEmpty()) return direct
        return readDu(arrayOf("sh", "-c", "for d in '$root'/*/; do du -sk \"\$d\"; done"), root)
    }

    private fun readDu(argv: Array<String>, root: String): Map<String, Long>? {
        return try {
            val process = Runtime.getRuntime().exec(argv)
            val finished = process.waitFor(16, TimeUnit.SECONDS)
            val out = process.inputStream.bufferedReader().readText()
            if (!finished) {
                process.destroy()
                return null
            }
            val map = HashMap<String, Long>()
            for (line in out.lineSequence()) {
                val kb = line.substringBefore('\t').substringBefore(' ').trim().toLongOrNull() ?: continue
                if (kb < 0) continue
                val path = line.substringAfter('\t').substringAfter(' ').trim().trimEnd('/')
                if (path == root) continue
                val name = path.substringAfterLast('/')
                if (!pkgOk(name)) continue
                map[name] = kb * 1024
            }
            if (map.isEmpty() && process.exitValue() != 0) return null
            map
        } catch (_: Throwable) {
            null
        }
    }

    override fun measure(path: String): Long {
        if (!allowedDir(path)) return REFUSED
        val dir = File(path)
        if (!dir.isDirectory) return MISSING
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("du", "-sk", path))
            val finished = process.waitFor(6, TimeUnit.SECONDS)
            val err = process.errorStream.bufferedReader().readText()
            val out = process.inputStream.bufferedReader().readText()
            if (!finished) {
                process.destroy()
                return DENIED
            }
            if (process.exitValue() != 0 || err.contains("Permission denied", true) || err.contains("denied", true)) {
                return DENIED
            }
            val kb = out.trim().substringBefore('\t').substringBefore(' ').toLongOrNull() ?: return DENIED
            if (kb < 0) DENIED else kb * 1024
        } catch (_: Throwable) {
            DENIED
        }
    }

    override fun appopsGet(packageName: String): String {
        if (!pkgOk(packageName)) return "ERR invalid package"
        return run(arrayOf("appops", "get", "--user", "0", packageName))
    }

    override fun appopsSet(packageName: String, op: String, mode: String): String {
        if (!pkgOk(packageName) || !opOk(op) || mode !in MODES) return "ERR rejected"
        return run(arrayOf("appops", "set", "--user", "0", packageName, op, mode))
    }

    override fun appopsQuery(op: String): String {
        if (!opOk(op)) return "ERR rejected"
        val script = "pm list packages --user 0 | while IFS= read -r line; do pkg=\${line#package:}; echo \"PKG \$pkg\"; appops get --user 0 \"\$pkg\" $op 2>&1; done"
        return run(arrayOf("sh", "-c", script), 90, 1_500_000)
    }

    override fun shellUid(): Int = android.os.Process.myUid()

    override fun trimCaches(): String {
        return run(arrayOf("pm", "trim-caches", "1099511627776"))
    }

    override fun packageCommand(action: String, packageName: String): String {
        if (!pkgOk(packageName) || packageName in PROTECTED) return "ERR protected"
        val argv = when (action) {
            "disable" -> arrayOf("pm", "disable-user", "--user", "0", packageName)
            "enable" -> arrayOf("pm", "enable", "--user", "0", packageName)
            "force-stop" -> arrayOf("am", "force-stop", packageName)
            "clear" -> arrayOf("pm", "clear", "--user", "0", packageName)
            "restrict" -> arrayOf("am", "set-standby-bucket", "--user", "0", packageName, "restricted")
            "unrestrict" -> arrayOf("am", "set-standby-bucket", "--user", "0", packageName, "active")
            else -> return "ERR rejected"
        }
        return run(argv)
    }

    override fun runtimePerm(action: String, packageName: String, permission: String): String {
        if (action != "grant" && action != "revoke") return "ERR rejected"
        if (!pkgOk(packageName) || packageName in PROTECTED) return "ERR protected"
        if (permission !in RuntimePerms.NAMES) return "ERR rejected"
        val cmd = runCode(arrayOf("pm", action, "--user", "0", packageName, permission))
        val bad = cmd.code != 0 ||
            cmd.text.contains("Exception", true) ||
            cmd.text.contains("Security", true) ||
            cmd.text.contains("Error:", true) ||
            cmd.text.contains("not a changeable", true) ||
            cmd.text.contains("has not requested", true)
        return if (bad) "ERR ${cmd.code} ${cmd.text.replace('\n', ' ').take(160)}" else "OK"
    }

    override fun clearAppCache(packageName: String): String {
        if (!pkgOk(packageName) || packageName in PROTECTED) return "ERR protected"
        if (android.os.Process.myUid() != 0) return "ERR not root"
        val targets = listOf(
            "/data/user/0/$packageName/cache",
            "/data/user/0/$packageName/code_cache",
        )
        var removed = 0
        for (expected in targets) {
            val dir = File(expected)
            val canon = try {
                dir.canonicalPath
            } catch (_: Throwable) {
                return "ERR path"
            }
            if (canon != expected || !dir.isDirectory) continue
            val kids = dir.listFiles() ?: continue
            for (child in kids) {
                val childPath = try {
                    child.canonicalPath
                } catch (_: Throwable) {
                    continue
                }
                if (!childPath.startsWith("$expected/")) continue
                if (child.deleteRecursively()) removed++
            }
        }
        return "cleared $removed"
    }

    private fun run(argv: Array<String>, timeoutSec: Long = 8, maxChars: Int = 48_000): String {
        val cmd = runCode(argv, timeoutSec, maxChars)
        return if (cmd.code == 124) "ERR timeout" else cmd.text
    }

    private class Cmd(val code: Int, val text: String)

    private fun runCode(argv: Array<String>, timeoutSec: Long = 8, maxChars: Int = 48_000): Cmd {
        return try {
            val process = Runtime.getRuntime().exec(argv)
            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            val text = (process.inputStream.bufferedReader().readText() + "\n" + process.errorStream.bufferedReader().readText()).trim()
            if (!finished) {
                process.destroy()
                Cmd(124, "ERR timeout")
            } else {
                Cmd(process.exitValue(), text.take(maxChars))
            }
        } catch (t: Throwable) {
            Cmd(1, t.javaClass.simpleName ?: "error")
        }
    }

    private fun allowedDir(path: String): Boolean {
        if (path.contains("..") || path.contains("\u0000")) return false
        if (path.startsWith("/data/")) return false
        val data = "/storage/emulated/0/Android/data/"
        val obb = "/storage/emulated/0/Android/obb/"
        val rest = when {
            path.startsWith(data) -> path.removePrefix(data)
            path.startsWith(obb) -> path.removePrefix(obb)
            else -> return false
        }
        return pkgOk(rest) && !rest.contains("/")
    }

    private fun pkgOk(pkg: String): Boolean = PKG.matches(pkg)

    private fun opOk(op: String): Boolean = OP.matches(op)

    companion object {
        const val REFUSED = -1L
        const val MISSING = -2L
        const val DENIED = -3L
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        private val OP = Regex("^[A-Za-z0-9_.:]+$")
        val MODES = setOf("allow", "ignore", "deny", "default", "foreground")
        val MODE_ORDER = listOf("allow", "ignore", "deny", "default", "foreground")
        private val PROTECTED = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.android.providers.settings",
            "com.samsung.android.incallui",
            "com.dearbaoba.phonestorageanalyzer",
        )
    }
}
