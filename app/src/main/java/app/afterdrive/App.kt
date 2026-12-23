package app.afterdrive

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import org.osmdroid.config.Configuration

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Db.init(this)
        app.afterdrive.data.DebugRecorder.resumeIfRecording(this)
        app.afterdrive.sync.WebSync.init(this)
        if (app.afterdrive.sync.WebSync.configured) app.afterdrive.sync.SyncJob.schedule(this)
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = filesDir
            osmdroidTileCache = java.io.File(cacheDir, "tiles")
        }
        // After an update, re-run trip statistics with the new rules (once per version).
        val ver = packageManager.getPackageInfo(packageName, 0).let { @Suppress("DEPRECATION") it.versionCode }
        if (Prefs.recalcVersion != ver) Thread {
            try {
                app.afterdrive.service.TripRecorder.splitOldFillUps()
                Db.trips().filter { !it.open }.forEach { app.afterdrive.service.TripRecorder.recalculate(it.id) }
                Prefs.recalcVersion = ver
            } catch (_: Exception) {}
        }.start()
        if (android.os.Build.VERSION.SDK_INT < 26) return // no notification channels before Android 8
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Background logging", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Alerts (refuel, overheating)", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    companion object {
        const val CH_SERVICE = "service"
        const val CH_ALERTS = "alerts"
    }
}
