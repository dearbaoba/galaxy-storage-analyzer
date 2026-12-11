package com.dearbaoba.phonestorageanalyzer

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.Settings
import android.widget.Toast

object Intents {
    fun appDetails(pkg: String): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$pkg")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun requestUninstall(context: Context, pkg: String): Boolean {
        Toast.makeText(context, "正在打开系统卸载确认", Toast.LENGTH_SHORT).show()
        if (uninstallViaInstaller(context, pkg)) return true
        return launch(context, uninstallIntent(context, pkg))
    }

    fun uninstallIntent(context: Context, pkg: String): Intent {
        val uri = Uri.parse("package:$pkg")
        val probe = Intent(Intent.ACTION_DELETE, uri).putExtra(Intent.EXTRA_RETURN_RESULT, true)
        val info = try {
            context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
                .firstOrNull()?.activityInfo
        } catch (_: Throwable) {
            null
        }
        if (info != null) {
            probe.setClassName(info.packageName, info.name)
        }
        return probe
    }

    fun uninstallViaInstaller(context: Context, pkg: String): Boolean {
        val activity = context as? android.app.Activity ?: return false
        val action = "${activity.packageName}.UNINSTALL_STATUS"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                try {
                    activity.unregisterReceiver(this)
                } catch (_: Throwable) {
                }
                if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1) != PackageInstaller.STATUS_PENDING_USER_ACTION) return
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                } ?: return
                try {
                    activity.startActivity(confirm)
                } catch (_: Throwable) {
                    Toast.makeText(activity, "系统没有弹出卸载确认。", Toast.LENGTH_LONG).show()
                }
            }
        }
        val filter = android.content.IntentFilter(action)
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                activity.registerReceiver(receiver, filter)
            }
        } catch (_: Throwable) {
            return false
        }
        return try {
            val callback = Intent(action).setPackage(activity.packageName)
            val pending = PendingIntent.getBroadcast(
                activity,
                pkg.hashCode(),
                callback,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            activity.packageManager.packageInstaller.uninstall(
                android.content.pm.VersionedPackage(pkg, PackageManager.VERSION_CODE_HIGHEST),
                pending.intentSender,
            )
            true
        } catch (_: Throwable) {
            try {
                activity.unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
            false
        }
    }

    fun usage(context: Context): Intent {
        return Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun allFiles(context: Context): Intent {
        val specific = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return specific
    }

    fun manageMedia(): Intent {
        return Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun unknownSources(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun installApk(uri: Uri): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun privacy(): Intent {
        return Intent(Settings.ACTION_PRIVACY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun view(url: String): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun openFile(uri: Uri, mime: String): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun shareFile(uri: Uri, mime: String): Intent {
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = mime.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "分享",
        )
    }

    fun openAppPermissions(context: Context, pkg: String) {
        val perm = Intent("android.intent.action.MANAGE_APP_PERMISSIONS").apply {
            putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (!launch(context, perm)) safeStart(context, appDetails(pkg), "没能打开系统权限页，已改打开应用信息。")
    }

    fun shizukuApp(): Intent {
        return Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage("moe.shizuku.privileged.api")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openManageSpace(context: Context, pkg: String): Boolean {
        if (startDeclaredManageSpace(context, pkg)) return true
        return try {
            val sm = context.getSystemService(StorageManager::class.java) ?: return false
            val pending = sm.getManageSpaceActivityIntent(pkg, 0) ?: return false
            val options = ActivityOptions.makeBasic()
            options.pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            if (context is Activity) {
                context.startIntentSender(pending.intentSender, null, 0, 0, 0, options.toBundle())
            } else {
                pending.send(context, 0, null, null, null, null, options.toBundle())
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun startDeclaredManageSpace(context: Context, pkg: String): Boolean {
        val name = try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            val field = ApplicationInfo::class.java.getDeclaredField("manageSpaceActivityName")
            field.isAccessible = true
            field.get(info) as? String
        } catch (_: Throwable) {
            null
        }
        if (name.isNullOrBlank()) return false
        return launch(context, Intent().setClassName(pkg, name))
    }

    fun hasManageSpace(context: Context, pkg: String): Boolean {
        return try {
            val sm = context.getSystemService(StorageManager::class.java) ?: return false
            sm.getManageSpaceActivityIntent(pkg, 0) != null
        } catch (_: Throwable) {
            false
        }
    }

    fun safeStart(context: Context, intent: Intent, fail: String) {
        if (!launch(context, intent)) {
            Toast.makeText(context, fail, Toast.LENGTH_LONG).show()
        }
    }

    fun safeStartFirst(context: Context, intents: List<Intent>, fail: String) {
        for (intent in intents) {
            if (launch(context, intent)) return
        }
        Toast.makeText(context, fail, Toast.LENGTH_LONG).show()
        launch(context, appDetails(intents.firstOrNull()?.data?.schemeSpecificPart ?: context.packageName))
    }

    private fun launch(context: Context, intent: Intent): Boolean {
        val launch = Intent(intent)
        if (context is android.app.Activity) {
            launch.flags = launch.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
        } else {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(launch)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
    }
}

class UninstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) return
        val confirm = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        } ?: return
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(confirm)
        } catch (_: Throwable) {
            Toast.makeText(context, "系统没有弹出卸载确认。", Toast.LENGTH_LONG).show()
        }
    }
}
