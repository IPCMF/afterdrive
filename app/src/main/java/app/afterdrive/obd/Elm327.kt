package app.afterdrive.obd

import android.os.SystemClock
import java.io.IOException

/** Talks the ELM327 text protocol on top of a transport. */
class Elm327(private val t: ObdTransport) {

    /** Set of supported mode-01 PIDs (e.g. 0x0C), filled by [readSupported]. */
    val supported = mutableSetOf<Int>()
    var isCan = true
        private set

    fun raw(cmd: String, timeoutMs: Long = 2500): String {
        t.write(cmd + "\r")
        val r = try { t.readUntilPrompt(timeoutMs) } catch (e: TimeoutIOException) {
            app.afterdrive.data.DebugRecorder.log("CMD", "$cmd => TIMEOUT partial=${e.partial.replace("\r", "|").replace("\n", "|")}")
            throw e
        }
        app.afterdrive.data.DebugRecorder.log("CMD", "$cmd => ${r.replace("\r", "|").replace("\n", "|")}")
        return r.replace("\u0000", "")
            .lines().map { it.trim() }
            .filter { it.isNotEmpty() && it != cmd && !it.startsWith("SEARCHING") && !it.startsWith("BUS INIT") }
            .joinToString("\n")
    }

    /** Resets and configures the adapter. Throws if the adapter doesn't answer. */
    fun init() {
        try { raw("ATZ", 3000) } catch (_: TimeoutIOException) { /* some clones never send '>' after reset */ }
        SystemClock.sleep(400)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATST64", "ATSP0")) raw(c)
    }

    /** True when the car's ECU answers (ignition on). */
    fun ecuAwake(): Boolean {
        val r = try { raw("0100", 8000) } catch (_: TimeoutIOException) { return false }
        return hexOnly(r).contains("4100")
    }

    fun readSupported() {
        supported.clear()
        var base = 0x00
        while (base <= 0x80) {
            val bytes = query(base) ?: break
            if (bytes.size < 4) break
            val mask = (bytes[0].toLong() shl 24) or (bytes[1].toLong() shl 16) or (bytes[2].toLong() shl 8) or bytes[3].toLong()
            for (i in 0 until 32) if (mask and (1L shl (31 - i)) != 0L) supported.add(base + i + 1)
            if (!supported.contains(base + 0x20)) break
            base += 0x20
        }
        val proto = try { raw("ATDPN") } catch (_: Exception) { "" }
        val p = proto.trim().removePrefix("A").take(1)
        isCan = p in listOf("6", "7", "8", "9", "A", "B", "C")
    }

    fun protocolName(): String = try { raw("ATDP") } catch (_: Exception) { "?" }

    /** Sends mode 01 PID and returns its data bytes, or null if no answer. */
    fun query(pid: Int): IntArray? {
        val pidHex = "%02X".format(pid)
        val r = raw("01$pidHex")
        if (r.contains("NO DATA") || r.contains("ERROR") || r.contains("UNABLE") || r.contains("STOPPED")) {
            if (r.contains("UNABLE") || r.contains("CAN ERROR")) throw IOException("ECU gone")
            return null
        }
        // Use the first ECU line that answers this PID.
        for (line in r.lines()) {
            val h = hexOnly(line)
            val i = h.indexOf("41$pidHex")
            if (i >= 0) {
                val data = h.substring(i + 4)
                return IntArray(data.length / 2) { data.substring(it * 2, it * 2 + 2).toInt(16) }
            }
        }
        return null
    }

    fun voltage(): Double? = try {
        raw("ATRV").replace("V", "").trim().toDoubleOrNull()
    } catch (_: Exception) { null }

    /** Reads stored fault codes (mode 03). */
    fun readDtcs(): List<String> {
        val r = raw("03", 5000)
        if (r.contains("NO DATA")) return emptyList()
        // Strip multi-frame prefixes like "0:" and the length line.
        val lines = r.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .filterNot { it.length <= 3 && !it.contains(":") }
            .map { if (it.length > 2 && it[1] == ':') it.substring(2) else it }
        var h = hexOnly(lines.joinToString(""))
        val i = h.indexOf("43"); if (i < 0) return emptyList()
        h = h.substring(i + 2)
        if (isCan && h.length >= 2) h = h.substring(2) // CAN puts a code count first
        val out = mutableListOf<String>()
        var k = 0
        while (k + 4 <= h.length) {
            val code = h.substring(k, k + 4); k += 4
            if (code == "0000") continue
            val first = code[0].digitToInt(16)
            val letter = "PCBU"[first shr 2]
            out += "$letter${first and 3}${code.substring(1)}"
        }
        return out.distinct()
    }

    fun clearDtcs(): Boolean = raw("04", 5000).contains("44")

    companion object {
        fun hexOnly(s: String) = s.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
    }
}

/** Decoded standard PIDs. */
object Pid {
    const val FUEL_STATUS = 0x03
    const val LOAD = 0x04
    const val COOLANT = 0x05
    const val MAP = 0x0B
    const val RPM = 0x0C
    const val SPEED = 0x0D
    const val IAT = 0x0F
    const val MAF = 0x10
    const val FUEL_LEVEL = 0x2F
    const val STFT = 0x06
    const val LTFT = 0x07
    const val THROTTLE = 0x11
    const val LAMBDA = 0x44
    const val FUEL_RATE = 0x5E

    fun decode(pid: Int, b: IntArray): Double? = try {
        when (pid) {
            RPM -> (b[0] * 256 + b[1]) / 4.0
            SPEED -> b[0].toDouble()
            MAP -> b[0].toDouble()
            IAT, COOLANT -> b[0] - 40.0
            MAF -> (b[0] * 256 + b[1]) / 100.0
            FUEL_LEVEL, LOAD -> b[0] * 100.0 / 255.0
            FUEL_STATUS -> b[0].toDouble()
            STFT, LTFT -> (b[0] - 128) * 100.0 / 128.0
            THROTTLE -> b[0] * 100.0 / 255.0
            LAMBDA -> (b[0] * 256 + b[1]) * 2.0 / 65536.0
            FUEL_RATE -> (b[0] * 256 + b[1]) / 20.0   // L/h
            else -> null
        }
    } catch (_: IndexOutOfBoundsException) { null }
}
