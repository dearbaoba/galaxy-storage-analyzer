package com.dearbaoba.phonestorageanalyzer

import android.content.pm.ApplicationInfo

object Necessity {
    fun note(pkg: String, label: String, system: Boolean, category: Int, perm: String, group: String): String? {
        val roles = roles(pkg, label, system, category)
        val name = perm.uppercase()
        if (roles.any("core")) return null
        return when {
            "BACKGROUND_LOCATION" in name ->
                if (roles.any("map", "fitness", "local")) null else "后台定位不是这项功能通常需要的。"
            "MEDIA_LOCATION" in name ->
                if (roles.any("camera", "social", "map")) null else "读取照片里的拍摄地点，和主要功能多半无关。"
            "HIGH_POWER_LOCATION" in name || "MONITOR_LOCATION" in name ->
                if (roles.any("map", "fitness")) null else "持续、高耗电定位，这个应用通常用不上。"
            group == "位置" || "LOCATION" in name -> when {
                roles.any("map", "fitness", "local") -> null
                roles.any("game") -> "游戏通常不需要定位。"
                roles.any("music", "files", "video", "productivity") -> "这个应用的主要功能用不上定位。"
                roles.any("news") && "FINE" in name -> "本地资讯用大致位置就够，精确位置偏宽。"
                roles.any("news", "social", "camera", "browser") -> null
                "FINE" in name || "COARSE" in name -> "看不出定位是主要功能。"
                else -> null
            }
            group == "相机" || name == "CAMERA" || name.endsWith("_CAMERA") -> when {
                roles.any("camera", "social", "browser", "local", "video") -> null
                roles.any("game", "music", "map", "news", "files", "productivity") -> "这个应用的主要功能用不上相机。"
                else -> null
            }
            group == "麦克风" || "RECORD_AUDIO" in name || "MICROPHONE" in name -> when {
                roles.any("social", "game", "music", "camera", "browser", "local", "video") -> null
                roles.any("map", "news", "files", "productivity") -> "这个应用的主要功能用不上麦克风。"
                else -> null
            }
            group == "通讯录" || "CONTACTS" in name || "GET_ACCOUNTS" in name ->
                if (roles.any("social", "phone")) null else "不像通讯或社交应用，读取通讯录或账号通常用不上。"
            group == "短信" || "SMS" in name || "MMS" in name ->
                if (roles.any("phone", "local")) null else "不像短信或验证码场景，短信权限通常用不上。"
            group == "电话与通话记录" || "CALL_LOG" in name || "CALL_PHONE" in name || "READ_PHONE" in name -> when {
                roles.any("phone") -> null
                "READ_PHONE_STATE" in name && roles.any("core") -> null
                "READ_PHONE_STATE" in name -> "读取电话状态多用于识别设备，不是这项功能所必需。"
                else -> "不像电话应用，通话相关权限通常用不上。"
            }
            group == "日历" || "CALENDAR" in name ->
                if (roles.any("social", "productivity") || "日历" in label) null else "不像日历或办公应用，日历权限通常用不上。"
            group == "身体传感器" || group == "身体活动" || "BODY_SENSOR" in name || "ACTIVITY_RECOGNITION" in name ->
                if (roles.any("fitness")) null else "不像运动健康应用，身体数据通常用不上。"
            "MANAGE_EXTERNAL_STORAGE" in name ->
                if (roles.any("files")) null else "所有文件访问超出一般的照片和视频读取。"
            "LOCAL_NETWORK" in name ->
                if (roles.any("files", "social", "camera", "local")) null else "访问本地网络设备，和主要功能多半无关。"
            group == "附近设备" ->
                if (roles.any("social", "fitness", "music", "local", "game")) null else "附近设备权限和主要功能多半无关。"
            else -> null
        }
    }

    private fun roles(pkg: String, label: String, system: Boolean, category: Int): MutableSet<String> {
        val blob = "$pkg $label".lowercase()
        val out = mutableSetOf<String>()
        fun has(vararg keys: String) = keys.any { it in blob }
        if (has(
                "com.google.android.gms",
                "com.google.android.apps.maps",
                "com.android.location",
                "networkstack",
                "com.android.phone",
                "com.android.server.telecom",
            ) || has("maps", "amap", "baidumap", "geoloc", "weather", "天气")
        ) {
            out += "core"
        }
        if (category == ApplicationInfo.CATEGORY_GAME || has("yuanshen", "genshin", "mihoyo", "kurogame", "mingchao", ".game", "游戏", "tmgp", "pubg", "王者")) out += "game"
        if (category == ApplicationInfo.CATEGORY_MAPS || has("map", "地图", "导航", "amap", "baidumap")) out += "map"
        if (category == ApplicationInfo.CATEGORY_IMAGE || has("camera", "相机", "拍照", "gallery", "相册")) out += "camera"
        if (category == ApplicationInfo.CATEGORY_SOCIAL || has("tencent.mm", "wechat", "weixin", "mobileqq", "weibo", "douyin", "aweme", "xiaohongshu", "telegram", "whatsapp", "dingtalk", "微信", "钉钉")) out += "social"
        if (category == ApplicationInfo.CATEGORY_AUDIO || has("music", "音乐", "netease.cloudmusic", "spotify", "kuwo", "kugou", "qqmusic")) out += "music"
        if (category == ApplicationInfo.CATEGORY_VIDEO || has("video", "视频", "bili", "youtube", "iqiyi", "youku")) out += "video"
        if (has("health", "fitness", "运动", "计步", "strava")) out += "fitness"
        if (has("browser", "chrome", "浏览器")) out += "browser"
        if (category == ApplicationInfo.CATEGORY_NEWS || has("news", "头条", "资讯", "article.news")) out += "news"
        if (has("taobao", "jingdong", "pinduoduo", "meituan", "eleme", "didi", "淘宝", "京东", "美团", "外卖", "打车")) out += "local"
        if (has("dialer", "contacts", "mms", "messaging", "电话", "短信", "通讯录")) out += "phone"
        if (has("filemanager", "文件管理", "explorer", "documentsui")) out += "files"
        if (category == ApplicationInfo.CATEGORY_PRODUCTIVITY) out += "productivity"
        if (system && out.isEmpty()) out += "productivity"
        return out
    }

    private fun Set<String>.any(vararg keys: String): Boolean = keys.any { it in this }
}
