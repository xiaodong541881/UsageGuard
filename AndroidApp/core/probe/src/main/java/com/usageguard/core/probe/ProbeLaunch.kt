package com.usageguard.core.probe

/**
 * 生成启动/守护探针进程的 shell 命令。
 * 探针以 Android shell 身份从已安装 APK 直接运行，并由一个短守护循环在异常退出后重新拉起；
 * 退出码 0（主动停止/重复启动/APK 已更新）或 143（被外部终止）时守护循环结束。
 */
object ProbeLaunch {
    private val SAFE_PACKAGE = Regex("[A-Za-z0-9_.]+")
    private const val LOG_ROTATE_BYTES = 262_144
    private const val RESTART_DELAY_SECONDS = 5
    private const val SHELL_SELINUX_CONTEXT = "u:r:shell:s0"

    fun startCommand(
        apkPath: String,
        packageName: String,
        config: String,
        stopWhenDeveloperOff: Boolean = true
    ): String {
        require(SAFE_PACKAGE.matches(packageName)) { "invalid package" }
        val dataDir = ProbeProtocol.dataDirectory(packageName)
        val logPath = "$dataDir/probe.log"

        val enterShellContext = buildString {
            append("cur_ctx=\$(cat /proc/self/attr/current 2>/dev/null); ")
            append("case \"\$cur_ctx\" in $SHELL_SELINUX_CONTEXT*) ;; ")
            append("*) echo -n $SHELL_SELINUX_CONTEXT 2>/dev/null >/proc/self/attr/current || ")
            append("echo \"\$(date +%s) supervisor: kept context \$cur_ctx\" ;; esac; ")
            append("exec </dev/null >>$logPath 2>&1; ")
        }

        val stopGuard = if (stopWhenDeveloperOff) {
            "if [ \"\$(settings get global development_settings_enabled 2>/dev/null)\" = 0 ]; then break; fi; "
        } else {
            ""
        }

        val monitorLoop = buildString {
            append("while :; do ")
            append("app_process /system/bin --nice-name=${ProbeProtocol.PROCESS_NAME} ")
            append("${ProbeProtocol.MAIN_CLASS} $packageName ${ProbeProtocol.VERSION} \"\$CLASSPATH\"; ")
            append("rc=\$?; echo \"\$(date +%s) supervisor: monitor exited rc=\$rc\"; ")
            append("if [ \$rc -eq 0 ] || [ \$rc -eq 143 ]; then break; fi; ")
            append("sleep $RESTART_DELAY_SECONDS; ")
            append("if [ ! -f \"\$CLASSPATH\" ]; then break; fi; ")
            append(stopGuard)
            append("done")
        }
        val supervisor = enterShellContext + monitorLoop

        return buildString {
            append("export CLASSPATH=${quote(apkPath)}; ")
            append("umask 077; mkdir -p $dataDir && chmod 700 $dataDir || exit 1; ")
            append("tmp=\$(mktemp $dataDir/.launch-config.XXXXXX) || exit 1; ")
            append("printf '%s' ${quote(config)} > \"\$tmp\" && mv -f \"\$tmp\" $dataDir/config.json || exit 1; ")
            append("if [ -f $logPath ]; then ")
            append("size=\$(wc -c <$logPath 2>/dev/null || echo 0); ")
            append("if [ \"\$size\" -gt $LOG_ROTATE_BYTES ]; then mv -f $logPath $logPath.1; fi; fi; ")
            append("(setsid sh -c ${quote(supervisor)} </dev/null >>$logPath 2>&1 &); ")
            append("i=0; ")
            append("until pidof ${ProbeProtocol.PROCESS_NAME} >/dev/null 2>&1; do ")
            append("if [ \$i -ge 50 ]; then tail -n 20 $logPath 2>/dev/null; exit 2; fi; ")
            append("sleep 0.1; i=\$((i+1)); done; ")
            append("exit 0")
        }
    }

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}