package com.usageguard.core.probe

internal data class Grant(val name: String, val allowed: Boolean?, val editable: Boolean, val role: Boolean = false)

/** Computes whether a permission can be toggled through shell while respecting fixed and role grants. */
internal fun permissionGrant(
    name: String,
    dump: PackageDump.Permissions,
    granted: Boolean?,
    runtimeApp: Boolean,
    dangerous: Boolean,
    locked: Boolean,
    expert: Boolean
): Grant {
    val runtimeEntry = dump.runtime[name]
    val entry = runtimeEntry ?: dump.installed[name]
    val flags = entry?.flags.orEmpty()
    val roleManaged = "GRANTED_BY_ROLE" in flags
    val allowed = entry?.allowed ?: granted
    val runtimePermission = runtimeEntry != null ||
        (entry == null && granted == false && name in dump.requested)
    val editable = !locked &&
        runtimeApp &&
        dangerous &&
        runtimePermission &&
        "SYSTEM_FIXED" !in flags &&
        "POLICY_FIXED" !in flags &&
        (!roleManaged || expert)
    return Grant(name, allowed, editable, roleManaged)
}

/** Foreground permissions go first when granting; background permissions go first when revoking. */
fun orderPermissions(names: Iterable<String>, allow: Boolean): List<String> = names.sortedBy { permission ->
    val rank = when (permission) {
        "android.permission.ACCESS_COARSE_LOCATION" -> -1
        "android.permission.ACCESS_BACKGROUND_LOCATION",
        "android.permission.BODY_SENSORS_BACKGROUND" -> 1
        else -> 0
    }
    if (allow) rank else -rank
}

/** Compares the UI's requested permission selection with the current installation state. */
internal class PermissionChanges(rows: List<Grant>, action: String, names: String, owned: Set<String>) {
    val allow: Boolean = action == "allow" || action == "restoreAll"
    private val requested: Set<String> = names.split(',').filter { it.isNotEmpty() }.toSet()

    private val selected: List<Grant> = rows.filter { grant ->
        if (grant.name !in requested || !grant.editable || grant.allowed == null) return@filter false
        when (action) {
            "restoreAll" -> grant.name in owned
            "allow", "deny", "denyAll" -> true
            else -> false
        }
    }

    val writes: List<String> = orderPermissions(
        selected.filter { it.allowed != allow }.map { it.name },
        allow
    )

    fun failed(after: List<Grant>): List<String> {
        val targets = selected.map { it.name }
        val targetSet = targets.toSet()
        val correct = after.filter { it.allowed == allow }.mapTo(HashSet()) { it.name }
        return (requested - targetSet).toList() + targets.filter { it !in correct }
    }
}