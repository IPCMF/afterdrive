package app.afterdrive.service

import kotlinx.coroutines.flow.MutableStateFlow

enum class ConnStatus { NO_DEVICE, BT_OFF, SEARCHING, ADAPTER_ONLY, LIVE }

/** Snapshot of what the car is doing right now, shared between the service and the UI. */
data class Live(
    val status: ConnStatus = ConnStatus.SEARCHING,
    val message: String = "",
    val rpm: Double = 0.0,
    val speedKmh: Double = 0.0,
    val coolant: Double? = null,
    val instMpg: Double = 0.0,
    val coasting: Boolean = false,
    val fuelLevelSupported: Boolean? = null,
    val fuelPctRaw: Double? = null,
    val tripAvgMpg: Double = 0.0,
    val tripMiles: Double = 0.0,
    val tripStartMs: Long = 0L,
    val fuelPct: Double? = null,
    val voltage: Double? = null,
    val tripId: Long? = null,
)

object LiveBus {
    val state = MutableStateFlow(Live())
    fun update(f: (Live) -> Live) { state.value = f(state.value) }
}
