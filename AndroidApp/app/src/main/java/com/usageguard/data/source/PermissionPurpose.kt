package com.usageguard.data.source

/**
 * 权限/操作用途说明（事件详情页用户视角简短解释）。
 * 接受原始 op（如 android:GET_USAGE_STATS / GET_USAGE_STATS）或中文操作名；
 * 未识别操作给出通用说明，不编造具体能力。
 */
fun opPurpose(opOrLabel: String): String {
    val key = opOrLabel.trim().removePrefix("android:").uppercase()
    return when (key) {
        "GET_USAGE_STATS", "使用情况统计" ->
            "统计各应用的屏幕使用时长与启动情况，用于查看使用习惯。"
        "FINE_LOCATION", "COARSE_LOCATION", "MONITOR_LOCATION", "ACCESS_BACKGROUND_LOCATION",
        "LOCATION_UPDATE", "GNSS", "精确定位", "大致定位", "位置监控", "定位" ->
            "获取设备位置，用于地图导航、附近服务或位置相关功能。"
        "CAMERA", "PHONE_CALL_CAMERA", "CAMERA_OPEN", "CAMERA_STATE", "相机", "通话相机" ->
            "调用相机拍摄照片或视频，用于扫码、拍照或视频通话。"
        "RECORD_AUDIO", "PHONE_CALL_MICROPHONE", "RECORD_AUDIO_OUTPUT", "MUTE_MICROPHONE",
        "麦克风录音", "通话麦克风", "录音输出", "麦克风" ->
            "使用麦克风录制声音，用于语音输入、通话或录音。"
        "READ_CONTACTS", "WRITE_CONTACTS", "读取通讯录", "写入通讯录", "通讯录" ->
            "读取或修改通讯录，用于查找联系人、拨号或同步联系人。"
        "READ_SMS", "WRITE_SMS", "SEND_SMS", "READ_ICC_SMS", "RECEIVE_SMS", "RECEIVE_MMS",
        "RECEIVE_WAP_PUSH", "读取短信", "写入短信", "发送短信", "接收短信", "短信" ->
            "读取或收发短信，用于接收验证码、管理短信或处理消息。"
        "READ_CALL_LOG", "WRITE_CALL_LOG", "读取通话记录", "写入通话记录", "通话记录" ->
            "读取或写入通话记录，用于查看、管理历史通话信息。"
        "READ_PHONE_STATE", "READ_PHONE_NUMBERS", "CALL_PHONE", "PROCESS_OUTGOING_CALLS",
        "READ_PRECISE_PHONE_STATE", "READ_CELL_INFO", "读取电话状态", "读取手机号", "拨打电话",
        "处理去电", "电话" ->
            "读取电话与网络状态，用于通话、设备识别或网络判断。"
        "READ_CALENDAR", "WRITE_CALENDAR", "读取日历", "写入日历", "日历" ->
            "读取或写入日历日程，用于添加提醒或查看日程安排。"
        "READ_CLIPBOARD", "WRITE_CLIPBOARD", "读取剪贴板", "写入剪贴板", "剪贴板" ->
            "读取或写入剪贴板内容，用于复制、粘贴或快捷填充。"
        "GET_ACCOUNTS", "获取账户", "账户" ->
            "读取设备上的账户列表，用于登录、同步或账号管理。"
        "ACCESS_MEDIA_LOCATION", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO",
        "READ_MEDIA_VISUAL_USER_SELECTED", "READ_MEDIA_AUDIO", "媒体位置", "读取照片", "读取视频",
        "读取音频", "用户选择的媒体", "照片与视频", "音频" ->
            "读取设备中的照片、视频或音频，用于选择与展示媒体内容。"
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE",
        "读取外部存储", "写入外部存储", "管理所有文件", "文件与存储" ->
            "读取或写入设备存储，用于选择文件、保存内容或备份数据。"
        "READ_DEVICE_IDENTIFIERS", "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER",
        "读取设备标识", "设备认证", "设备标识" ->
            "读取设备标识信息，用于安全校验、账号绑定或设备识别。"
        "WIFI_SCAN", "NEARBY_WIFI_DEVICES", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT",
        "BLUETOOTH_ADVERTISE", "READ_WIFI_INFO", "CHANGE_WIFI_STATE", "扫描 Wi-Fi",
        "附近 Wi-Fi 设备", "蓝牙扫描", "蓝牙连接", "蓝牙广播", "读取 Wi-Fi 信息", "修改 Wi-Fi 状态",
        "附近设备" ->
            "扫描或连接附近设备，用于蓝牙配件、投屏或附近网络发现。"
        "BODY_SENSORS", "ACTIVITY_RECOGNITION", "ACTIVITY_RECOGNITION_SOURCE",
        "身体传感器", "活动识别", "活动识别来源", "身体与运动" ->
            "读取身体传感器或运动数据，用于记录步数、心率等健康信息。"
        "ACCESS_NOTIFICATIONS", "POST_NOTIFICATION", "POST_PROMOTED_NOTIFICATIONS",
        "RECEIVE_SENSITIVE_NOTIFICATIONS", "通知访问", "发送通知", "发送推广通知", "接收敏感通知",
        "通知与无障碍" ->
            "读取或发送通知，用于通知管理、提醒聚合或消息推送。"
        "ACCESS_ACCESSIBILITY", "BIND_ACCESSIBILITY_SERVICE", "CHANGE_ACCESSIBILITY",
        "无障碍服务", "绑定无障碍服务", "修改无障碍设置" ->
            "使用无障碍服务读取界面或执行辅助操作，用于辅助功能与自动化。"
        "SYSTEM_ALERT_WINDOW", "SYSTEM_APPLICATION_OVERLAY", "TOAST_WINDOW",
        "悬浮窗", "系统悬浮窗", "气泡提示窗", "悬浮窗与安装" ->
            "在其他应用上层显示悬浮窗，用于悬浮按钮、小窗或提示。"
        "REQUEST_INSTALL_PACKAGES", "安装未知应用" ->
            "请求安装其他应用，用于应用更新或安装下载的安装包。"
        "ACTIVATE_VPN", "ESTABLISH_VPN_SERVICE", "VPN 激活", "建立 VPN 服务", "VPN" ->
            "建立或使用 VPN 连接，用于加密网络流量或访问内网。"
        "WAKE_LOCK", "START_FOREGROUND", "RUN_IN_BACKGROUND", "RUN_ANY_IN_BACKGROUND",
        "保持唤醒", "启动前台服务", "后台与唤醒" ->
            "让应用在后台保持运行或唤醒设备，用于完成持续任务。"
        "ACCESS_LOCAL_NETWORK", "访问本地网络", "本地网络" ->
            "访问局域网内的设备和服务，用于投屏、文件互传或本地连接。"
        "TAKE_AUDIO_FOCUS", "CONTROL_AUDIO", "AUDIO_STATE", "AUDIO_ALARM_VOLUME",
        "AUDIO_MEDIA_VOLUME", "AUDIO_NOTIFICATION_VOLUME", "AUDIO_RING_VOLUME", "AUDIO_VOICE_VOLUME",
        "获取音频焦点", "控制音频", "音频状态", "闹钟音量", "媒体音量", "通知音量", "铃声音量", "通话音量" ->
            "控制音频播放与音量，用于播放媒体、通话或提示音。"
        "VIBRATE", "振动" ->
            "控制设备振动，用于来电、消息或操作反馈提醒。"
        "MONITOR_INPUT", "TOUCH_SCREEN", "KEYGUARD", "INTERACTIVE", "INPUT_METHOD",
        "监控输入", "触摸屏幕", "锁屏", "屏幕交互", "输入法" ->
            "读取或模拟输入与屏幕交互状态，用于自动化或辅助操作。"
        "USE_BIOMETRIC", "FINGERPRINT", "生物识别", "指纹" ->
            "调用指纹或生物识别验证，用于解锁、支付或身份确认。"
        "USE_FULL_SCREEN_INTENT", "TURN_SCREEN_ON", "全屏通知", "唤醒屏幕" ->
            "在锁屏或息屏时显示提醒并唤醒屏幕，用于来电与重要通知。"
        "WRITE_SETTINGS", "ACCESS_RESTRICTED_SETTINGS", "修改系统设置", "修改受限设置" ->
            "修改系统设置项，用于调整应用所需的系统开关或配置。"
        "UWB_RANGING", "UWB 测距" ->
            "使用超宽带测距，用于近距离设备定位与方向感知。"
        "PROJECT_MEDIA", "MEDIA_ROUTING_CONTROL", "投屏媒体", "媒体路由控制" ->
            "发现并控制媒体投放设备，用于投屏或音频输出切换。"
        "READ_RESTRICTED_MESSAGES", "读取受限消息" ->
            "读取系统受限消息，用于接收特定服务或运营商通知。"
        else -> if (key.startsWith("VENDOR:") || key.contains("系统扩展")) {
            "执行厂商扩展的系统操作，用于设备特色功能或系统服务。"
        } else {
            "执行与应用运行相关的系统操作，具体用途由应用功能决定。"
        }
    }
}