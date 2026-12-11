package com.dearbaoba.phonestorageanalyzer

import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.TimeZone

data class StoreLink(
    val side: String,
    val name: String,
    val url: String,
    val confidence: String,
    val checkedAt: Long,
    val basis: String = "包名",
)

data class Mention(
    val group: String,
    val tag: String,
    val excerpt: String,
    val url: String,
    val checkedAt: Long,
)

data class ResearchReport(
    val packageName: String,
    val versionCode: Long,
    val checkedAt: Long,
    val stores: List<StoreLink>,
    val mentions: List<Mention>,
    val disclosure: String,
    val tried: String,
    val fromCache: Boolean,
)

class ResearchEngine(private val context: Context) {
    private val cacheFile = File(context.filesDir, "research-cache.json")

    fun lookup(app: AppRow, force: Boolean): ResearchReport {
        val key = "${app.packageName}|${app.versionCode}|v8"
        if (!force) {
            read(key)?.let { return it }
        }
        val now = System.currentTimeMillis()
        val stores = mutableListOf<StoreLink>()
        val tried = mutableListOf<String>()
        val playUrl = "https://play.google.com/store/apps/details?id=${app.packageName}&hl=zh_HK&gl=hk"
        tried += "Google Play"
        val play = fetch(playUrl, PLAY_UA, 1_500_000)
        val playOk = play != null && playReal(play, app.packageName)
        if (playOk && play != null) {
            stores += StoreLink("foreign", "Google Play", "https://play.google.com/store/apps/details?id=${app.packageName}", "中到高", now)
        }
        val domesticPages = listOf(
            "小米应用商店" to "https://app.mi.com/details?id=${app.packageName}",
            "应用宝" to "https://sj.qq.com/appdetail/${app.packageName}",
            "vivo 应用商店" to "https://info.appstore.vivo.com.cn/detail?packageName=${app.packageName}",
        )
        for ((name, url) in domesticPages) {
            tried += name
            val page = fetch(url) ?: continue
            if (domesticReal(page, app.packageName)) {
                stores += StoreLink("domestic", name, page.url, "中到高", now)
            }
        }
        tried += "华为应用市场"
        huaweiLike(
            "华为应用市场",
            "https://web-drru.hispace.dbankcloud.com/uowap/index?method=internal.getTabDetail&serviceType=20&reqPageNum=1&uri=${enc("package|${app.packageName}")}&locale=zh",
            app.packageName,
            now,
        )?.let { stores += it }
        tried += "荣耀应用市场"
        huaweiLike(
            "荣耀应用市场",
            "https://appmarket-drcn.hispace.hihonorcloud.com/uowap/index?method=internal.getTabDetail&serviceType=20&reqPageNum=1&uri=${enc("package|${app.packageName}")}&locale=zh",
            app.packageName,
            now,
        )?.let { stores += it }
        tried += "按名称搜索"
        stores += nameHits(app.label, app.packageName, now)
        val mentions = mutableListOf<Mention>()
        val disclosure = if (playOk && play != null) {
            val text = strip(play.body)
            for (perm in app.permissions.filter { it.sensitive && it.granted }) {
                val keys = keywords(perm.group)
                val hit = keys.firstOrNull { text.contains(it, ignoreCase = true) }
                if (hit == null) {
                    mentions += Mention(perm.group, "未提及（待核实）", "", play.url, now)
                } else {
                    mentions += Mention(perm.group, "已提及", excerpt(text, hit), play.url, now)
                }
            }
            if (mentions.isEmpty()) "已打开公开页，但这份清单里没有已授予的敏感权限可供对照。" else "摘录来自已核验的公开页。"
        } else if (play == null) {
            "无法连接 Google Play。没有把打不开的页面写成已核验。"
        } else {
            "未找到可信公开披露"
        }
        val report = ResearchReport(
            packageName = app.packageName,
            versionCode = app.versionCode,
            checkedAt = now,
            stores = stores.distinctBy { it.name + it.url },
            mentions = mentions.distinctBy { it.group + it.tag },
            disclosure = disclosure,
            tried = "已查询：" + tried.joinToString("、") + "。包名对得上的才标中到高。按名称找到的是其他包名，只表示可能是同一应用。",
            fromCache = false,
        )
        write(key, report)
        return report
    }

    private fun read(key: String): ResearchReport? {
        val root = load()
        val obj = root.optJSONObject(key) ?: return null
        val at = obj.optLong("at")
        if (System.currentTimeMillis() - at > TTL) return null
        return decode(obj)
    }

    private fun write(key: String, report: ResearchReport) {
        val root = load()
        root.put(key, encode(report))
        cacheFile.writeText(root.toString())
    }

    private fun load(): JSONObject {
        return try {
            if (!cacheFile.exists()) JSONObject() else JSONObject(cacheFile.readText())
        } catch (_: Throwable) {
            JSONObject()
        }
    }

    private fun encode(report: ResearchReport): JSONObject {
        val stores = JSONArray()
        report.stores.forEach {
            stores.put(
                JSONObject()
                    .put("side", it.side)
                    .put("name", it.name)
                    .put("url", it.url)
                    .put("confidence", it.confidence)
                    .put("basis", it.basis)
                    .put("at", it.checkedAt),
            )
        }
        val mentions = JSONArray()
        report.mentions.forEach {
            mentions.put(
                JSONObject()
                    .put("group", it.group)
                    .put("tag", it.tag)
                    .put("excerpt", it.excerpt)
                    .put("url", it.url)
                    .put("at", it.checkedAt),
            )
        }
        return JSONObject()
            .put("pkg", report.packageName)
            .put("ver", report.versionCode)
            .put("at", report.checkedAt)
            .put("disclosure", report.disclosure)
            .put("tried", report.tried)
            .put("stores", stores)
            .put("mentions", mentions)
    }

    private fun decode(obj: JSONObject): ResearchReport {
        val stores = obj.optJSONArray("stores") ?: JSONArray()
        val mentions = obj.optJSONArray("mentions") ?: JSONArray()
        return ResearchReport(
            packageName = obj.optString("pkg"),
            versionCode = obj.optLong("ver"),
            checkedAt = obj.optLong("at"),
            disclosure = obj.optString("disclosure"),
            tried = obj.optString("tried"),
            fromCache = true,
            stores = (0 until stores.length()).map { i ->
                val it = stores.getJSONObject(i)
                StoreLink(
                    it.getString("side"),
                    it.getString("name"),
                    it.getString("url"),
                    it.getString("confidence"),
                    it.getLong("at"),
                    it.optString("basis", "包名"),
                )
            },
            mentions = (0 until mentions.length()).map { i ->
                val it = mentions.getJSONObject(i)
                Mention(it.getString("group"), it.getString("tag"), it.optString("excerpt"), it.getString("url"), it.getLong("at"))
            },
        )
    }

    private fun fetch(raw: String, ua: String = UA, maxChars: Int = 350_000): Page? {
        if (!raw.startsWith("https://")) return null
        var current = raw
        repeat(4) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12000
                readTimeout = if (maxChars > 400_000) 20000 else 8000
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "zh-HK,zh-CN,en")
            }
            try {
                val code = conn.responseCode
                val loc = conn.getHeaderField("Location")
                if (code in 300..399 && loc != null) {
                    val next = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                    if (!next.startsWith("https://")) return null
                    current = next
                    return@repeat
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty().take(maxChars)
                return Page(current, code, body)
            } catch (_: Throwable) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun playReal(page: Page, pkg: String): Boolean {
        if (page.code != 200) return false
        val lower = page.body.lowercase()
        if ("requested url was not found" in lower) return false
        if ("we're sorry" in lower && "not found" in lower) return false
        if (pkg !in page.body) return false
        if ("itemprop=\"name\"" in page.body || "AF_initDataCallback" in page.body) return true
        return page.body.length > 12000
    }

    private fun domesticReal(page: Page, pkg: String): Boolean {
        if (page.code != 200 || page.body.length < 1200 || pkg !in page.body) return false
        if ("没有找到" in page.body || "应用不存在" in page.body || "页面不存在" in page.body || "not found" in page.body.lowercase()) return false
        val host = page.url.substringAfter("://").substringBefore("/")
        val official = host == "app.mi.com" || host.endsWith(".mi.com") ||
            host == "sj.qq.com" || host.endsWith(".qq.com") ||
            host == "info.appstore.vivo.com.cn" || host.endsWith(".vivo.com.cn")
        return official && ("下载" in page.body || "Download" in page.body || "安装" in page.body)
    }

    private fun huaweiLike(name: String, url: String, pkg: String, now: Long): StoreLink? {
        val page = fetch(url) ?: return null
        val structured = "\"packageName\":\"$pkg\"" in page.body || "\"pkgName\":\"$pkg\"" in page.body
        if (!structured) return null
        val appId = Regex(""""appid"\s*:\s*"([^"]+)"""").find(page.body)?.groupValues?.getOrNull(1)
        val link = when {
            name.startsWith("华为") && !appId.isNullOrBlank() -> "https://appgallery.huawei.com/app/$appId"
            name.startsWith("荣耀") && !appId.isNullOrBlank() -> "https://appgallery.honor.com/app/$appId"
            else -> return null
        }
        return StoreLink("domestic", name, link, "中到高", now)
    }

    private fun nameHits(label: String, pkg: String, now: Long): List<StoreLink> {
        val names = namesOf(pkg, label)
        val queries = (names + listOfNotNull(productToken(pkg))).distinct()
        if (queries.isEmpty()) return emptyList()
        val found = mutableListOf<StoreLink>()
        val seen = mutableSetOf(pkg)
        for (query in queries) {
            val play = fetch(
                "https://play.google.com/store/search?q=${enc(query)}&c=apps&hl=en&gl=us",
                PLAY_UA,
                800_000,
            )
            val hits = if (play == null) emptyList() else playHits(play.body)
            for ((id, title) in hits) {
                if (found.count { it.side == "foreign" } >= 2) break
                if (id in seen) continue
                if (!titleFits(pkg, names, id, title)) continue
                val page = fetch("https://play.google.com/store/apps/details?id=$id&hl=en&gl=us", PLAY_UA, 400_000) ?: continue
                if (!playReal(page, id)) continue
                seen += id
                found += StoreLink(
                    "foreign",
                    "Google Play",
                    "https://play.google.com/store/apps/details?id=$id",
                    "低到中",
                    now,
                    "名称",
                )
            }
            if (found.any { it.side == "foreign" }) break
        }
        val domesticPages = listOf(
            "应用宝" to "https://sj.qq.com/search?q=",
            "小米应用商店" to "https://app.mi.com/search?keywords=",
        )
        for ((host, prefix) in domesticPages) {
            for (query in names) {
                val page = fetch(prefix + enc(query), maxChars = 500_000) ?: continue
                val text = decodeEscapes(page.body)
                for (id in listedPackages(page.body).filter { it !in seen }.take(4)) {
                    val at = text.indexOf(id)
                    if (at < 0) continue
                    val window = text.substring((at - 400).coerceAtLeast(0), (at + id.length + 400).coerceAtMost(text.length))
                    if (!names.any { it.length >= 2 && window.contains(it, true) }) continue
                    seen += id
                    val link = if (host == "应用宝") "https://sj.qq.com/appdetail/$id" else "https://app.mi.com/details?id=$id"
                    found += StoreLink("domestic", host, link, "低到中", now, "名称")
                }
            }
        }
        return found.distinctBy { it.url }.take(4)
    }

    private fun namesOf(pkg: String, shown: String): List<String> {
        val out = LinkedHashSet<String>()
        fun add(value: String?) {
            val name = value?.trim().orEmpty()
            if (name.length >= 2 && name.any { !it.isDigit() }) out += name
        }
        add(shown)
        val pm = context.packageManager
        val info = try {
            pm.getApplicationInfo(pkg, 0)
        } catch (_: Throwable) {
            return out.toList()
        }
        add(info.nonLocalizedLabel?.toString())
        if (info.labelRes == 0) return out.toList()
        val resources = try {
            pm.getResourcesForApplication(info)
        } catch (_: Throwable) {
            return out.toList()
        }
        val locales = listOf(
            Locale.ENGLISH,
            Locale.SIMPLIFIED_CHINESE,
            Locale.TRADITIONAL_CHINESE,
            Locale.forLanguageTag("zh-HK"),
        )
        for (locale in locales) {
            try {
                val config = Configuration(resources.configuration)
                config.setLocale(locale)
                @Suppress("DEPRECATION")
                resources.updateConfiguration(config, resources.displayMetrics)
                add(resources.getString(info.labelRes))
            } catch (_: Throwable) {
            }
        }
        return out.toList()
    }

    private fun listedPackages(body: String): List<String> {
        val text = decodeEscapes(body)
        val patterns = listOf(
            Regex("""details\?id=([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)"""),
            Regex("""/appdetail/([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)"""),
            Regex(""""(?:packageName|pkgName|pkg)"\s*:\s*"([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)""""),
        )
        return patterns.flatMap { it.findAll(text).map { hit -> hit.groupValues[1] } }
            .distinct()
            .filter { looksLikePackage(it) }
            .toList()
    }

    private fun looksLikePackage(id: String): Boolean {
        val parts = id.split('.')
        if (parts.size < 2 || parts.any { it.isBlank() || !it[0].isLetter() }) return false
        if (id in SKIP_PACKAGES) return false
        if (id.startsWith("com.android.") || id.startsWith("android.") || id.startsWith("java.") || id.startsWith("kotlin.")) return false
        val junk = setOf("www", "static", "cdn", "api", "html", "css", "js", "img", "image", "assets")
        if (parts.any { it in junk }) return false
        val tlds = setOf("com", "cn", "net", "org", "io", "html")
        if (parts.last() in tlds) return false
        if (id.endsWith(".qq.com") || ".sj.qq." in id) return false
        return true
    }

    private fun playHits(body: String): List<Pair<String, String>> {
        val text = decodeEscapes(body)
        val pattern = Regex("""href="/store/apps/details\?id=([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)"[^>]*aria-label="([^"]*)"""")
        return pattern.findAll(text).map { hit ->
            hit.groupValues[1] to htmlText(hit.groupValues[2])
        }.distinctBy { it.first }.filter { looksLikePackage(it.first) }.toList()
    }

    private fun htmlText(value: String): String {
        val amp = Char(38).toString()
        return value
            .replace(amp + "amp;", amp)
            .replace(amp + "quot;", "\"")
            .replace(amp + "#39;", "'")
            .replace(amp + "lt;", "<")
            .replace(amp + "gt;", ">")
    }

    private fun productToken(pkg: String): String? {
        val last = pkg.substringAfterLast('.').lowercase()
        if (last.length < 4 || last in GENERIC_TOKENS) return null
        return last
    }

    private fun titleFits(installedPkg: String, names: List<String>, candidateId: String, title: String): Boolean {
        if (!looksLikePackage(candidateId) || candidateId == installedPkg) return false
        val main = title.substringBefore(" - ").substringBefore(" · ").substringBefore(" – ").trim()
        val folded = normalize(title)
        val mainFolded = normalize(main)
        for (name in names) {
            val foldedName = normalize(name)
            if (foldedName.length < 2) continue
            val cjk = foldedName.any { it.code > 0x2E80 }
            val min = if (cjk) 2 else 4
            if (foldedName.length >= min && (foldedName in folded || (mainFolded.length >= min && (mainFolded in foldedName || foldedName in mainFolded)))) {
                return true
            }
        }
        val token = productToken(installedPkg) ?: return false
        val words = Regex("[a-z0-9]{4,}").findAll(mainFolded).map { it.value }
        return words.any { it.startsWith(token) || token.startsWith(it) }
    }

    private fun normalize(value: String): String {
        return value.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
    }

    private fun decodeEscapes(raw: String): String {
        return raw.replace(Regex("""\\u([0-9a-fA-F]{4})""")) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun strip(html: String): String {
        return html
            .replace(Regex("(?is)<script.*?</script>"), " ")
            .replace(Regex("(?is)<style.*?</style>"), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
    }

    private fun excerpt(text: String, key: String): String {
        val at = text.indexOf(key, ignoreCase = true)
        if (at < 0) return ""
        val start = (at - 24).coerceAtLeast(0)
        val end = (at + key.length + 36).coerceAtMost(text.length)
        return text.substring(start, end).trim()
    }

    private fun keywords(group: String): List<String> = when (group) {
        "位置" -> listOf("location", "位置")
        "相机" -> listOf("camera", "相机", "拍照")
        "麦克风" -> listOf("microphone", "audio", "麦克风", "录音")
        "通讯录" -> listOf("contacts", "通讯录")
        "电话" -> listOf("phone", "电话")
        "短信" -> listOf("SMS", "短信")
        "通话记录" -> listOf("call log", "通话")
        "日历" -> listOf("calendar", "日历")
        "传感器" -> listOf("sensor", "传感器")
        "媒体与文件" -> listOf("photos", "Photos", "videos", "照片", "文件")
        "通知" -> listOf("notification", "通知")
        else -> listOf(group)
    }

    private data class Page(val url: String, val code: Int, val body: String)

    companion object {
        private const val TTL = 14L * 24 * 60 * 60 * 1000
        private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"
        private const val PLAY_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
        private val SKIP_PACKAGES = setOf(
            "com.android.vending",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.sec.android.app.samsungapps",
        )
        private val GENERIC_TOKENS = setOf(
            "android", "google", "apps", "mobile", "client", "samsung", "huawei", "xiaomi",
            "tencent", "system", "service", "services", "module", "overlay", "provider",
            "phone", "settings", "common", "market", "store", "plus", "lite", "free",
            "global", "intl", "play", "music", "video", "photo", "photos", "camera",
            "news", "game", "games", "tools", "files", "file", "reader", "browser",
        )
        val ZONE: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")
    }
}
