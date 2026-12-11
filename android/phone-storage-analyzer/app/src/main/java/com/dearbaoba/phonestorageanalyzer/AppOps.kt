package com.dearbaoba.phonestorageanalyzer

import android.content.Context

data class AppOpRow(
    val op: String,
    val label: String,
    val meaning: String,
    val modeRaw: String,
    val modeLabel: String,
    val group: String,
    val accessText: String,
)

data class UidMate(val label: String, val packageName: String, val current: Boolean)

data class AppOpsUi(
    val packageName: String,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val rows: List<AppOpRow> = emptyList(),
    val mates: List<UidMate> = emptyList(),
    val matesIncomplete: Boolean = false,
    val incompleteReason: String? = null,
    val shellUid: Int? = null,
    val note: String? = null,
)

class AppOpsClient(private val context: Context) {
    private val privilege = Privilege(context)

    fun load(pkg: String): AppOpsUi {
        val mates = mates(pkg)
        val raw = privilege.appopsGet(pkg)
        if (raw == null || raw.contains("ERR ") || raw.contains("SecurityException") || raw.contains("Error:")) {
            return AppOpsUi(
                packageName = pkg,
                failed = true,
                mates = mates.first,
                matesIncomplete = mates.second,
                incompleteReason = mates.third,
                shellUid = privilege.shellUid(),
                note = Copy.NO_RECENT,
            )
        }
        val rows = parse(raw)
        return AppOpsUi(
            packageName = pkg,
            rows = rows,
            mates = mates.first,
            matesIncomplete = mates.second,
            incompleteReason = mates.third,
            shellUid = privilege.shellUid(),
        )
    }

    fun setAndRead(pkg: String, op: String, modeRaw: String, previous: String?): AppOpsUi {
        val before = load(pkg)
        if (before.failed || before.matesIncomplete) {
            return before.copy(note = before.incompleteReason ?: "现在不能修改。")
        }
        val wrote = privilege.appopsSet(pkg, op, modeRaw).orEmpty()
        if (wrote.contains("ERR ")) {
            return before.copy(note = "没有写入。${Copy.CHANGE_PERM}")
        }
        val after = load(pkg)
        val now = after.rows.find { it.op == op }
        if (now == null) {
            return after.copy(note = "无法确认当前模式")
        }
        if (now.modeRaw == modeRaw) {
            return after.copy(note = "已改成「${now.modeLabel}」，回读一致。")
        }
        if (previous != null && previous != modeRaw) {
            privilege.appopsSet(pkg, op, previous)
            val restored = load(pkg)
            val back = restored.rows.find { it.op == op }
            if (back != null && back.modeRaw == previous) {
                return restored.copy(note = "没有改成目标。已恢复为「${back.modeLabel}」。")
            }
            if (back == null) return restored.copy(note = "无法确认当前模式")
            return restored.copy(note = "未能恢复。当前回读是「${back.modeLabel}」。")
        }
        val extra = if (modeRaw == "deny" && now.modeRaw == "ignore") " 这一项可能只能忽略，系统页仍可能显示已允许。" else ""
        return after.copy(note = "未能按目标写完。当前回读是「${now.modeLabel}」。$extra")
    }

    private fun mates(pkg: String): Triple<List<UidMate>, Boolean, String?> {
        if (!BuildConfig.FULL_VIS) {
            return Triple(emptyList(), true, "包可见性不足，名单可能列不全，已禁止写入。")
        }
        val pm = context.packageManager
        return try {
            val uid = pm.getApplicationInfo(pkg, 0).uid
            val names = pm.getPackagesForUid(uid)?.toList().orEmpty()
            if (names.isEmpty() || pkg !in names) {
                Triple(emptyList(), true, "没有在 UID 结果里看到当前应用，已禁止写入。")
            } else {
                val rows = names.map { name ->
                    val label = try {
                        pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString()
                    } catch (_: Throwable) {
                        name
                    }
                    UidMate(label, name, name == pkg)
                }
                Triple(rows, false, null)
            }
        } catch (_: Throwable) {
            Triple(emptyList(), true, "查询共用 UID 失败，已禁止写入。")
        }
    }

    private fun parse(raw: String): List<AppOpRow> {
        if (raw.contains("No operations")) return emptyList()
        val rows = mutableListOf<AppOpRow>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("Uid mode")) continue
            val head = trimmed.substringBefore(';').trim()
            val name = head.substringBefore(':').trim()
            val mode = head.substringAfter(':', "").trim()
            if (name.isEmpty() || mode.isEmpty() || !name[0].isLetter()) continue
            val rest = trimmed.substringAfter(';', "")
            val described = describe(name)
            rows += AppOpRow(
                op = name,
                label = described.first,
                meaning = described.second,
                modeRaw = mode.substringBefore(' ').lowercase().let { token ->
                    if (token in ShellUserService.MODES) token else mode
                },
                modeLabel = modeLabel(mode),
                group = opGroup(name),
                accessText = accessText(rest),
            )
        }
        return rows.distinctBy { it.op }
    }

    private fun accessText(rest: String): String {
        if (rest.isBlank()) return "系统未提供可显示的访问记录"
        val now = System.currentTimeMillis()
        val parts = mutableListOf<String>()
        val time = field(rest, "time=")
        val reject = field(rest, "rejectTime=")
        val duration = field(rest, "duration=")
        if (time != null) parts += "上次记录 ${absolute(time, now) ?: time}"
        if (reject != null) parts += "上次拒绝 ${absolute(reject, now) ?: reject}"
        if (duration != null) parts += "持续 ${humanDuration(duration)}"
        if (parts.isEmpty()) return "系统未提供可显示的访问记录"
        return parts.joinToString(" · ") + "。不是完整审计。"
    }

    private fun field(rest: String, key: String): String? {
        val idx = rest.indexOf(key)
        if (idx < 0) return null
        val start = idx + key.length
        val end = rest.indexOfAny(charArrayOf(' ', ';'), start).let { if (it < 0) rest.length else it }
        return rest.substring(start, end).trim().ifBlank { null }
    }

    private fun absolute(token: String, now: Long): String? {
        val ms = durationMs(token) ?: return null
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
        fmt.timeZone = java.util.TimeZone.getDefault()
        return fmt.format(java.util.Date(now - ms))
    }

    private fun humanDuration(token: String): String {
        val ms = durationMs(token) ?: return token
        if (ms < 1000L) return "$ms 毫秒"
        val sec = ms / 1000
        if (sec < 60) return "$sec 秒"
        val min = sec / 60
        val s = sec % 60
        if (min < 60) return if (s == 0L) "$min 分" else "$min 分 $s 秒"
        val hour = min / 60
        val m = min % 60
        return if (m == 0L) "$hour 小时" else "$hour 小时 $m 分"
    }

    private fun durationMs(token: String): Long? {
        val body = token.removePrefix("+").removePrefix("-")
        if (body.isEmpty() || body.any { it.isLetter().not() && it.isDigit().not() }) return null
        val match = Regex("(?:(\\d+)d)?(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?(?:(\\d+)ms)?").matchEntire(body) ?: return null
        if (match.groupValues.drop(1).all { it.isEmpty() }) return null
        val days = match.groupValues[1].toLongOrNull() ?: 0L
        val hours = match.groupValues[2].toLongOrNull() ?: 0L
        val minutes = match.groupValues[3].toLongOrNull() ?: 0L
        val seconds = match.groupValues[4].toLongOrNull() ?: 0L
        val millis = match.groupValues[5].toLongOrNull() ?: 0L
        return (((days * 24 + hours) * 60 + minutes) * 60 + seconds) * 1000 + millis
    }

    companion object {
        fun modeLabel(raw: String): String {
            val token = raw.substringBefore(' ').lowercase()
            return when (token) {
                "allow" -> "允许"
                "ignore" -> "忽略"
                "deny" -> "拒绝"
                "default" -> "系统默认"
                "foreground" -> "仅前台"
                else -> {
                    val number = raw.trim().toIntOrNull()
                    if (number != null) "未知模式（$number）" else "未知模式（$raw）"
                }
            }
        }

        fun describe(op: String): Pair<String, String> {
            val key = op.uppercase()
            MEANINGS[key]?.let { return it }
            val label = chineseName(key)
            return label to "系统操作「$op」。${keywordHint(key)}"
        }

        fun opLabel(op: String): String = describe(op).first

        private fun chineseName(op: String): String {
            val parts = op.split('_').mapNotNull { TOKEN[it] }
            return if (parts.isEmpty()) "系统项" else parts.joinToString("")
        }

        private fun keywordHint(op: String): String = when {
            "LOCATION" in op -> "和位置有关。"
            "CAMERA" in op -> "和相机有关。"
            "AUDIO" in op || "MICROPHONE" in op -> "和麦克风或音频有关。"
            "STORAGE" in op || "MEDIA" in op -> "和文件或媒体有关。"
            "NOTIFICATION" in op -> "和通知有关。"
            "CLIPBOARD" in op -> "和剪贴板有关。"
            "WIFI" in op || "NETWORK" in op || "VPN" in op -> "和网络有关。"
            "BLUETOOTH" in op || "NEARBY" in op -> "和附近设备有关。"
            "SMS" in op || "MMS" in op -> "和短信有关。"
            "CALL" in op || "PHONE" in op -> "和电话有关。"
            "CONTACT" in op -> "和通讯录有关。"
            "CALENDAR" in op -> "和日历有关。"
            "SENSOR" in op || "HEALTH" in op -> "和传感器或健康数据有关。"
            else -> "没有更细的公开说明。"
        }

        fun catalog(): List<String> = MEANINGS.keys.sorted()

        fun parseQuery(op: String, raw: String?): OpQuery {
            if (raw == null) {
                return OpQuery(op, failed = true, note = "没有读到。若刚更新过应用，请到「我的」重新打开 Shizuku 后再试。")
            }
            if (raw.contains("Unknown command") || raw.contains("not found") && raw.contains("query-op")) {
                return OpQuery(op, failed = true, note = "这台系统列不出这项的分类。")
            }
            val found = linkedMapOf<String, String>()
            var mode = ""
            val pkg = Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+""")
            for (line in raw.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("MODE ")) {
                    mode = trimmed.removePrefix("MODE ").substringBefore(' ').lowercase()
                    continue
                }
                if (mode !in ShellUserService.MODES) continue
                if (trimmed.isEmpty() || trimmed.startsWith("No operations") || trimmed.startsWith("Uid mode") || trimmed.startsWith("Error") || trimmed.startsWith("Bad") || trimmed.startsWith("Exception")) {
                    continue
                }
                val name = pkg.find(trimmed)?.value ?: continue
                if (name !in found) found[name] = mode
            }
            if (found.isEmpty() && (raw.contains("ERR ") || raw.contains("SecurityException"))) {
                return OpQuery(op, failed = true, note = "系统拒绝列出这项。")
            }
            return OpQuery(op, packages = found.map { OpPackage(it.key, it.value) })
        }

        fun opGroup(op: String): String {
            val u = op.uppercase()
            return when {
                "CAMERA" in u -> "相机"
                "AUDIO" in u || "MICROPHONE" in u || "HOTWORD" in u -> "麦克风"
                "LOCATION" in u || u == "GPS" || "MOCK_LOCATION" in u -> "位置"
                "CLIPBOARD" in u -> "剪贴板"
                "NOTIFICATION" in u || "TOAST" in u || "FULL_SCREEN_INTENT" in u -> "通知"
                "STORAGE" in u || "MEDIA" in u || "EXTERNAL" in u || "PHOTO" in u -> "媒体与文件"
                "CONTACT" in u || "ACCOUNT" in u -> "通讯录"
                "SMS" in u || "MMS" in u -> "短信"
                "CALL" in u || "PHONE" in u -> "电话与通话记录"
                "CALENDAR" in u -> "日历"
                "SENSOR" in u || "ACTIVITY_RECOGNITION" in u || "HEALTH" in u -> "身体传感器"
                "WIFI" in u || "NETWORK" in u || "VPN" in u || "BLUETOOTH" in u || "NEARBY" in u -> "附近设备"
                "USAGE" in u || "PACKAGE" in u || "INSTALL" in u || "ALERT_WINDOW" in u || "SETTINGS" in u ||
                    "BACKGROUND" in u || "FOREGROUND" in u || "ALARM" in u || "WAKE" in u || "VIBRATE" in u ||
                    "PICTURE_IN_PICTURE" in u -> "系统项"
                else -> "其他"
            }
        }

        fun matches(row: AppOpRow, query: String): Boolean {
            if (query.isBlank()) return true
            val q = query.trim()
            val blob = "${row.label} ${row.meaning} ${row.op} ${row.group}".lowercase()
            if (q.lowercase() in blob) return true
            return aliases.any { (alias, keys) ->
                q.equals(alias, true) && keys.any { it.lowercase() in blob || it.lowercase() in row.op.lowercase() }
            }
        }

        private val MEANINGS = mapOf(
            "FINE_LOCATION" to ("精确位置" to "用 GPS 等方式获取精确坐标，比大致位置更准。"),
            "COARSE_LOCATION" to ("大致位置" to "用基站、Wi-Fi 估计大概位置，精度低于精确位置。"),
            "MONITOR_LOCATION" to ("监听位置" to "持续接收位置变化，不单是打开时查一次。"),
            "MONITOR_HIGH_POWER_LOCATION" to ("高耗电定位" to "用 GPS 等高耗电方式持续定位。"),
            "GPS" to ("GPS" to "使用卫星定位。"),
            "ACCESS_MEDIA_LOCATION" to ("照片中的位置" to "读取照片、视频文件里保存的拍摄地点。"),
            "CAMERA" to ("相机" to "使用摄像头拍照或录像。"),
            "RECORD_AUDIO" to ("麦克风" to "使用麦克风录音。"),
            "PHONE_CALL_MICROPHONE" to ("通话麦克风" to "在通话中使用麦克风。"),
            "PHONE_CALL_CAMERA" to ("通话相机" to "在通话中使用摄像头。"),
            "RECORD_AUDIO_OUTPUT" to ("录制播放的声音" to "录系统正在播放的音频，不是麦克风。"),
            "RECORD_AUDIO_HOTWORD" to ("语音唤醒" to "在后台听热词，用来语音唤醒。"),
            "READ_CONTACTS" to ("读取通讯录" to "查看联系人姓名和号码。"),
            "WRITE_CONTACTS" to ("修改通讯录" to "新增、改动或删除联系人。"),
            "GET_ACCOUNTS" to ("读取账号" to "查看本机已登录的账号列表。"),
            "READ_SMS" to ("读取短信" to "查看短信内容。"),
            "SEND_SMS" to ("发送短信" to "不经你逐条确认就发短信。"),
            "RECEIVE_SMS" to ("接收短信" to "在短信到达时读取。"),
            "READ_CALL_LOG" to ("读取通话记录" to "查看拨出、接听和未接来电。"),
            "WRITE_CALL_LOG" to ("修改通话记录" to "改动或删除通话记录。"),
            "READ_PHONE_STATE" to ("读取电话状态" to "查看通话状态和设备电话相关标识。"),
            "READ_PHONE_NUMBERS" to ("读取本机号码" to "查看这台手机的电话号码。"),
            "CALL_PHONE" to ("拨打电话" to "直接拨出电话。"),
            "ANSWER_PHONE_CALLS" to ("接听电话" to "代替你接听来电。"),
            "READ_CALENDAR" to ("读取日历" to "查看日程。"),
            "WRITE_CALENDAR" to ("修改日历" to "新增或改动日程。"),
            "BODY_SENSORS" to ("身体传感器" to "读取心率等身体传感器数据。"),
            "ACTIVITY_RECOGNITION" to ("身体活动" to "判断步行、乘车等活动状态。"),
            "POST_NOTIFICATION" to ("发布通知" to "在通知栏显示通知。"),
            "READ_EXTERNAL_STORAGE" to ("读取存储" to "读取共享存储里的文件。"),
            "WRITE_EXTERNAL_STORAGE" to ("写入存储" to "改动共享存储里的文件。"),
            "MANAGE_EXTERNAL_STORAGE" to ("所有文件访问" to "访问共享存储中的全部文件，不限媒体。"),
            "READ_MEDIA_IMAGES" to ("读取照片" to "读取共享存储里的图片。"),
            "READ_MEDIA_VIDEO" to ("读取视频" to "读取共享存储里的视频。"),
            "READ_MEDIA_AUDIO" to ("读取音频" to "读取共享存储里的音频。"),
            "READ_MEDIA_VISUAL_USER_SELECTED" to ("选定的照片和视频" to "只能读取你挑选过的图片和视频。"),
            "LEGACY_STORAGE" to ("旧版存储" to "按旧规则访问存储，而不是分区存储。"),
            "READ_CLIPBOARD" to ("读取剪贴板" to "读取你复制的内容。"),
            "WRITE_CLIPBOARD" to ("写入剪贴板" to "改写剪贴板里的内容。"),
            "SYSTEM_ALERT_WINDOW" to ("显示在其他应用上层" to "可以在别的应用上面弹出窗口。"),
            "TOAST_WINDOW" to ("提示窗" to "显示短暂的系统提示。"),
            "GET_USAGE_STATS" to ("使用情况访问" to "查看各应用的使用时间和次数。"),
            "REQUEST_INSTALL_PACKAGES" to ("安装应用" to "可以请求安装其他应用包。"),
            "WRITE_SETTINGS" to ("修改系统设置" to "改动部分系统设置项。"),
            "PICTURE_IN_PICTURE" to ("画中画" to "在小窗里继续显示画面。"),
            "RUN_IN_BACKGROUND" to ("在后台运行" to "离开前台后仍可继续运行。"),
            "RUN_ANY_IN_BACKGROUND" to ("后台运行任意组件" to "允许其后台进程继续活动。"),
            "START_FOREGROUND" to ("启动前台服务" to "可以启动带来通知的前台服务。"),
            "WIFI_SCAN" to ("扫描 Wi-Fi" to "扫描周围的无线网络。"),
            "CHANGE_WIFI_STATE" to ("开关 Wi-Fi" to "打开、关闭或切换无线网络。"),
            "BLUETOOTH_SCAN" to ("扫描蓝牙" to "扫描附近的蓝牙设备。"),
            "BLUETOOTH_CONNECT" to ("连接蓝牙" to "连接已配对的蓝牙设备。"),
            "BLUETOOTH_ADVERTISE" to ("蓝牙广播" to "向附近设备广播本机蓝牙信息。"),
            "NEARBY_WIFI_DEVICES" to ("附近的 Wi-Fi 设备" to "发现并连接附近的无线设备。"),
            "TURN_SCREEN_ON" to ("点亮屏幕" to "可以把屏幕从休眠中点亮。"),
            "SCHEDULE_EXACT_ALARM" to ("精确定时" to "在指定时刻准时触发任务。"),
            "USE_FULL_SCREEN_INTENT" to ("全屏通知" to "可以弹出占满屏幕的通知。"),
            "VIBRATE" to ("振动" to "控制手机振动。"),
            "WAKE_LOCK" to ("保持唤醒" to "阻止设备马上进入休眠。"),
            "ACTIVATE_VPN" to ("启用 VPN" to "建立或启用虚拟专用网络。"),
            "MOCK_LOCATION" to ("模拟位置" to "向系统提供虚假位置。"),
            "AUTO_REVOKE_PERMISSIONS_IF_UNUSED" to ("闲置收回权限" to "长时间不用时，系统可以收回其权限。"),
            "TAKE_AUDIO_FOCUS" to ("获取音频焦点" to "播放声音时压低其他应用的音量。"),
            "MUTE_MICROPHONE" to ("静音麦克风" to "可以关掉麦克风采集。"),
            "PROJECT_MEDIA" to ("媒体投射" to "把画面或声音投到其他设备。"),
            "ACCESS_NOTIFICATIONS" to ("读取通知" to "查看通知栏里的通知内容。"),
            "READ_DEVICE_IDENTIFIERS" to ("读取设备标识" to "读取序列号等设备标识。"),
            "QUERY_ALL_PACKAGES" to ("查看全部应用" to "可以列出本机安装的全部应用。"),
            "INTERACT_ACROSS_PROFILES" to ("跨资料互动" to "在工作资料和个人资料之间互动。"),
        )

        private val TOKEN = mapOf(
            "ACCESS" to "访问",
            "FINE" to "精确",
            "COARSE" to "大致",
            "MONITOR" to "监听",
            "HIGH" to "高",
            "POWER" to "耗电",
            "LOCATION" to "位置",
            "MEDIA" to "媒体",
            "CAMERA" to "相机",
            "RECORD" to "录制",
            "AUDIO" to "音频",
            "READ" to "读取",
            "WRITE" to "写入",
            "STORAGE" to "存储",
            "EXTERNAL" to "外部",
            "NOTIFICATION" to "通知",
            "NOTIFICATIONS" to "通知",
            "CLIPBOARD" to "剪贴板",
            "WIFI" to "无线网络",
            "BLUETOOTH" to "蓝牙",
            "BACKGROUND" to "后台",
            "FOREGROUND" to "前台",
            "PHONE" to "电话",
            "CALL" to "通话",
            "SMS" to "短信",
            "CONTACTS" to "通讯录",
            "CALENDAR" to "日历",
            "SENSOR" to "传感器",
            "SENSORS" to "传感器",
            "BODY" to "身体",
            "ACTIVITY" to "活动",
            "RECOGNITION" to "识别",
            "VIBRATE" to "振动",
            "WAKE" to "唤醒",
            "LOCK" to "锁",
            "VPN" to "虚拟专网",
            "MICROPHONE" to "麦克风",
            "PHOTO" to "照片",
            "VIDEO" to "视频",
            "IMAGES" to "图片",
            "IMAGE" to "图片",
            "PACKAGE" to "应用包",
            "PACKAGES" to "应用",
            "INSTALL" to "安装",
            "USAGE" to "使用情况",
            "STATS" to "统计",
            "ALERT" to "悬浮",
            "WINDOW" to "窗口",
            "SETTINGS" to "设置",
            "SYSTEM" to "系统",
            "RUN" to "运行",
            "START" to "启动",
            "SERVICE" to "服务",
            "DATA" to "数据",
            "SYNC" to "同步",
            "EXACT" to "精确",
            "ALARM" to "闹钟",
            "SCHEDULE" to "安排",
            "SCREEN" to "屏幕",
            "NEARBY" to "附近",
            "DEVICE" to "设备",
            "DEVICES" to "设备",
            "SCAN" to "扫描",
            "CONNECT" to "连接",
            "ADVERTISE" to "广播",
            "CELL" to "蜂窝",
            "NETWORK" to "网络",
            "MOCK" to "模拟",
            "POST" to "发布",
            "GET" to "获取",
            "SEND" to "发送",
            "RECEIVE" to "接收",
            "HEALTH" to "健康",
            "LOCAL" to "本地",
            "SELECTED" to "选定",
            "USER" to "用户",
            "ANY" to "任意",
            "LEGACY" to "旧版",
            "MANAGE" to "管理",
            "REQUEST" to "请求",
            "QUERY" to "查询",
            "ALL" to "全部",
        )

        private val aliases = listOf(
            "摄像头" to listOf("相机", "CAMERA"),
            "照相" to listOf("相机", "CAMERA"),
            "拍照" to listOf("相机", "CAMERA"),
            "camera" to listOf("相机", "CAMERA"),
            "录音" to listOf("麦克风", "AUDIO"),
            "话筒" to listOf("麦克风", "AUDIO"),
            "麦" to listOf("麦克风", "AUDIO"),
            "microphone" to listOf("麦克风", "AUDIO"),
            "mic" to listOf("麦克风", "AUDIO"),
            "record audio" to listOf("AUDIO"),
            "gps" to listOf("位置", "LOCATION"),
            "定位" to listOf("位置", "LOCATION"),
            "精确位置" to listOf("精确位置", "FINE"),
            "大致位置" to listOf("大致位置", "COARSE"),
            "location" to listOf("位置", "LOCATION"),
            "存储" to listOf("存储", "STORAGE", "MEDIA"),
            "相册" to listOf("存储", "MEDIA"),
            "照片" to listOf("存储", "MEDIA"),
            "媒体" to listOf("存储", "MEDIA"),
            "文件" to listOf("存储", "STORAGE"),
            "图片" to listOf("存储", "MEDIA"),
            "视频" to listOf("存储", "MEDIA"),
            "音频" to listOf("麦克风", "AUDIO"),
            "storage" to listOf("STORAGE"),
            "media" to listOf("MEDIA"),
            "通知" to listOf("通知", "NOTIFICATION"),
            "notification" to listOf("NOTIFICATION"),
            "剪贴板" to listOf("剪贴板", "CLIPBOARD"),
            "剪贴" to listOf("剪贴板", "CLIPBOARD"),
            "粘贴板" to listOf("剪贴板", "CLIPBOARD"),
            "剪贴簿" to listOf("剪贴板", "CLIPBOARD"),
            "clipboard" to listOf("CLIPBOARD"),
            "复制" to listOf("CLIPBOARD"),
            "粘贴" to listOf("CLIPBOARD"),
            "网络" to listOf("网络", "WIFI", "NETWORK"),
            "wifi" to listOf("WIFI"),
            "无线网" to listOf("WIFI"),
            "流量" to listOf("网络", "CELL"),
            "蜂窝" to listOf("CELL", "网络"),
            "internet" to listOf("INTERNET", "网络"),
            "network" to listOf("网络", "NETWORK"),
        )
    }
}
