package app.afterdrive.service

import android.content.Context
import app.afterdrive.data.DebugLog
import app.afterdrive.obd.Elm327
import app.afterdrive.obd.Uds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Door and boot "open while moving" chimes.
 *
 * Cars don't report doors through standard OBD, so [DoorFinder] searches the car's other modules
 * for a reading that changes when a door or the boot opens. Once found, it is saved here and polled
 * every few seconds while driving.
 */
object DoorConfig {
    data class Bit(val req: Int, val did: Int, val byte: Int, val mask: Int, val openWhenSet: Boolean)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("afterdrive_doors", Context.MODE_PRIVATE)

    fun load(ctx: Context, name: String): Bit? {
        val s = sp(ctx).getString(name, null) ?: return null
        val p = s.split(",").mapNotNull { it.toIntOrNull() }
        return if (p.size == 5) Bit(p[0], p[1], p[2], p[3], p[4] == 1) else null
    }

    fun save(ctx: Context, name: String, b: Bit?) {
        sp(ctx).edit().apply {
            if (b == null) remove(name) else putString(name, listOf(b.req, b.did, b.byte, b.mask, if (b.openWhenSet) 1 else 0).joinToString(","))
        }.apply()
    }

    var enabled: Boolean = true
}

/** Reads the saved door/boot bits during a drive. */
class DoorMonitor(private val ctx: Context) {
    private val door = DoorConfig.load(ctx, "door")
    private val boot = DoorConfig.load(ctx, "boot")
    val configured get() = door != null || boot != null
    var doorOpen = false; private set
    var bootOpen = false; private set

    fun poll(elm: Elm327) {
        try {
            doorOpen = door?.let { isOpen(elm, it) } ?: false
            bootOpen = boot?.let { isOpen(elm, it) } ?: false
        } finally { Uds.restore(elm) }
    }

    private fun isOpen(elm: Elm327, b: DoorConfig.Bit): Boolean {
        Uds.target(elm, b.req)
        val d = Uds.read(elm, b.did) ?: return false
        val set = (d.getOrNull(b.byte) ?: return false) and b.mask != 0
        return set == b.openWhenSet
    }
}

/**
 * Guided search, run from Developer tools with the ignition on and the car parked:
 *  1. everything shut  -> finds modules and the readings they offer, and stores their values
 *  2. driver door open -> re-reads them
 *  3. door shut, boot open -> re-reads them
 * A bit that flips only in step 2 is the door; only in step 3, the boot. All raw data goes to the log file.
 */
object DoorFinder {
    data class State(val step: Int = 0, val busy: Boolean = false, val progress: String = "", val result: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** module request id -> (did -> bytes) for each completed step */
    private val snaps = ArrayList<Map<Int, Map<Int, IntArray>>>()
    private var modules: List<Int> = emptyList()
    private var dids: Map<Int, List<Int>> = emptyMap()

    // Body-type modules first: 09 central electrics (0x70E), 17 instruments (0x714), 19 gateway (0x710), 46 comfort (0x70C?).
    private val PREFERRED = listOf(0x70E, 0x714, 0x710, 0x70C, 0x74F)
    private val SCAN_RANGES = listOf(0x0100..0x0FFF, 0x2200..0x22FF)

    /** Bits that changed between two back-to-back readings with nothing touched (counters, timers): ignored. */
    private val unstable = HashSet<String>()

    fun reset() { snaps.clear(); unstable.clear(); modules = emptyList(); dids = emptyMap(); _state.value = State() }

    private fun read(elm: Elm327, step: Int): Map<Int, Map<Int, IntArray>> {
        val snap = HashMap<Int, Map<Int, IntArray>>()
        for (m in modules) {
            Uds.target(elm, m)
            val vals = HashMap<Int, IntArray>()
            val list = dids[m] ?: emptyList()
            list.forEachIndexed { i, did ->
                if (i % 20 == 0) progress("Step $step: reading %03X  %d/%d".format(m, i, list.size))
                Uds.read(elm, did)?.let { vals[did] = it }
            }
            snap[m] = vals
            log("step $step module %03X: ".format(m) + vals.entries.sortedBy { it.key }
                .joinToString(" ") { "%04X=%s".format(it.key, it.value.joinToString("") { b -> "%02X".format(b) }) })
        }
        return snap
    }

    private fun progress(s: String) { _state.value = _state.value.copy(progress = s); }

    private val logLines = ArrayList<String>()
    private fun log(s: String) { logLines += s; app.afterdrive.data.DebugRecorder.log("DOORS", s) }

    /** Runs the next step. Blocks for up to several minutes on step 1. */
    fun runStep(ctx: Context, elm: Elm327) {
        val step = snaps.size + 1
        _state.value = State(step - 1, busy = true, progress = "Starting…")
        try {
            if (step == 1) discover(elm)
            if (modules.isEmpty()) {
                finish(ctx, "No other modules answered through the adapter. On this car the doors probably can't be read this way.")
                return
            }
            val snap = read(elm, step)
            if (step == 1) {
                // A second look with nothing touched shows which bits move on their own.
                val again = read(elm, step)
                for ((m, vals) in snap) for ((did, v) in vals) {
                    val w = again[m]?.get(did) ?: continue
                    for (byte in v.indices) for (bit in 0 until 8) {
                        if (byte >= w.size || (v[byte] xor w[byte]) and (1 shl bit) != 0) unstable += "$m/$did/$byte/$bit"
                    }
                }
            }
            snaps += snap
            if (snaps.size < 3) {
                _state.value = State(snaps.size, busy = false, progress = "")
                return
            }
            analyse(ctx)
        } catch (e: Exception) {
            log("error: ${e.message}")
            _state.value = State(snaps.size, busy = false, progress = "", result = "Stopped: ${e.message}. Is the ignition on?")
        } finally {
            Uds.restore(elm)
        }
    }

    private fun discover(elm: Elm327) {
        val found = ArrayList<Int>()
        val order = PREFERRED + (0x700..0x77F).filter { it !in PREFERRED && it != 0x7E0 }
        order.forEachIndexed { i, req ->
            if (i % 8 == 0) progress("Looking for modules… %d/%d".format(i, order.size))
            if (Uds.present(elm, req)) { found += req; log("module answers at %03X".format(req)) }
        }
        // Only body-type modules are worth the long scan; keep at most two.
        modules = (PREFERRED.filter { it in found } + found.filter { it !in PREFERRED }).take(2)
        val map = HashMap<Int, List<Int>>()
        for (m in modules) {
            Uds.target(elm, m)
            val have = ArrayList<Int>()
            val all = SCAN_RANGES.flatMap { it.toList() }
            all.forEachIndexed { i, did ->
                if (i % 40 == 0) progress("Scanning module %03X: %d/%d (%d readings found)".format(m, i, all.size, have.size))
                if (Uds.read(elm, did, 300) != null) have += did
            }
            map[m] = have
            log("module %03X offers %d readings".format(m, have.size))
        }
        dids = map
    }

    private fun analyse(ctx: Context) {
        val (a, b, c) = Triple(snaps[0], snaps[1], snaps[2])
        val doorBits = ArrayList<DoorConfig.Bit>(); val bootBits = ArrayList<DoorConfig.Bit>()
        for ((m, base) in a) for ((did, v0) in base) {
            val v1 = b[m]?.get(did) ?: continue; val v2 = c[m]?.get(did) ?: continue
            for (byte in v0.indices) {
                if (byte >= v1.size || byte >= v2.size) continue
                for (bit in 0 until 8) {
                    if ("$m/$did/$byte/$bit" in unstable) continue
                    val mask = 1 shl bit
                    val s0 = v0[byte] and mask != 0; val s1 = v1[byte] and mask != 0; val s2 = v2[byte] and mask != 0
                    if (s1 != s0 && s2 == s0) doorBits += DoorConfig.Bit(m, did, byte, mask, s1)
                    if (s2 != s0 && s1 == s0) bootBits += DoorConfig.Bit(m, did, byte, mask, s2)
                }
            }
        }
        log("door candidates: " + doorBits.joinToString { "%03X/%04X b%d m%02X".format(it.req, it.did, it.byte, it.mask) })
        log("boot candidates: " + bootBits.joinToString { "%03X/%04X b%d m%02X".format(it.req, it.did, it.byte, it.mask) })
        val door = doorBits.firstOrNull(); val boot = bootBits.firstOrNull()
        DoorConfig.save(ctx, "door", door); DoorConfig.save(ctx, "boot", boot)
        finish(ctx, when {
            door != null && boot != null -> "Found both the door and the boot. The chimes are now on."
            door != null -> "Found the door, but not the boot. The door chime is now on."
            boot != null -> "Found the boot, but not the door. The boot chime is now on."
            else -> "Nothing changed when the door or boot opened. These modules don't share door status through the adapter."
        })
    }

    private fun finish(ctx: Context, msg: String) {
        log("result: $msg")
        DebugLog.add("Door finder: $msg")
        // Keep a copy of the raw findings next to the other debug files.
        try {
            val dir = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "debug").apply { mkdirs() }
            java.io.File(dir, "door-finder-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.UK)
                .format(java.util.Date()) + ".txt").writeText(logLines.joinToString("\n"))
        } catch (_: Exception) {}
        _state.value = State(snaps.size, busy = false, progress = "", result = msg)
    }
}
