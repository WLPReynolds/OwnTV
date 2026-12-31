package tv.own.owntv.features.doorbell

import org.json.JSONObject

/**
 * Tells a press of one doorbell from everything else Home Assistant reports about it, from the messages
 * of `subscribe_entities` (`a` = the state now, `c` = a change).
 *
 * An `event.` doorbell holds the time of its last press; a `binary_sensor.` one goes from off to on. What
 * a new connection reports first is never a press, nor is a doorbell coming back from "unavailable" with
 * the time it had before.
 */
internal class DoorbellPressDetector(private val doorbellId: String) {
    private var state: String? = null
    /** The last value that was a real one, so a spell of "unavailable" is seen through. */
    private var lastReal: String? = null

    fun isPress(event: JSONObject): Boolean {
        event.optJSONObject("a")?.optJSONObject(doorbellId)?.let { now ->
            remember(now.optString("s"))
            return false
        }
        val changed = event.optJSONObject("c")?.optJSONObject(doorbellId)?.optJSONObject("+")
        val new = changed?.optString("s").orEmpty()
        if (new.isEmpty()) return false
        val old = state
        val oldReal = lastReal
        remember(new)
        if (new in NOT_REAL) return false
        return if (doorbellId.startsWith("binary_sensor.")) new == "on" && old == "off"
        // "unknown" is a doorbell never pressed since it was added.
        else new != oldReal && (oldReal != null || old == "unknown")
    }

    private fun remember(value: String) {
        state = value
        if (value !in NOT_REAL) lastReal = value
    }

    private companion object {
        val NOT_REAL = setOf("unavailable", "unknown", "")
    }
}

/** The doorbells among [entities]: Home Assistant's doorbell events first, then ring-mqtt style sensors. */
internal fun doorbellsIn(entities: List<HaEntity>): List<HaEntity> {
    val events = entities.filter { it.id.startsWith("event.") && it.deviceClass == "doorbell" }
    val sensors = entities.filter { e ->
        e.id.startsWith("binary_sensor.") &&
            e.id.substringAfter('.').split('_').let { "ding" in it || ("doorbell" in it && "motion" !in it) }
    }
    return events.sortedBy { it.name.lowercase() } + sensors.sortedBy { it.name.lowercase() }
}

/** The cameras among [entities]. Ring's "last recording" is left out: it shows the visitor before. */
internal fun camerasIn(entities: List<HaEntity>): List<HaEntity> =
    entities.filter { it.id.startsWith("camera.") && !it.id.endsWith("_last_recording") }.sortedBy { it.name.lowercase() }

/** The camera that belongs to [doorbell], going by how alike the two ids start; null when none does. */
internal fun cameraFor(doorbell: HaEntity, cameras: List<HaEntity>): HaEntity? {
    val stem = doorbell.id.substringAfter('.').removeSuffix("_ding")
    return cameras.filter { it.id.substringAfter('.').startsWith(stem) }.minByOrNull { it.id.length }
}
