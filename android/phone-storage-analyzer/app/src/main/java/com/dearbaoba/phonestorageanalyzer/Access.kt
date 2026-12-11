package com.dearbaoba.phonestorageanalyzer

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import rikka.shizuku.Shizuku

object Access {
    fun usageGranted(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun visual(context: Context): VisualAccess {
        val sdk = Build.VERSION.SDK_INT
        if (sdk >= 34) {
            val images = granted(context, android.Manifest.permission.READ_MEDIA_IMAGES)
            val video = granted(context, android.Manifest.permission.READ_MEDIA_VIDEO)
            if (images && video) return VisualAccess.FULL
            if (granted(context, android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) {
                return VisualAccess.PARTIAL
            }
            return VisualAccess.NONE
        }
        if (sdk >= 33) {
            val images = granted(context, android.Manifest.permission.READ_MEDIA_IMAGES)
            val video = granted(context, android.Manifest.permission.READ_MEDIA_VIDEO)
            return if (images && video) VisualAccess.FULL else VisualAccess.NONE
        }
        return if (granted(context, android.Manifest.permission.READ_EXTERNAL_STORAGE)) {
            VisualAccess.FULL
        } else {
            VisualAccess.NONE
        }
    }

    fun audioGranted(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            granted(context, android.Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            granted(context, android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun mesGranted(): Boolean = Environment.isExternalStorageManager()

    fun mediaManageGranted(context: Context): Boolean {
        return try {
            MediaStore.canManageMedia(context)
        } catch (_: Throwable) {
            false
        }
    }

    fun installAllowed(context: Context): Boolean {
        return try {
            context.packageManager.canRequestPackageInstalls()
        } catch (_: Throwable) {
            false
        }
    }

    fun shizuku(context: Context, wasConnected: Boolean): ShizukuKind {
        val installed = try {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        if (!installed) return ShizukuKind.NOT_INSTALLED
        val alive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!alive) {
            return if (wasConnected) ShizukuKind.DISCONNECTED else ShizukuKind.INSTALLED_NOT_STARTED
        }
        val preV11 = try {
            Shizuku.isPreV11()
        } catch (_: Throwable) {
            false
        }
        if (preV11) return ShizukuKind.UNAUTHORIZED
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        return if (granted) ShizukuKind.CONNECTED else ShizukuKind.UNAUTHORIZED
    }

    fun visualLabel(v: VisualAccess): String = when (v) {
        VisualAccess.FULL -> "全部项目"
        VisualAccess.PARTIAL -> "仅所选"
        VisualAccess.NONE -> "未授予"
    }

    fun shizukuChip(kind: ShizukuKind): String = when (kind) {
        ShizukuKind.NOT_INSTALLED -> "未连接"
        ShizukuKind.INSTALLED_NOT_STARTED -> Copy.INSTALLED_NOT_STARTED
        ShizukuKind.UNAUTHORIZED -> "未授权"
        ShizukuKind.CONNECTED -> "已连接"
        ShizukuKind.DISCONNECTED -> "未连接"
    }

    fun shizukuTone(kind: ShizukuKind): Tone = when (kind) {
        ShizukuKind.CONNECTED -> Tone.GRANTED
        ShizukuKind.INSTALLED_NOT_STARTED -> Tone.AMBER
        ShizukuKind.DISCONNECTED -> Tone.AMBER
        else -> Tone.MUTED
    }

    fun scanPhrase(kind: ShizukuKind): String = when (kind) {
        ShizukuKind.INSTALLED_NOT_STARTED -> Copy.INSTALLED_NOT_STARTED
        ShizukuKind.DISCONNECTED -> Copy.DISCONNECTED_SKIPPED
        ShizukuKind.CONNECTED -> Copy.CONNECTED_DONE
        else -> Copy.SKIPPED_OPTIONAL
    }

    private fun granted(context: Context, perm: String): Boolean {
        return context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }
}
