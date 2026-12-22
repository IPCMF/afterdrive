package app.afterdrive.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import app.afterdrive.data.Db
import app.afterdrive.data.Prefs
import app.afterdrive.data.Refuel
import app.afterdrive.service.ObdService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ObdService.start(this) // restart so the service picks up newly granted permissions
    }
    private val refuelCheck = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Permissions are only asked for once the first-run page has explained what they're for.
        val begin = { askPermissions(); ObdService.start(this) }
        if (Prefs.setupDone) begin()
        setContent {
            AfterdriveTheme {
                var ready by remember { mutableStateOf(Prefs.setupDone) }
                if (ready) Root(refuelCheck.intValue) { refuelCheck.intValue++ }
                else SetupScreen { ready = true; begin() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REFUEL, false)) refuelCheck.intValue++
    }

    override fun onResume() {
        super.onResume()
        refuelCheck.intValue++
    }

    private fun askPermissions() {
        val want = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) { want += Manifest.permission.BLUETOOTH_CONNECT; want += Manifest.permission.BLUETOOTH_SCAN }
        if (Build.VERSION.SDK_INT >= 33) want += Manifest.permission.POST_NOTIFICATIONS
        val missing = want.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permLauncher.launch(missing.toTypedArray())
    }

    companion object {
        const val EXTRA_REFUEL = "refuel"
    }
}

@Composable
private fun Root(refuelCheck: Int, requestRefuelCheck: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(1) }
    var detail by rememberSaveable { mutableStateOf<Long?>(null) }
    var dayView by rememberSaveable { mutableStateOf<Long?>(null) }
    val ver by Db.version.collectAsState()
    var pending by remember { mutableStateOf<Refuel?>(null) }
    LaunchedEffect(refuelCheck, ver) { pending = withContext(Dispatchers.IO) { Db.pendingRefuel() } }

    BackHandler(enabled = detail != null || dayView != null) { if (detail != null) detail = null else dayView = null }

    Scaffold(
        containerColor = C.bg,
        bottomBar = {
            if (detail == null && dayView == null) NavigationBar(containerColor = C.surface) {
                val colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = C.chipText, selectedTextColor = C.chipText, indicatorColor = C.chip,
                    unselectedIconColor = C.muted, unselectedTextColor = C.muted,
                )
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Trips") }, colors = colors)
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Home, null) }, label = { Text("Dashboard") }, colors = colors)
                NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.Filled.Info, null) }, label = { Text("Insights") }, colors = colors)
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.Settings, null) }, label = { Text("Settings") }, colors = colors)
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            val d = detail
            val day = dayView
            when {
                d != null -> TripDetailScreen(d) { detail = null }
                day != null -> DayDetailScreen(day, onBack = { dayView = null }, onOpenTrip = { detail = it })
                tab == 0 -> TripsScreen(onOpen = { detail = it }, onOpenDay = { dayView = it })
                tab == 1 -> DashboardScreen()
                tab == 3 -> InsightsScreen()
                else -> SettingsScreen(onRefuelAdded = requestRefuelCheck)
            }
        }
    }

    pending?.let { r -> RefuelDialog(r) { pending = null; requestRefuelCheck() } }
}
