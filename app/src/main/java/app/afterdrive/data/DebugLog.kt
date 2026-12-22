package app.afterdrive.data

import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Short rolling log shown in Settings → Debug, kept across restarts. */
object DebugLog {
    private const val MAX = 60
    val lines = MutableStateFlow<List<String>>(emptyList())
    private var loaded = false

    @Synchronized
    fun add(msg: String) {
        load()
        DebugRecorder.log("EVENT", msg)
        val stamp = SimpleDateFormat("dd/MM HH:mm:ss", Locale.UK).format(Date())
        val l = (listOf("$stamp  $msg") + lines.value).take(MAX)
        lines.value = l
        Prefs.debugLog = l.joinToString("\n")
    }

    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        lines.value = Prefs.debugLog.split("\n").filter { it.isNotBlank() }
    }

    fun clear() { lines.value = emptyList(); Prefs.debugLog = "" }
}
