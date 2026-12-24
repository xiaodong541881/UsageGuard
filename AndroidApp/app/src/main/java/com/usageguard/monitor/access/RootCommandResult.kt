package com.usageguard.monitor.access

/** Root 通道或 Shizuku（root 身份）执行命令后的结果。 */
internal data class RootCommandResult(val exitCode: Int, val output: String)