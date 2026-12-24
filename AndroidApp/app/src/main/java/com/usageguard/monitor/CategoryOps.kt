package com.usageguard.monitor

/**
 * AppOps 短名（大写，无 android: 前缀）与行为类别的映射。
 *
 * 用于「权限一键管理」与「隐私仪表盘」：探针 AppAccess 的 ops/capabilities 接口接受
 * 逗号分隔的短名列表（AppAccess.kt opList = `[A-Z0-9_]+(?:,[A-Z0-9_]+)*`），与探针
 * 采集配置（MonitorManager.OPS 的全名 android:*）对应——每个短名 = 全名去掉前缀并转大写。
 */
val categoryOpsShort: LinkedHashMap<String, List<String>> = linkedMapOf(
    "定位" to listOf("FINE_LOCATION", "COARSE_LOCATION", "MONITOR_LOCATION"),
    "摄像头" to listOf("CAMERA", "PHONE_CALL_CAMERA"),
    "麦克风" to listOf("RECORD_AUDIO", "PHONE_CALL_MICROPHONE", "RECORD_AUDIO_OUTPUT"),
    "通讯录" to listOf("READ_CONTACTS", "WRITE_CONTACTS"),
    "短信" to listOf(
        "READ_SMS", "READ_ICC_SMS", "RECEIVE_SMS", "RECEIVE_MMS",
        "RECEIVE_WAP_PUSH", "SEND_SMS", "WRITE_SMS"
    ),
    "通话记录" to listOf("READ_CALL_LOG", "WRITE_CALL_LOG"),
    "电话" to listOf("READ_PHONE_NUMBERS", "READ_PHONE_STATE", "CALL_PHONE", "PROCESS_OUTGOING_CALLS"),
    "日历" to listOf("READ_CALENDAR", "WRITE_CALENDAR"),
    "剪贴板" to listOf("READ_CLIPBOARD", "WRITE_CLIPBOARD"),
    "账户" to listOf("GET_ACCOUNTS"),
    "照片与视频" to listOf(
        "ACCESS_MEDIA_LOCATION", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO",
        "READ_MEDIA_VISUAL_USER_SELECTED"
    ),
    "音频" to listOf("READ_MEDIA_AUDIO"),
    "文件与存储" to listOf(
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE"
    ),
    "设备标识" to listOf("READ_DEVICE_IDENTIFIERS", "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER"),
    "附近设备" to listOf("WIFI_SCAN", "NEARBY_WIFI_DEVICES", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT"),
    "身体与运动" to listOf("BODY_SENSORS", "ACTIVITY_RECOGNITION"),
    "使用情况" to listOf("GET_USAGE_STATS"),
    "通知与无障碍" to listOf("ACCESS_NOTIFICATIONS", "ACCESS_ACCESSIBILITY"),
    "悬浮窗与安装" to listOf("SYSTEM_ALERT_WINDOW", "REQUEST_INSTALL_PACKAGES"),
    "VPN" to listOf("ACTIVATE_VPN"),
)

/** 全部受管 AppOps 短名（扁平，去重，顺序同分类）。 */
val ALL_OPS_SHORT: List<String> = categoryOpsShort.values.flatten().distinct()

/** AppOps 短名 → 同名/对应的 Android 运行时权限（pm revoke/grant 用）。无对应返回 null。 */
fun opRuntimePermission(op: String): String? = when (op) {
    "FINE_LOCATION" -> "android.permission.ACCESS_FINE_LOCATION"
    "COARSE_LOCATION" -> "android.permission.ACCESS_COARSE_LOCATION"
    "CAMERA" -> "android.permission.CAMERA"
    "RECORD_AUDIO" -> "android.permission.RECORD_AUDIO"
    "READ_CONTACTS", "WRITE_CONTACTS" -> "android.permission.$op"
    "READ_SMS", "RECEIVE_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH", "SEND_SMS", "WRITE_SMS" -> "android.permission.$op"
    "READ_CALL_LOG", "WRITE_CALL_LOG" -> "android.permission.$op"
    "READ_PHONE_NUMBERS", "READ_PHONE_STATE", "CALL_PHONE", "PROCESS_OUTGOING_CALLS" -> "android.permission.$op"
    "READ_CALENDAR", "WRITE_CALENDAR" -> "android.permission.$op"
    "GET_ACCOUNTS" -> "android.permission.GET_ACCOUNTS"
    "ACCESS_MEDIA_LOCATION", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO",
    "READ_MEDIA_VISUAL_USER_SELECTED", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
    "MANAGE_EXTERNAL_STORAGE" -> "android.permission.$op"
    "BODY_SENSORS", "ACTIVITY_RECOGNITION" -> "android.permission.$op"
    "NEARBY_WIFI_DEVICES", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT" -> "android.permission.$op"
    "SYSTEM_ALERT_WINDOW" -> "android.permission.SYSTEM_ALERT_WINDOW"
    "REQUEST_INSTALL_PACKAGES" -> "android.permission.REQUEST_INSTALL_PACKAGES"
    else -> null
}

/** AppOps 短名的中文标签（类别内展开明细用）。未知返回「其他权限」。
 *  同时接受带 android: 前缀的小写全名（探针事件原始 op）——先规范化再匹配。 */
fun opShortLabel(op: String): String {
    val key = op.removePrefix("android:").uppercase()
    return when (key) {
    "FINE_LOCATION" -> "精确定位"
    "COARSE_LOCATION" -> "大致定位"
    "MONITOR_LOCATION" -> "位置监控"
    "CAMERA" -> "相机"
    "PHONE_CALL_CAMERA" -> "通话相机"
    "RECORD_AUDIO" -> "麦克风录音"
    "PHONE_CALL_MICROPHONE" -> "通话麦克风"
    "RECORD_AUDIO_OUTPUT" -> "录音输出"
    "READ_CONTACTS" -> "读取通讯录"
    "WRITE_CONTACTS" -> "写入通讯录"
    "READ_SMS" -> "读取短信"
    "READ_ICC_SMS" -> "读取 ICC 短信"
    "RECEIVE_SMS" -> "接收短信"
    "RECEIVE_MMS" -> "接收彩信"
    "RECEIVE_WAP_PUSH" -> "接收 WAP 推送"
    "SEND_SMS" -> "发送短信"
    "WRITE_SMS" -> "写入短信"
    "READ_CALL_LOG" -> "读取通话记录"
    "WRITE_CALL_LOG" -> "写入通话记录"
    "READ_PHONE_NUMBERS" -> "读取手机号"
    "READ_PHONE_STATE" -> "读取电话状态"
    "CALL_PHONE" -> "拨打电话"
    "PROCESS_OUTGOING_CALLS" -> "处理去电"
    "READ_CALENDAR" -> "读取日历"
    "WRITE_CALENDAR" -> "写入日历"
    "READ_CLIPBOARD" -> "读取剪贴板"
    "WRITE_CLIPBOARD" -> "写入剪贴板"
    "GET_ACCOUNTS" -> "获取账户"
    "ACCESS_MEDIA_LOCATION" -> "媒体位置"
    "READ_MEDIA_IMAGES" -> "读取照片"
    "READ_MEDIA_VIDEO" -> "读取视频"
    "READ_MEDIA_AUDIO" -> "读取音频"
    "READ_MEDIA_VISUAL_USER_SELECTED" -> "用户选择的媒体"
    "READ_EXTERNAL_STORAGE" -> "读取外部存储"
    "WRITE_EXTERNAL_STORAGE" -> "写入外部存储"
    "MANAGE_EXTERNAL_STORAGE" -> "管理所有文件"
    "READ_DEVICE_IDENTIFIERS" -> "读取设备标识"
    "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER" -> "设备认证"
    "WIFI_SCAN" -> "扫描 Wi-Fi"
    "NEARBY_WIFI_DEVICES" -> "附近 Wi-Fi 设备"
    "BLUETOOTH_SCAN" -> "蓝牙扫描"
    "BLUETOOTH_CONNECT" -> "蓝牙连接"
    "BODY_SENSORS" -> "身体传感器"
    "ACTIVITY_RECOGNITION" -> "活动识别"
    "GET_USAGE_STATS" -> "使用情况统计"
    "ACCESS_NOTIFICATIONS" -> "通知访问"
    "ACCESS_ACCESSIBILITY" -> "无障碍服务"
    "ACTIVATE_VPN" -> "VPN 激活"
    "SYSTEM_ALERT_WINDOW" -> "悬浮窗"
    "TAKE_AUDIO_FOCUS" -> "获取音频焦点"
    "CONTROL_AUDIO" -> "控制音频"
    "VIBRATE" -> "振动"
    "WAKE_LOCK" -> "保持唤醒"
    "ACCESS_LOCAL_NETWORK" -> "访问本地网络"
    "START_FOREGROUND" -> "启动前台服务"
    "REQUEST_INSTALL_PACKAGES" -> "安装未知应用"
    "READ_WIFI_INFO" -> "读取 Wi-Fi 信息"
    "LOCATION_UPDATE" -> "定位更新"
    "MONITOR_INPUT" -> "监控输入"
    "TOUCH_SCREEN" -> "触摸屏幕"
    "KEYGUARD" -> "锁屏"
    "CHANGE_ACCESSIBILITY" -> "修改无障碍设置"
    "CAMERA_OPEN" -> "相机开启"
    "CAMERA_STATE" -> "相机状态"
    "AUDIO_STATE" -> "音频状态"
    "INTERACTIVE" -> "屏幕交互"
    "INPUT_METHOD" -> "输入法"
    "FINGERPRINT" -> "指纹"
    "ACCESS_RESTRICTED_SETTINGS" -> "修改受限设置"
    "ACTIVITY_RECOGNITION_SOURCE" -> "活动识别来源"
    "AUDIO_ALARM_VOLUME" -> "闹钟音量"
    "AUDIO_MEDIA_VOLUME" -> "媒体音量"
    "AUDIO_NOTIFICATION_VOLUME" -> "通知音量"
    "AUDIO_RING_VOLUME" -> "铃声音量"
    "AUDIO_VOICE_VOLUME" -> "通话音量"
    "BIND_ACCESSIBILITY_SERVICE" -> "绑定无障碍服务"
    "BLUETOOTH_ADVERTISE" -> "蓝牙广播"
    "CHANGE_WIFI_STATE" -> "修改 Wi-Fi 状态"
    "CONTROL_AUDIO_PARTIAL" -> "部分音频控制"
    "ESTABLISH_VPN_SERVICE" -> "建立 VPN 服务"
    "FINE_LOCATION_SOURCE" -> "精确定位来源"
    "MEDIA_ROUTING_CONTROL" -> "媒体路由控制"
    "MONITOR_HIGH_POWER_LOCATION" -> "高耗电定位监控"
    "MUTE_MICROPHONE" -> "麦克风静音"
    "POST_NOTIFICATION" -> "发送通知"
    "POST_PROMOTED_NOTIFICATIONS" -> "发送推广通知"
    "PROJECT_MEDIA" -> "投屏媒体"
    "READ_CELL_INFO" -> "读取基站信息"
    "READ_RESTRICTED_MESSAGES" -> "读取受限消息"
    "RECEIVE_SENSITIVE_NOTIFICATIONS" -> "接收敏感通知"
    "SYSTEM_APPLICATION_OVERLAY" -> "系统悬浮窗"
    "TOAST_WINDOW" -> "气泡提示窗"
    "TURN_SCREEN_ON" -> "唤醒屏幕"
    "USE_BIOMETRIC" -> "生物识别"
    "USE_FULL_SCREEN_INTENT" -> "全屏通知"
    "UWB_RANGING" -> "UWB 测距"
    "WRITE_SETTINGS" -> "修改系统设置"
    else -> "其他权限"
    }
}
