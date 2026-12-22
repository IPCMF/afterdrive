package app.afterdrive.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts background logging after the phone reboots or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try { ObdService.start(context) } catch (_: Exception) {}
    }
}
