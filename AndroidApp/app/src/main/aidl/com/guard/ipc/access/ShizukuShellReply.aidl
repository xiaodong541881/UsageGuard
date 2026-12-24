package com.guard.ipc.access;

/** 辅助进程执行命令的结果：error=0 表示命令已跑完，exitCode 与合并输出有效。 */
parcelable ShizukuShellReply {
    int error = 0;
    int exitCode = -1;
    String output = "";
}