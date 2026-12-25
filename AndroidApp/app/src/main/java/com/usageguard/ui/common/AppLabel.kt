package com.usageguard.ui.common

/**
 * 应用名称/包名可读性映射（纯 JVM 可测）。
 *
 * 常见英文应用名、系统组件、扩展名尽量映射为中文可读名称；
 * 纯英文包名尽量给出中文可读说明；解析不到用包名兜底。
 * 保证结果不为空白、不乱码、不只剩一两个字。
 */
object AppLabel {

    /** 精确匹配（忽略大小写）：常见应用名 / 系统组件 / 扩展名 → 中文可读名称。 */
    private val EXACT: Map<String, String> = mapOf(
        // 系统组件 / 扩展
        "Bluetooth Extension" to "蓝牙扩展",
        "Bluetooth" to "蓝牙",
        "Bluetooth MIDI Service" to "蓝牙 MIDI 服务",
        "LTE Broadcast Manager" to "LTE 广播管理",
        "LTE Broadcast" to "LTE 广播",
        "Cell Broadcast" to "小区广播",
        "SIM Toolkit" to "SIM 卡工具",
        "NFC" to "NFC 服务",
        "Secure Element Service" to "安全元件服务",
        "MTP Host" to "MTP 主机",
        "Shell" to "Shell 命令",
        "Android System" to "安卓系统",
        "Android" to "安卓系统",
        "System UI" to "系统界面",
        "Settings" to "系统设置",
        "Launcher" to "桌面",
        "Package Installer" to "软件包安装程序",
        "Google Play services" to "谷歌 Play 服务",
        "Google Services Framework" to "谷歌服务框架",
        "Google Play Store" to "应用商店",
        "Media Storage" to "媒体存储",
        "Download Manager" to "下载管理",
        "Contacts Storage" to "通讯录存储",
        "Telephony" to "电话服务",
        "Messaging" to "信息",
        "Calendar" to "日历",
        "Camera" to "相机",
        "Gallery" to "相册",
        "Music" to "音乐",
        "Videos" to "视频",
        "Maps" to "地图",
        "Clock" to "时钟",
        "Calculator" to "计算器",
        "Recorder" to "录音机",
        "Notes" to "便签",
        "Weather" to "天气",
        "Keyboard" to "输入法",
        "Input Method" to "输入法",
        "Wallpaper" to "壁纸",
        "Theme Manager" to "主题壁纸",
        "Themes" to "主题壁纸",
        "File Manager" to "文件管理",
        "Security" to "安全中心",
        "Mi Security" to "安全中心",
        "Browser" to "浏览器",
        "GetApps" to "应用商店",
        "Mi App Store" to "应用商店",
        "Market" to "应用商店",
        "MiHome" to "系统桌面",
        "MiuHome" to "系统桌面",
        "MiUI Home" to "系统桌面",
        "Xiaomi Home" to "系统桌面",
        "Millet" to "小米",
        "Push Service" to "推送服务",
        "Mi Share" to "小米互传",
        "Mi Drop" to "小米互传",
        "Game Center" to "游戏中心",
        "Battery" to "电池",
        "Device Health" to "设备健康",
        "Screen Recorder" to "屏幕录制",
        "Scanner" to "扫一扫",
        "Mi Video" to "小米视频",
        "Mi Music" to "小米音乐",
        "Mi Browser" to "小米浏览器",
        "Mi Calendar" to "小米日历",
        "Mi Notes" to "小米便签",
        "Mi Gallery" to "小米相册",
        // 常见应用
        "WeChat" to "微信",
        "QQ" to "QQ",
        "WhatsApp" to "WhatsApp 通信",
        "Telegram" to "Telegram 通信",
        "DingTalk" to "钉钉",
        "Alipay" to "支付宝",
        "Taobao" to "淘宝",
        "JD" to "京东",
        "Meituan" to "美团",
        "Ele.me" to "饿了么",
        "Didi" to "滴滴出行",
        "Bilibili" to "哔哩哔哩",
        "Douyin" to "抖音",
        "Kuaishou" to "快手",
        "Baidu" to "百度",
        "AMap" to "高德地图",
        "Chrome" to "Chrome 浏览器",
        "Firefox" to "Firefox 火狐浏览器",
        "YouTube" to "YouTube 视频",
        "Instagram" to "Instagram 图片社交",
        "Twitter" to "推特",
        "Facebook" to "脸书",
        "NetEase Cloud Music" to "网易云音乐",
        "WPS Office" to "WPS 办公",
    )

    /** 常见包名 → 中文可读名称（label 缺失 / 纯包名形态时使用）。 */
    private val PKG: Map<String, String> = mapOf(
        "com.tencent.mm" to "微信",
        "com.tencent.mobileqq" to "QQ",
        "com.tencent.wework" to "企业微信",
        "com.tencent.tmgp.dfm" to "三角洲行动",
        "com.sdu.didi.psnger" to "滴滴出行",
        "com.eg.android.AlipayGphone" to "支付宝",
        "com.taobao.taobao" to "淘宝",
        "com.jingdong.app.mall" to "京东",
        "com.meituan.app" to "美团",
        "com.sankuai.meituan" to "美团",
        "me.ele" to "饿了么",
        "tv.danmaku.bili" to "哔哩哔哩",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.kuaishou.nebula" to "快手",
        "com.baidu.searchbox" to "百度",
        "com.autonavi.minimap" to "高德地图",
        "com.xiaomi.market" to "应用商店",
        "com.miui.home" to "系统桌面",
        "com.android.settings" to "系统设置",
        "com.android.systemui" to "系统界面",
        "com.android.phone" to "电话服务",
        "com.android.browser" to "浏览器",
        "android" to "安卓系统",
        "com.xiaomi.aicr" to "AI 通话",
        "com.xiaomi.finddevice" to "查找设备",
        "com.xiaomi.account" to "小米账号",
        "com.miui.securitycenter" to "安全中心",
        "com.miui.securitycore" to "安全服务",
        "com.miui.voiceassist" to "小爱同学",
        "com.miui.powerkeeper" to "省电与性能",
        "com.miui.gallery" to "相册",
        "com.miui.aod" to "息屏显示",
        "com.xiaomi.mipicks" to "应用商店",
        "com.android.calendar" to "日历",
        "com.android.vending" to "谷歌应用商店",
        "com.google.android.gms" to "谷歌 Play 服务",
        "org.mozilla.firefox" to "Firefox 火狐浏览器",
    )

    /** 子串匹配（仅纯 ASCII 长标签，避免误伤短词；按键长降序优先）。 */
    private val CONTAINS: List<Pair<String, String>> = listOf(
        "bluetooth extension" to "蓝牙扩展",
        "lte broadcast" to "LTE 广播管理",
        "cell broadcast" to "小区广播",
        "sim toolkit" to "SIM 卡工具",
        "google play services" to "谷歌 Play 服务",
        "google services framework" to "谷歌服务框架",
        "google play store" to "应用商店",
        "package installer" to "软件包安装程序",
        "theme manager" to "主题壁纸",
        "theme store" to "主题壁纸",
        "file manager" to "文件管理",
        "download manager" to "下载管理",
        "media storage" to "媒体存储",
        "contacts storage" to "通讯录存储",
        "android system" to "安卓系统",
        "system ui" to "系统界面",
        "screen recorder" to "屏幕录制",
        "input method" to "输入法",
        "mi share" to "小米互传",
        "mi drop" to "小米互传",
        "mi browser" to "小米浏览器",
        "mi video" to "小米视频",
        "mi music" to "小米音乐",
        "mi security" to "安全中心",
        "game center" to "游戏中心",
        "device health" to "设备健康",
        "netease cloud music" to "网易云音乐",
        "wps office" to "WPS 办公",
        "whatsapp" to "WhatsApp 通信",
        "telegram" to "Telegram 通信",
        "dingtalk" to "钉钉",
        "instagram" to "Instagram 图片社交",
        "facebook" to "脸书",
        "youtube" to "YouTube 视频",
        "chrome" to "Chrome 浏览器",
        "firefox" to "Firefox 火狐浏览器",
        "bilibili" to "哔哩哔哩",
        "kuaishou" to "快手",
        "douyin" to "抖音",
        "taobao" to "淘宝",
        "meituan" to "美团",
        "ele.me" to "饿了么",
        "didi" to "滴滴出行",
        "baidu" to "百度",
        "amap" to "高德地图",
        "wechat" to "微信",
        "alipay" to "支付宝",
        "bluetooth" to "蓝牙",
        "telephony" to "电话服务",
        "messaging" to "信息",
        "calendar" to "日历",
        "camera" to "相机",
        "gallery" to "相册",
        "music" to "音乐",
        "videos" to "视频",
        "maps" to "地图",
        "clock" to "时钟",
        "calculator" to "计算器",
        "recorder" to "录音机",
        "weather" to "天气",
        "keyboard" to "输入法",
        "wallpaper" to "壁纸",
        "security" to "安全中心",
        "browser" to "浏览器",
        "launcher" to "桌面",
        "settings" to "系统设置",
    ).sortedByDescending { it.first.length }

    /** 合法安卓包名（至少一段点分、首字符为字母）；用于过滤 AppOps 事件里的系统身份（audioserver / cameraserver / system:0 等）。 */
    private val PACKAGE_NAME = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")

    fun isPackageName(pkg: String): Boolean = PACKAGE_NAME.matches(pkg)

    /** 纯包名形态（全 ASCII 且含点，如 com.xxx.yyy）。 */
    private fun isPkgLike(s: String): Boolean =
        s.isNotEmpty() && s.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' } && s.contains('.')

    /**
     * 返回可读应用名：常见英文应用名/系统组件/扩展名映射中文；
     * 纯英文包名给中文可读说明；解析不到用包名兜底；不空白、不乱码、不只剩一两个字。
     */
    fun readable(label: String, pkg: String): String {
        val t = label.trim()
        EXACT.entries.firstOrNull { (k, _) -> t.equals(k, ignoreCase = true) }?.let { return it.value }
        if (t.isNotBlank() && t.all { it.code < 128 }) {
            val lower = t.lowercase()
            CONTAINS.firstOrNull { (k, _) -> lower.contains(k) }?.let { return it.second }
        }
        if (t.isBlank() || t.length < 2 || isPkgLike(t)) {
            PKG[pkg]?.let { return it }
            val seg = pkg.substringAfterLast('.').takeIf { it.length >= 4 }
            return if (seg != null) seg.replaceFirstChar { it.uppercase() } else pkg
        }
        return t
    }
}
