package com.dearbaoba.phonestorageanalyzer

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("psa", Context.MODE_PRIVATE)

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding", false)
        set(v) = sp.edit().putBoolean("onboarding", v).apply()

    var researchEnabled: Boolean
        get() = sp.getBoolean("research", false)
        set(v) = sp.edit().putBoolean("research", v).apply()

    var themeMode: ThemeMode
        get() = when (sp.getString("theme", "system")) {
            "light" -> ThemeMode.LIGHT
            "dark" -> ThemeMode.DARK
            else -> ThemeMode.SYSTEM
        }
        set(v) {
            val raw = when (v) {
                ThemeMode.LIGHT -> "light"
                ThemeMode.DARK -> "dark"
                ThemeMode.SYSTEM -> "system"
            }
            sp.edit().putString("theme", raw).apply()
        }

    var safUris: Set<String>
        get() = sp.getStringSet("saf", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("saf", v.toHashSet()).apply()

    var shizukuWasConnected: Boolean
        get() = sp.getBoolean("shizuku_was", false)
        set(v) = sp.edit().putBoolean("shizuku_was", v).apply()

    fun scannedKeys(): Set<String> = sp.getStringSet("scanned_dirs", emptySet()) ?: emptySet()

    fun replaceScannedKeys(keys: Set<String>) {
        sp.edit().putStringSet("scanned_dirs", keys.toHashSet()).apply()
    }

    var actionLog: List<String>
        get() = sp.getString("log", "").orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
        set(v) {
            sp.edit().putString("log", v.takeLast(20).joinToString("\n")).apply()
        }
}
