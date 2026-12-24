package com.usageguard.core.probe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.guard.ipc.probe.IProbeService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 应用侧探针客户端：接收 shell 身份探针发来的 PROBE_READY 广播，校验来源、协议、APK 版本和会话令牌后
 * 保存 binder，供监控同步与系统查询使用。
 */
class ProbeClient(private val context: Context) {
    private val localToken = Binder()
    private val _service = MutableStateFlow<IProbeService?>(null)
    val service: StateFlow<IProbeService?> = _service.asStateFlow()

    /** 每次安装生成的 256 位随机令牌，写入探针的私有配置用于校验 PROBE_READY 广播。 */
    val sessionToken: String by lazy { loadOrCreateToken() }

    private fun loadOrCreateToken(): String {
        val prefs = context.getSharedPreferences(TOKEN_PREFS, Context.MODE_PRIVATE)
        var token = prefs.getString(KEY_TOKEN, null)
        if (!isValidToken(token)) {
            val legacyPrefs = context.getSharedPreferences(LEGACY_TOKEN_PREFS, Context.MODE_PRIVATE)
            val legacy = legacyPrefs.getString(KEY_TOKEN, null)
            if (isValidToken(legacy)) {
                prefs.edit().putString(KEY_TOKEN, legacy).apply()
                legacyPrefs.edit().clear().apply()
                token = legacy
            }
        }
        if (!isValidToken(token)) {
            val fresh = ByteArray(TOKEN_BYTES).also { SecureRandom().nextBytes(it) }
            token = fresh.joinToString("") { "%02x".format(it) }
            prefs.edit().putString(KEY_TOKEN, token).apply()
        }
        return token!!
    }

    private fun isValidToken(value: String?): Boolean = value != null && value.length == TOKEN_HEX_LENGTH

    private val offerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val senderUid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) sentFromUid else -1
            val extras = intent.extras
            Log.w(
                TAG,
                "offer received senderUid=$senderUid src=${extras?.getString(ProbeProtocol.EXTRA_SOURCE)} " +
                    "up=${extras?.getLong(ProbeProtocol.EXTRA_UPDATED_AT, -1L)} " +
                    "appUp=${context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime} " +
                    "tokLen=${extras?.getString(ProbeProtocol.EXTRA_TOKEN)?.length} " +
                    "binder=${extras?.getBinder(ProbeProtocol.EXTRA_BINDER)?.isBinderAlive}"
            )
            val binder = acceptBinder(intent, senderUid)
            Log.w(TAG, "offer validated=${binder != null}")
            if (binder == null) return

            val current = _service.value?.asBinder()
            if (current === binder || current?.isBinderAlive == true) return
            val remote = IProbeService.Stub.asInterface(binder)
            runCatching {
                check(remote.protocolVersion() == ProbeProtocol.VERSION)
                remote.attach(localToken)
                binder.linkToDeath(
                    { if (_service.value?.asBinder() === binder) _service.value = null },
                    0
                )
            }.onSuccess {
                _service.value = remote
            }.onFailure {
                Log.w(TAG, "monitor binder rejected: ${it.javaClass.simpleName}")
            }
        }
    }

    /** 每个进程只注册一次广播接收器。 */
    fun register() {
        ContextCompat.registerReceiver(
            context,
            offerReceiver,
            IntentFilter(ProbeProtocol.ACTION_READY),
            ProbeProtocol.SENDER_PERMISSION,
            null,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    fun startCommand(config: String, stopWhenDeveloperOff: Boolean = true): String =
        ProbeLaunch.startCommand(context.applicationInfo.sourceDir, context.packageName, config, stopWhenDeveloperOff)

    private fun acceptBinder(intent: Intent, senderUid: Int): IBinder? {
        return try {
            if (intent.action != ProbeProtocol.ACTION_READY) {
                Log.w(TAG, "reject action=${intent.action}")
                return null
            }
            val extras = intent.extras ?: run {
                Log.w(TAG, "reject extras=null")
                return null
            }
            if (senderUid >= 0 && senderUid != ProbeProtocol.SHELL_UID) {
                Log.w(TAG, "reject senderUid=$senderUid")
                return null
            }
            val offeredUid = extras.getInt(ProbeProtocol.EXTRA_UID, -1)
            if (offeredUid != ProbeProtocol.SHELL_UID) {
                Log.w(TAG, "reject EXTRA_UID=$offeredUid")
                return null
            }
            val offeredProtocol = extras.getInt(ProbeProtocol.EXTRA_PROTOCOL, -1)
            if (offeredProtocol != ProbeProtocol.VERSION) {
                Log.w(TAG, "reject EXTRA_PROTOCOL=$offeredProtocol")
                return null
            }
            val source = extras.getString(ProbeProtocol.EXTRA_SOURCE)
            if (source != context.applicationInfo.sourceDir) {
                Log.w(TAG, "reject SOURCE=$source app=${context.applicationInfo.sourceDir}")
                return null
            }
            val installedInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val updatedAt = extras.getLong(ProbeProtocol.EXTRA_UPDATED_AT, -1L)
            if (updatedAt != installedInfo.lastUpdateTime) {
                Log.w(TAG, "reject UPDATED_AT=$updatedAt app=${installedInfo.lastUpdateTime}")
                return null
            }
            val offeredToken = extras.getString(ProbeProtocol.EXTRA_TOKEN).orEmpty()
            val expected = sessionToken
            val sameToken = offeredToken.length == expected.length &&
                MessageDigest.isEqual(offeredToken.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))
            if (!sameToken) {
                Log.w(
                    TAG,
                    "reject TOKEN offered=${offeredToken.take(8)}... len=${offeredToken.length} " +
                        "local=${expected.take(8)}... len=${expected.length}"
                )
                return null
            }
            extras.getBinder(ProbeProtocol.EXTRA_BINDER)?.takeIf { it.isBinderAlive }
        } catch (error: RuntimeException) {
            Log.w(TAG, "ignored invalid monitor offer: ${error.javaClass.simpleName}")
            null
        }
    }

    private companion object {
        const val TAG = "UsageGuardProbe"
        const val TOKEN_PREFS = "usageguard_probe_auth"
        const val LEGACY_TOKEN_PREFS = "jiumi_probe_auth"
        const val KEY_TOKEN = "session_token"
        const val TOKEN_BYTES = 32
        const val TOKEN_HEX_LENGTH = TOKEN_BYTES * 2
    }
}