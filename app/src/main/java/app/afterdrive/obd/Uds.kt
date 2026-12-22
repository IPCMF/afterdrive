package app.afterdrive.obd

/**
 * Manufacturer-specific reads (UDS service 0x22, read-only) from VAG modules other than the engine.
 * VAG 11-bit CAN modules answer on the request ID + 0x6A (e.g. 0x70E -> 0x778).
 * Always call [restore] afterwards so normal engine polling (functional 0x7DF) keeps working.
 */
object Uds {
    fun respFor(req: Int) = req + 0x6A

    /** Points the adapter at one module. Headers on so we can check who answered. */
    fun target(elm: Elm327, req: Int, resp: Int = respFor(req)) {
        elm.raw("ATSH%03X".format(req))
        elm.raw("ATCRA%03X".format(resp))
        // Multi-frame answers need our flow-control frames sent to this module's request ID.
        try { elm.raw("ATFCSH%03X".format(req)); elm.raw("ATFCSD300000"); elm.raw("ATFCSM1") } catch (_: Exception) {}
    }

    /** Back to standard OBD: broadcast header, automatic receive address. */
    fun restore(elm: Elm327) {
        try { elm.raw("ATFCSM0"); elm.raw("ATSH7DF"); elm.raw("ATAR"); elm.raw("ATH0") } catch (_: Exception) {}
    }

    /** Reads one data identifier. Returns the data bytes (after 62 DID DID), or null if refused or silent. */
    fun read(elm: Elm327, did: Int, timeoutMs: Long = 600): IntArray? {
        val r = try { elm.raw("22%04X".format(did), timeoutMs) } catch (_: Exception) { return null }
        if (r.contains("NO DATA") || r.contains("ERROR") || r.contains("STOPPED")) return null
        val hex = r.lines().joinToString("") { line ->
            // Multi-frame answers come as "0: 62 ..", "1: ..": strip the frame index.
            line.substringAfter(':', line).filter { it.isLetterOrDigit() }
        }.uppercase()
        val tag = "62%04X".format(did)
        val i = hex.indexOf(tag)
        if (i < 0) return null
        val data = hex.substring(i + tag.length)
        return IntArray(data.length / 2) { data.substring(it * 2, it * 2 + 2).toInt(16) }
    }

    /** True if a module listens on [req]: it answers a read of its part number (or refuses it, which also proves it's there). */
    fun present(elm: Elm327, req: Int): Boolean {
        target(elm, req)
        val r = try { elm.raw("22F187", 400) } catch (_: Exception) { return false }
        val h = r.filter { it.isLetterOrDigit() }.uppercase()
        return h.contains("62F187") || h.contains("7F22")
    }
}
