package com.visionoffline.next

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.visionoffline.next.notification.NotificationPreferences
import com.visionoffline.next.notification.VisionNotificationListener
import com.visionoffline.next.ui.island.DynamicIslandHost
import com.visionoffline.next.ui.island.DynamicIslandOverlayService

class MainActivity : ComponentActivity() {
    private var hasNotificationAccess by mutableStateOf(false)
    private var notificationsEnabled by mutableStateOf(true)
    private var canDrawOverlays by mutableStateOf(false)
    private var overlayRequested by mutableStateOf(false)
    private var launcherApps by mutableStateOf(emptyList<LauncherApp>())
    private var blockedPackages by mutableStateOf(emptySet<String>())
    private var dashboardTiles by mutableStateOf(listOf("dnd", "wifi", "bluetooth", "calendar"))

    private fun loadDashboardTiles(): List<String> = getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE)
        .let { prefs -> (0..3).map { prefs.getString("tile_$it", listOf("dnd", "wifi", "bluetooth", "calendar")[it]) ?: "dnd" } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshSettingsState()
        setContent {
            VisionOfflineApp(
                hasNotificationAccess = hasNotificationAccess,
                notificationsEnabled = notificationsEnabled,
                canDrawOverlays = canDrawOverlays,
                overlayRequested = overlayRequested,
                launcherApps = launcherApps,
                blockedPackages = blockedPackages,
                dashboardTiles = dashboardTiles,
                onDashboardTileChange = { index, id ->
                    getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE).edit().putString("tile_$index", id).apply()
                    dashboardTiles = dashboardTiles.toMutableList().also { it[index] = id }
                },
                onPackageBlockedChange = { app, blocked ->
                    NotificationPreferences.setPackageBlocked(this, app.packageName, blocked)
                    blockedPackages = if (blocked) blockedPackages + app.packageName
                    else blockedPackages - app.packageName
                },
                onOpenNotificationSettings = {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                },
                onNotificationsEnabledChange = { enabled ->
                    NotificationPreferences.setEnabled(this, enabled)
                    notificationsEnabled = enabled
                },
                onOpenOverlaySettings = {
                    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                },
                onStartOverlay = {
                    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                },
                onStopOverlay = {
                    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    overlayRequested = false
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSettingsState()
    }

    private fun loadLauncherApps(): List<LauncherApp> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcherIntent, 0)
            .mapNotNull { resolveInfo: ResolveInfo ->
                val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                if (packageName == this.packageName) return@mapNotNull null
                LauncherApp(
                    packageName = packageName,
                    label = resolveInfo.loadLabel(packageManager)?.toString()?.takeIf { it.isNotBlank() }
                        ?: packageName
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun refreshSettingsState() {
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()

        val expected = ComponentName(
            this,
            VisionNotificationListener::class.java
        ).flattenToString()

        hasNotificationAccess = enabledListeners.split(':').any { it == expected }
        notificationsEnabled = NotificationPreferences.isEnabled(this)
        canDrawOverlays = Settings.canDrawOverlays(this)
        blockedPackages = getSharedPreferences("vision_notification_preferences", MODE_PRIVATE)
            .getStringSet("notif_blocked", emptySet()).orEmpty().toSet()
        dashboardTiles = loadDashboardTiles()
        launcherApps = loadLauncherApps()
    }
}
 
private data class DashboardActionOption(val id: String, val icon: String, val label: String)

private val dashboardActionOptions = listOf(
    DashboardActionOption("dnd", "☾", "Jangan Ganggu (DND)"),
    DashboardActionOption("wifi", "◉", "Wi-Fi"),
    DashboardActionOption("bluetooth", "ᛒ", "Bluetooth"),
    DashboardActionOption("calendar", "▦", "Kalender"),
    DashboardActionOption("display", "☼", "Pengaturan layar"),
    DashboardActionOption("sound", "♫", "Suara & getaran"),
    DashboardActionOption("battery", "▰", "Baterai & penghemat baterai"),
    DashboardActionOption("location", "⌖", "Lokasi"),
    DashboardActionOption("airplane", "✈", "Mode pesawat"),
    DashboardActionOption("apps", "▣", "Pengaturan aplikasi"),
    DashboardActionOption("notifications", "♧", "Pengaturan notifikasi"),
    DashboardActionOption("accessibility", "◉", "Aksesibilitas"),
    DashboardActionOption("date_time", "◷", "Tanggal & waktu"),
    DashboardActionOption("screenshot", "▧", "Screenshot layar"),
    DashboardActionOption("screen_record", "●", "Rekam layar"),
    DashboardActionOption("hotspot", "⌁", "Hotspot pribadi")
)

@Composable
private fun DashboardLayoutSettings(
    selected: List<String>,
    onSelected: (Int, String) -> Unit
) {
    var editingIndex by androidx.compose.runtime.remember { mutableStateOf<Int?>(null) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Pengaturan Dashboard", style = MaterialTheme.typography.titleMedium)
            Text("Pilih fungsi untuk masing-masing dari 4 tombol di Dynamic Island. Perubahan tersimpan otomatis.")
            dashboardActionOptions.let { options ->
                (0..3).forEach { index ->
                    val current = options.firstOrNull { it.id == selected.getOrNull(index) } ?: options[index]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Layout ${index + 1}", style = MaterialTheme.typography.labelLarge)
                            Text("${current.icon}  ${current.label}", style = MaterialTheme.typography.bodyMedium)
                        }
                        Button(onClick = { editingIndex = index }) { Text("Ubah") }
                    }
                }
            }
        }
    }
    editingIndex?.let { index ->
        AlertDialog(
            onDismissRequest = { editingIndex = null },
            title = { Text("Pilih fungsi Layout ${index + 1}") },
            text = {
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    items(dashboardActionOptions, key = { it.id }) { option ->
                        TextButton(
                            onClick = {
                                onSelected(index, option.id)
                                editingIndex = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("${option.icon}   ${option.label}", modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editingIndex = null }) { Text("Tutup") }
            }
        )
    }
}


private data class LauncherApp(val packageName: String, val label: String)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun VisionOfflineApp(
    hasNotificationAccess: Boolean,
    notificationsEnabled: Boolean,
    canDrawOverlays: Boolean,
    overlayRequested: Boolean,
    launcherApps: List<LauncherApp>,
    blockedPackages: Set<String>,
    dashboardTiles: List<String>,
    onDashboardTileChange: (Int, String) -> Unit,
    onPackageBlockedChange: (LauncherApp, Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit
) {
    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Text("Vision Offline") }) }
        ) { padding ->
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text("Status dan pengaturan", style = MaterialTheme.typography.headlineSmall)

                DashboardLayoutSettings(
                    selected = dashboardTiles,
                    onSelected = onDashboardTileChange
                )

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Akses notifikasi", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (hasNotificationAccess) {
                                    "Izin aktif. Vision Offline dapat menerima notifikasi yang diizinkan."
                                } else {
                                    "Izin belum aktif. Aktifkan akses notifikasi agar Dynamic Island dapat menerima notifikasi."
                                }
                            )
                            Button(
                                onClick = onOpenNotificationSettings,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (hasNotificationAccess) "Kelola akses notifikasi" else "Aktifkan akses notifikasi")
                            }
                        }
                    }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("Tampilkan notifikasi", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Matikan untuk menghentikan notifikasi masuk ke tampilan Vision Offline."
                                )
                            }
                            Switch(
                                checked = notificationsEnabled,
                                onCheckedChange = onNotificationsEnabledChange
                            )
                        }
                    }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Dynamic Island di atas aplikasi lain", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Dynamic Island sekarang memakai layanan Aksesibilitas agar jendelanya dapat menerima sentuhan di area status bar. Aktifkan Vision Offline di daftar layanan Aksesibilitas Android. Untuk mematikan atau menyalakannya kembali, buka pengaturan yang sama."
                            )
                            Button(
                                onClick = onStartOverlay,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Buka pengaturan Aksesibilitas") }
                        }
                    }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Filter notifikasi per aplikasi", style = MaterialTheme.typography.titleMedium)
                            Text("Matikan sakelar aplikasi untuk menyembunyikan notifikasinya. Pengaturan tersimpan hanya di perangkat.")
                            if (launcherApps.isEmpty()) {
                                Text("Tidak ditemukan aplikasi peluncur.")
                            } else {
                                LazyColumn(modifier = Modifier.height(260.dp)) {
                                    items(launcherApps, key = { it.packageName }) { app ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(app.label, style = MaterialTheme.typography.bodyLarge)
                                                Text(
                                                    app.packageName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Switch(
                                                checked = app.packageName !in blockedPackages,
                                                onCheckedChange = { allowed ->
                                                    onPackageBlockedChange(app, !allowed)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text("Pratinjau dalam aplikasi", style = MaterialTheme.typography.headlineSmall)
                    DynamicIslandHost()
                    Text(
                        "Dibangun ulang dengan Kotlin tanpa iklan dan tanpa sistem pembayaran.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
