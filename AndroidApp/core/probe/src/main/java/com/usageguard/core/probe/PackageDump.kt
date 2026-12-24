package com.usageguard.core.probe

import android.content.pm.PackageManager
import java.text.SimpleDateFormat
import java.util.Locale

/** Package metadata collected from a full `dumpsys package` snapshot for one Android user. */
internal class PackageDump(
    val firstInstall: Map<String, Long>,
    val userStates: Map<String, UserState>,
    val packages: Map<String, Entry>
) {
    data class Entry(
        var appId: Int? = null,
        var flags: Set<String>? = null,
        var sharedUser: String? = null,
        var codePath: String? = null
    ) {
        val system: Boolean? get() = flags?.let { "SYSTEM" in it || "UPDATED_SYSTEM_APP" in it }
        val hasCode: Boolean? get() = flags?.contains("HAS_CODE")
        val persistent: Boolean? get() = flags?.contains("PERSISTENT")
    }

    data class UserState(
        val installed: Boolean,
        val enabled: Int?,
        val suspended: Boolean?,
        val suspendedByShell: Boolean = false
    ) {
        val disabledByUser: Boolean get() = installed && enabled == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
    }

    data class PermissionGrant(val allowed: Boolean, val flags: Set<String>)

    data class Permissions(
        val requested: List<String>,
        val installed: Map<String, PermissionGrant>,
        val runtime: Map<String, PermissionGrant>
    )

    companion object {
        private val userLine = Regex("User (\\d+): .*\\binstalled=(true|false)\\b.*")
        private val enabledField = Regex("\\benabled=(\\d+)\\b")
        private val suspendedField = Regex("\\bsuspended=(true|false)\\b")
        private const val PROCESS_HEADER = "ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)"
        private const val PER_USER_RANGE = 100_000
        private val processLine = Regex("^\\*[A-Z]+\\* UID (\\d+) ProcessRecord\\{\\S+ (\\d+):")
        private val permissionToken = Regex("""[A-Za-z0-9_.]+""")
        private val grantEntry = Regex("""([A-Za-z0-9_.]+): granted=(true|false)(?:, flags=\[(.*)])?""")

        /** Reads the selected package's declared permissions and the grants in effect for its Android user. */
        fun permissions(dump: String, pkg: String, appId: Int, user: Int): Permissions? {
            val lines = dump.lines()
            val packageBlock = lines.block { it == "Packages:" }
                ?.block { it.startsWith("Package [$pkg] (") } ?: return null
            val userBlock = packageBlock.block {
                val fields = userLine.matchEntire(it)?.groupValues ?: return@block false
                fields[1].toIntOrNull() == user && fields[2] == "true"
            } ?: return null

            // Android may report runtime grants for a shared UID under the shared user block instead.
            val sharedBlocks = lines.block { it == "Shared users:" }.orEmpty()
            val sharedOwner = sharedBlocks.map(String::trim).filter { it.startsWith("SharedUser [") }
                .mapNotNull { title -> sharedBlocks.block { it == title } }
                .singleOrNull { block ->
                    block.any {
                        val entry = it.trim()
                        entry == "appId=$appId" || entry == "userId=$appId"
                    }
                }
            val grantsBlock = if (sharedOwner == null) userBlock
            else sharedOwner.block { it == "User $user:" }.orEmpty()
            val requested = packageBlock.block { it == "requested permissions:" }.orEmpty()
                .map(String::trim).filter(permissionToken::matches).distinct()
            return Permissions(
                requested = requested,
                installed = grants(packageBlock.block { it == "install permissions:" }.orEmpty()),
                runtime = grants(grantsBlock.block { it == "runtime permissions:" }.orEmpty())
            )
        }

        private fun grants(lines: List<String>): Map<String, PermissionGrant> {
            val result = LinkedHashMap<String, PermissionGrant>()
            for (raw in lines) {
                val parts = grantEntry.matchEntire(raw.trim())?.destructured ?: continue
                val (permission, allowed, flags) = parts
                result[permission] = PermissionGrant(
                    allowed == "true",
                    flags.split('|').map(String::trim).filter(String::isNotEmpty).toSet()
                )
            }
            return result
        }

        private fun List<String>.block(matches: (String) -> Boolean): List<String>? {
            val first = indexOfFirst { matches(it.trim()) }
            if (first < 0) return null
            val baseIndent = this[first].indexOfFirst { !it.isWhitespace() }
            val result = ArrayList<String>()
            for (index in first + 1 until size) {
                val line = this[index]
                if (line.isNotBlank() && line.indexOfFirst { !it.isWhitespace() } <= baseIndent) break
                result += line
            }
            return result
        }

        /**
         * Collects runtime grants for [user] that only the system or a policy can revoke:
         * fixed grants and role-granted permissions. Shared-UID entries are handled separately.
         */
        fun lockedGrants(dump: String, user: Int): Pair<Map<String, Set<String>>, Map<String, Set<String>>> {
            val fixed = HashMap<String, MutableSet<String>>()
            val role = HashMap<String, MutableSet<String>>()
            var inPackages = false
            var pkg: String? = null
            var matchingUserIndent = -1
            for (raw in dump.lineSequence()) {
                val text = raw.trim()
                if (text.isEmpty()) continue
                val indent = raw.indexOfFirst { !it.isWhitespace() }
                if (indent == 0) {
                    inPackages = text == "Packages:"
                    pkg = null
                    matchingUserIndent = -1
                    continue
                }
                if (!inPackages) continue
                if (text.startsWith("Package [")) {
                    pkg = text.substringAfter('[').substringBefore(']')
                    matchingUserIndent = -1
                    continue
                }
                val name = pkg ?: continue
                val userFields = userLine.matchEntire(text)?.groupValues
                if (userFields != null) {
                    matchingUserIndent = if (userFields[1].toIntOrNull() == user && userFields[2] == "true") indent else -1
                    continue
                }
                if (matchingUserIndent < 0) continue
                if (indent <= matchingUserIndent) {
                    matchingUserIndent = -1
                    continue
                }
                val (permission, allowed, flags) = grantEntry.matchEntire(text)?.destructured ?: continue
                if (allowed != "true") continue
                val tokens = flags.split('|').map(String::trim).toSet()
                when {
                    "SYSTEM_FIXED" in tokens || "POLICY_FIXED" in tokens ->
                        fixed.getOrPut(name) { mutableSetOf() }.add(permission)
                    "GRANTED_BY_ROLE" in tokens ->
                        role.getOrPut(name) { mutableSetOf() }.add(permission)
                }
            }
            return fixed to role
        }

        /** Activity Manager filters this dump by package membership, including custom process names. */
        fun processRunning(dump: String, user: Int): Boolean? {
            val remaining = dump.lineSequence().dropWhile { it.trim() != PROCESS_HEADER }.iterator()
            if (!remaining.hasNext()) return null
            remaining.next()
            var malformed = false
            while (remaining.hasNext()) {
                val entry = remaining.next().trimStart()
                if (!entry.startsWith('*') || "ProcessRecord{" !in entry) continue
                val fields = processLine.find(entry)?.groupValues
                val uid = fields?.getOrNull(1)?.toIntOrNull()
                val pid = fields?.getOrNull(2)?.toIntOrNull()
                when {
                    uid == null || pid == null -> malformed = true
                    uid / PER_USER_RANGE == user && pid > 0 -> return true
                }
            }
            return if (malformed) null else false
        }

        /** Parses package records while ignoring duplicate copies that belong to other users. */
        fun parse(dump: String, user: Int): PackageDump {
            val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val installTimes = HashMap<String, Long>()
            val states = HashMap<String, UserState>()
            val entries = LinkedHashMap<String, Entry>()
            var inPackages = false
            var currentPkg: String? = null
            var currentUserSelected = false
            var currentUserIndent = Int.MAX_VALUE

            for (raw in dump.lineSequence()) {
                val text = raw.trim()
                if (text.isEmpty()) continue
                if (!raw.first().isWhitespace()) {
                    inPackages = text == "Packages:"
                    currentPkg = null
                    currentUserSelected = false
                    continue
                }
                if (!inPackages) continue

                if (text.startsWith("Package [")) {
                    val name = text.substringAfter('[').substringBefore(']')
                    entries.getOrPut(name) { Entry() }
                    currentPkg = name
                    currentUserSelected = false
                    currentUserIndent = Int.MAX_VALUE
                    continue
                }

                val name = currentPkg ?: continue
                val entry = entries.getValue(name)
                val userFields = if (text.startsWith("User ")) userLine.matchEntire(text) else null

                if (userFields != null) {
                    currentUserIndent = raw.indexOfFirst { !it.isWhitespace() }
                    currentUserSelected = userFields.groupValues[1].toIntOrNull() == user
                    if (!currentUserSelected) continue
                    states[name] = UserState(
                        installed = userFields.groupValues[2] == "true",
                        enabled = enabledField.find(text)?.groupValues?.get(1)?.toIntOrNull(),
                        suspended = suspendedField.find(text)?.groupValues?.get(1)?.toBooleanStrictOrNull()
                    )
                    continue
                }

                when {
                    text.startsWith("appId=") || text.startsWith("userId=") ->
                        entry.appId = text.substringAfter('=').toIntOrNull()
                    text.startsWith("pkgFlags=[") && text.endsWith(']') ->
                        entry.flags = text.substringAfter('[').substringBeforeLast(']')
                            .split(' ').filter(String::isNotBlank).toSet()
                    text.startsWith("sharedUser=SharedUserSetting{") ->
                        entry.sharedUser = text.substringAfter(' ', "").substringBefore('/')
                            .takeIf(String::isNotBlank)
                    text.startsWith("codePath=") ->
                        entry.codePath = text.substringAfter('=').takeIf(String::isNotBlank)
                    text.startsWith("firstInstallTime=") -> {
                        val nested = raw.indexOfFirst { !it.isWhitespace() } > currentUserIndent
                        if (nested && !currentUserSelected) continue
                        val millis = runCatching { timeFormat.parse(text.substringAfter('='))?.time }.getOrNull()
                            ?: continue
                        if (nested) installTimes[name] = millis else installTimes.putIfAbsent(name, millis)
                    }
                    currentUserSelected && text.startsWith("suspendingPackage=") -> {
                        // The value may be <0>com.android.shell rather than a bare package name.
                        val who = text.substringAfter('=').substringBefore(' ').substringAfter('>')
                        if (who == "com.android.shell") {
                            val state = states[name]
                            if (state?.suspended == true) states[name] = state.copy(suspendedByShell = true)
                        }
                    }
                }
            }
            return PackageDump(installTimes, states, entries)
        }
    }
}