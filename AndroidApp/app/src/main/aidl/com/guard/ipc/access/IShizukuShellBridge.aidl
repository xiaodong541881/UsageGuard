package com.guard.ipc.access;

import com.guard.ipc.access.ShizukuShellReply;

/**
 * 用量管家 Shizuku 辅助进程接口：Shizuku 以 shell 或 root 身份启动本应用声明的短生命周期服务，
 * 该接口只负责在辅助进程内执行启动探针/应用管理所需的命令并返回结果。
 */
interface IShizukuShellBridge {
    // Shizuku 用户服务约定的销毁事务号，用于让 Shizuku 主动结束辅助进程。
    void destroy() = 16777114;

    const int ERR_IDENTITY = 1;
    const int ERR_TIMEOUT = 2;
    const int ERR_EXECUTE = 3;

    int uid() = 1;
    ShizukuShellReply exec(String command, long timeoutMs) = 2;
}