package com.usageguard.core.probe

import org.json.JSONObject

enum class Restriction(val op: String? = null, val permission: String? = null) {
    NETWORK,
    BACKGROUND("RUN_ANY_IN_BACKGROUND"),
    WAKE("WAKE_LOCK", "android.permission.WAKE_LOCK"),
    NOTIFICATION("POST_NOTIFICATION", "android.permission.POST_NOTIFICATIONS"),
    OVERLAY("SYSTEM_ALERT_WINDOW", "android.permission.SYSTEM_ALERT_WINDOW"),
    STANDBY
}

enum class RestrictionState { AVAILABLE, RESTRICTED, LOCKED, UNKNOWN, UNSUPPORTED }

/** Records which restrictions were changed as one batch; undo still requires ledger ownership. */
internal class RestrictionReceipt(private val saved: JSONObject, identity: String) {
    private val key = "limits:$identity"

    val id: String
        get() = saved.optJSONObject(key)?.optString("id").orEmpty()

    fun contains(item: Restriction): Boolean =
        id.isNotEmpty() && saved.optJSONObject(key)?.optBoolean(item.name) == true

    fun forget(item: Restriction) {
        val receipt = saved.optJSONObject(key) ?: return
        receipt.remove(item.name)
        if (receipt.length() <= 1) saved.remove(key)
    }

    fun record(item: Restriction, batch: String) {
        require(batch.isNotBlank())
        if (id != batch) saved.put(key, JSONObject().put("id", batch))
        saved.getJSONObject(key).put(item.name, true)
    }
}

internal data class RestrictionReading(val state: RestrictionState, val owned: Boolean = false) {
    fun canChange(undo: Boolean, item: Restriction, receipt: RestrictionReceipt, batch: String): Boolean {
        if (!undo) return state == RestrictionState.AVAILABLE
        return state == RestrictionState.RESTRICTED &&
            owned &&
            receipt.id == batch &&
            receipt.contains(item)
    }
}

internal fun standbyReading(bucket: Int?, owned: Boolean): RestrictionReading = when (bucket) {
    null -> RestrictionReading(RestrictionState.UNKNOWN)
    45 -> RestrictionReading(RestrictionState.RESTRICTED, owned)
    10, 20, 30, 40 -> RestrictionReading(RestrictionState.AVAILABLE)
    else -> RestrictionReading(RestrictionState.LOCKED)
}

internal fun operationReading(
    item: Restriction,
    op: AppAccess.OpState?,
    requested: Boolean,
    original: String
): RestrictionReading {
    if (op?.denied == true) {
        return RestrictionReading(RestrictionState.RESTRICTED, op.editLock(original) == null)
    }
    if (!requested) return RestrictionReading(RestrictionState.UNSUPPORTED)
    if (op == null) return RestrictionReading(RestrictionState.UNKNOWN)

    val explicitUidMode = op.uid != null && op.uid != "default"
    val unsafeMode = op.mode !in setOf("allow", "default")
    val overlayNotAllowed = item == Restriction.OVERLAY && op.mode != "allow"
    if (explicitUidMode || unsafeMode || overlayNotAllowed) {
        return RestrictionReading(RestrictionState.LOCKED)
    }
    return RestrictionReading(RestrictionState.AVAILABLE)
}