package com.usageguard.core.probe

/**
 * 应用进程与 shell 身份探针进程共享的协议常量。
 * 两端从同一个 APK 启动，协议版本或字段变化时必须同步提高 [VERSION]。
 */
object ProbeProtocol {
    const val VERSION = 33
    const val STOP_PARTIAL_TRACE = "partial_trace"
    const val SHELL_UID = 2000
    const val MAIN_CLASS = "com.usageguard.core.probe.ProbeMain"
    const val PROCESS_NAME = "usageguard_probe"
    const val ACTION_READY = "com.usageguard.action.PROBE_READY"

    /** 只有持有 DUMP 权限的 shell 身份进程才能投递探针 binder。 */
    const val SENDER_PERMISSION = "android.permission.DUMP"

    const val EXTRA_BINDER = "probe_binder"
    const val EXTRA_UID = "probe_uid"
    const val EXTRA_PROTOCOL = "probe_protocol"
    const val EXTRA_SOURCE = "probe_source"
    const val EXTRA_UPDATED_AT = "probe_updated_at"
    const val EXTRA_TOKEN = "probe_token"

    /** 单次查询权限包名的上限，避免一次 binder 事务超过大小限制。 */
    const val MAX_PERMISSION_PACKAGES = 100

    fun dataDirectory(packageName: String): String = "/data/local/tmp/$packageName"
}

/** 应用管理命令失败后的机器可读原因。 */
enum class PackageChangeFailure {
    PERMISSION_DENIED,
    NOT_APPLIED,
    UNVERIFIED,
    POLICY_BLOCKED,
    VENDOR_BLOCKED,
    RESET_ONLY;

    companion object {
        private const val ROOT_ONLY_REMOVE = "Failure [only root can delete system app for a particular user]"
        private val BLOCKED_LINES = setOf(
            "Failure [DELETE_FAILED_DEVICE_POLICY_MANAGER]",
            "Failure [DELETE_FAILED_USER_RESTRICTED]",
            "Failure [DELETE_FAILED_OWNER_BLOCKED]"
        )
        private val DENIED_PREFIX = Regex(
            """^(?:Error:\s*)?(?:(?:java\.lang\.)?Security\s*Exception|Permission Denial|Permission denied)(?::|\.|$)""",
            RegexOption.IGNORE_CASE
        )

        fun fromCommandOutput(output: String): PackageChangeFailure? {
            val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.any { it in BLOCKED_LINES }) return POLICY_BLOCKED
            val denied = lines.any { line ->
                line.equals(ROOT_ONLY_REMOVE, ignoreCase = true) || DENIED_PREFIX.containsMatchIn(line)
            }
            return if (denied) PERMISSION_DENIED else null
        }

        /** 命令返回成功不代表应用已经针对当前用户卸载，需要再查一次安装状态。 */
        fun uninstall(succeeded: Boolean, output: String, installed: Boolean?): PackageChangeFailure? {
            val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val reportedSuccess = lines.any { it == "Success" }
            if (installed == false && succeeded && reportedSuccess && fromCommandOutput(output) == null) {
                return null
            }
            if (installed != true || output == "pm timed out") return UNVERIFIED
            return fromCommandOutput(output) ?: NOT_APPLIED
        }
    }
}