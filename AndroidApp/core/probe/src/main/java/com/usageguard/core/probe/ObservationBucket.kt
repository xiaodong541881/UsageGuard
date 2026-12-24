package com.usageguard.core.probe

import org.json.JSONObject

internal data class ObservationState(val process: String, val screen: Boolean)

/** Folds repeated observations of one action while its process and screen state remain unchanged. */
internal class ObservationBucket(
    private val event: JSONObject,
    val first: Long,
    private val state: ObservationState
) {
    private var latest = first
    private var occurrences = 1

    fun add(time: Long, observed: ObservationState, window: Long): Boolean {
        if (observed != state) return false
        val elapsed = time - first
        if (elapsed < 0 || elapsed >= window) return false
        if (time > latest) latest = time
        occurrences++
        return true
    }

    fun event(): JSONObject = event
        .put("t", first)
        .put("end", latest)
        .put("count", occurrences)
        .put("state", state.process)
        .put("screen", state.screen)
}