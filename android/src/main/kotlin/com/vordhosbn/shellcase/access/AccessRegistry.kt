package com.vordhosbn.shellcase.access

import com.vordhosbn.shellcase.navigation.Destination
import org.json.JSONObject

internal enum class AccessMode(val label: String, val active: Boolean = false) {
    OFF("Sharing off"), STARTING("Starting…"), PREVIEW("Local preview"),
    ENABLED("Access on", true), VISIBLE("While open", true), BACKGROUND("On demand", true),
    PERSISTENT("Allowed · Android settings")
}

internal enum class Permission {
    NOT_REQUIRED, GRANTED, REQUIRED, PER_DEVICE;

    companion object {
        fun from(granted: Boolean) = if (granted) GRANTED else REQUIRED
    }
}

internal data class AccessDetails(
    val available: Boolean = true,
    val permission: Permission = Permission.NOT_REQUIRED,
    val scope: String? = null,
    val description: String? = null,
    val confirmation: Boolean = false,
    val rawUsbIssued: Boolean = false
)

internal data class AccessEntry(
    val screen: Destination, val mode: AccessMode, val details: AccessDetails,
    val inUse: Boolean = false, val limit: String? = null
) {
    val state get() = when {
        !active -> mode.name.lowercase()
        inUse -> "in_use"
        else -> "ready"
    }
    val statusText get() = if (!active) description else listOfNotNull(
        if (inUse) "In use" else "Ready", description,
        when (limit) { "once" -> "Once"; "timed" -> "15 min"; else -> null }
    ).joinToString(" · ")
    val active get() = mode.active
    val needsAttention get() = !details.available || details.permission == Permission.REQUIRED ||
        details.confirmation || details.rawUsbIssued
    val description get() = when {
        details.confirmation -> "Confirmation needed"
        !details.available -> "Unavailable"
        mode == AccessMode.STARTING || mode == AccessMode.PREVIEW -> mode.label
        details.description != null -> details.description
        details.permission == Permission.REQUIRED -> "Permission needed"
        else -> mode.label
    }

    fun json() = JSONObject().apply {
        put("available", details.available)
        put("permission", details.permission.name.lowercase())
        put("mode", mode.name.lowercase())
        put("active", active)
        put("state", state)
        put("limit", limit)
        put("scope", details.scope)
        put("confirmation_pending", details.confirmation)
        if (screen == Destination.USB) put("raw_handle_issued", details.rawUsbIssued)
    }
}

internal data class AccessCounts(val total: Int, val inUse: Int) {
    val ready get() = total - inUse
    val summary get() = when {
        total == 0 -> "Sharing off"
        ready == 0 -> "$inUse in use"
        inUse == 0 -> "$ready ready"
        else -> "$ready ready · $inUse in use"
    }
}

internal data class AccessSnapshot(val entries: List<AccessEntry>) {
    val active = entries.filter { it.active }
    val counts = AccessCounts(active.size, active.count { it.inUse })
    fun json() = JSONObject().put("active_count", active.size)
        .put("in_use_count", counts.inUse).put("ready_count", counts.ready)
        .put("features", JSONObject().apply { entries.forEach { put(it.screen.key, it.json()) } })
}

/** Only the local UI receives stop actions. No activation callbacks or device data cross this boundary. */
internal class AccessControl(
    val screen: Destination,
    val mode: () -> AccessMode,
    val details: () -> AccessDetails,
    val stop: (() -> Unit)? = null
)

internal class AccessRegistry(
    private val controls: List<AccessControl>,
    private val inUse: (Destination) -> Boolean = { false },
    private val limit: (Destination) -> String? = { null }
) {
    init { require(controls.map { it.screen }.distinct().size == controls.size) }

    // Other tabs only need in-memory grants. Avoid polling devices and Android permissions there.
    fun mode(target: Destination) = controls.first { it.screen == target }.mode()
    fun counts(): AccessCounts {
        val active = controls.filter { it.stop != null && it.mode().active }
        return AccessCounts(active.size, active.count { inUse(it.screen) })
    }

    fun snapshot() = AccessSnapshot(controls.map { control ->
        val details = try { control.details() } catch (_: RuntimeException) { AccessDetails(available = false) }
        val mode = control.mode()
        AccessEntry(control.screen, mode, details, mode.active && inUse(control.screen), limit(control.screen))
    })

    fun status(request: List<String>): String {
        if (request != listOf("status")) return "ERR Only status is supported."
        return "OK\n" + snapshot().json()
    }

    // Recheck ownership at tap time. Cancel pending starts too, so no delayed grant survives Stop all.
    fun stop(screen: Destination? = null): List<Destination> {
        val failures = mutableListOf<Destination>()
        for (control in controls) {
            val stop = control.stop ?: continue
            if (screen != null && control.screen != screen) continue
            val mode = control.mode()
            if (!mode.active && mode != AccessMode.STARTING) continue
            try { stop() } catch (_: RuntimeException) { failures.add(control.screen) }
        }
        return failures
    }
}
