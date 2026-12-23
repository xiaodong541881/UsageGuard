package com.usageguard.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 系统 DownloadManager 下载完成广播：前台交给应用内安装流程，后台/已退出发普通通知。 */
class UpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (id <= 0L) return
        runCatching { UpdateManager.onDownloadCompleteBroadcast(context.applicationContext, id) }
    }
}