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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.visionoffline.next.notification.NotificationPreferences
import com.visionoffline.next.notification.VisionNotificationListener
import com.visionoffline.next.ui.island.DynamicIslandHost
import com.visionoffline.next.ui.island.DynamicIslandOverlayService

class MainActivity : ComponentActivity() {
    private var hasNotificationAccess by mutableStateOf(false)
    private var accessibilityEnabled by mutableStateOf(false)
    private var showAccessibilityGuide by mutableStateOf(false)
    private var notificationsEnabled by mutableStateOf(true)
    private var canDrawOverlays by mutableStateOf(false)
    private var overlayRequested by mutableStateOf(false)
    private var launcherApps by mutableStateOf(emptyList<LauncherApp>())
    private var blockedPackages by mutableStateOf(emptySet<String>())
    private var dashboardTiles by mutableStateOf(listOf("dnd", "wifi", "bluetooth", "calendar"))
    private var islandWidthDp by mutableStateOf(168)
    private var islandHeightDp by mutableStateOf(44)
    private var islandExpandedWidthDp by mutableStateOf(352)
    private var themeId by mutableStateOf("minimalist")
    private var themeGlow by mutableStateOf(true)
    private var themeGradient by mutableStateOf(true)

    private fun loadDashboardTiles(): List<String> = getSharedPreferences("vision_dashboard_layout", MODE_PRIVATE)
        .let { prefs -> (0..3).map { prefs.getString("tile_$it", listOf("dnd", "wifi", "bluetooth", "calendar")[it]) ?: "dnd" } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshSettingsState()
        setContent {
            VisionOfflineApp(
                hasNotificationAccess = hasNotificationAccess,
                accessibilityEnabled = accessibilityEnabled,
                showAccessibilityGuide = showAccessibilityGuide,
                onDismissAccessibilityGuide = { showAccessibilityGuide = false; getSharedPreferences("onboarding", MODE_PRIVATE).edit().putBoolean("accessibility_guide_seen", true).apply() },
                notificationsEnabled = notificationsEnabled,
                canDrawOverlays = canDrawOverlays,
                overlayRequested = overlayRequested,
                launcherApps = launcherApps,
                blockedPackages = blockedPackages,
                dashboardTiles = dashboardTiles,
                islandWidthDp = islandWidthDp,
                islandHeightDp = islandHeightDp,
                islandExpandedWidthDp = islandExpandedWidthDp,
                themeId = themeId,
                themeGlow = themeGlow,
                themeGradient = themeGradient,
                onThemeChange = { id -> themeId = id; getSharedPreferences("vision_theme", MODE_PRIVATE).edit().putString("theme_id", id).apply() },
                onThemeGlowChange = { enabled -> themeGlow = enabled; getSharedPreferences("vision_theme", MODE_PRIVATE).edit().putBoolean("glow", enabled).apply() },
                onThemeGradientChange = { enabled -> themeGradient = enabled; getSharedPreferences("vision_theme", MODE_PRIVATE).edit().putBoolean("gradient", enabled).apply() },
                onIslandSizeChange = { key, value ->
                    getSharedPreferences("vision_island_size", MODE_PRIVATE).edit().putInt(key, value).apply()
                    when (key) {
                        "collapsed_width" -> islandWidthDp = value
                        "collapsed_height" -> islandHeightDp = value
                        "expanded_width" -> islandExpandedWidthDp = value
                    }
                },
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
                onOpenRestrictedSettings = {
                    runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName"))) }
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
        val enabledAccessibility = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val accessibilityComponent = ComponentName(this, DynamicIslandOverlayService::class.java).flattenToString()
        accessibilityEnabled = enabledAccessibility.split(':').any { it.equals(accessibilityComponent, ignoreCase = true) }
        val onboarding = getSharedPreferences("onboarding", MODE_PRIVATE)
        if (accessibilityEnabled) showAccessibilityGuide = false
        else if (!onboarding.getBoolean("accessibility_guide_seen", false)) showAccessibilityGuide = true
        notificationsEnabled = NotificationPreferences.isEnabled(this)
        canDrawOverlays = Settings.canDrawOverlays(this)
        blockedPackages = getSharedPreferences("vision_notification_preferences", MODE_PRIVATE)
            .getStringSet("notif_blocked", emptySet()).orEmpty().toSet()
        dashboardTiles = loadDashboardTiles()
        getSharedPreferences("vision_island_size", MODE_PRIVATE).let { prefs ->
            islandWidthDp = prefs.getInt("collapsed_width", 168).coerceIn(110, 220)
            islandHeightDp = prefs.getInt("collapsed_height", 44).coerceIn(30, 60)
            islandExpandedWidthDp = prefs.getInt("expanded_width", 352).coerceIn(240, 390)
        }
        getSharedPreferences("vision_theme", MODE_PRIVATE).let { prefs ->
            val savedTheme = prefs.getString("theme_id", "minimalist") ?: "minimalist"
            themeId = if (themeOptions.any { it.id == savedTheme }) savedTheme else when (savedTheme) { "cyberpunk" -> "cyberpunk"; "glass" -> "glass"; "premium" -> "premium"; "aurora" -> "aurora"; else -> "minimalist" }
            if (themeId != savedTheme) prefs.edit().putString("theme_id", themeId).apply()
            themeGlow = prefs.getBoolean("glow", true)
            themeGradient = prefs.getBoolean("gradient", true)
        }
        launcherApps = loadLauncherApps()
    }
}
 
private fun themeAccent(id: String): Long = when (id) {
    "cyberpunk" -> 0xFFFF4FD8
    "glass" -> 0xFF72D7FF
    "premium" -> 0xFFD7C39A
    "aurora" -> 0xFF8B83FF
    "compact" -> 0xFFB8C4D8
    "rounded" -> 0xFF9CA9BC
    "outline" -> 0xFFE5EAF2
    "soft" -> 0xFF9AB7D8
    "neon" -> 0xFF45F3FF
    "matrix" -> 0xFF55FF88
    "frost" -> 0xFF9DEBFF
    "crystal" -> 0xFFD0F4FF
    "liquid" -> 0xFF6BCBFF
    "midnight" -> 0xFF7E8CA8
    "titanium" -> 0xFFD7C39A
    "gold" -> 0xFFFFD36E
    "silver" -> 0xFFC7D0DC
    "mono" -> 0xFFBDBDBD
    "sunset" -> 0xFFFF8A72
    "ocean" -> 0xFF45B9D6
    "forest" -> 0xFF65C98A
    "lavender" -> 0xFFB49BFF
    "rose" -> 0xFFFF83B5
    else -> 0xFFB8C4D8
}

private data class ThemeOption(val id: String, val label: String, val description: String, val preview: String)
private val themeOptions = listOf(
    ThemeOption("minimalist", "Minimalist", "Hitam bersih, sederhana dan ringan", "●  ━━━━━"),
    ThemeOption("compact", "Compact", "Pill lebih rapat dengan siluet ringkas", "●  •  ●"),
    ThemeOption("rounded", "Rounded", "Sudut lebih bulat dan lembut", "◖  PILL  ◗"),
    ThemeOption("outline", "Outline", "Garis tepi tegas dan kontras", "▣  OUTLINE"),
    ThemeOption("cyberpunk", "Cyberpunk", "Neon magenta dan nuansa futuristik", "✦  CYBER  ✦"),
    ThemeOption("neon", "Neon Pulse", "Cahaya cyan yang lebih terang", "✧  NEON  ✧"),
    ThemeOption("matrix", "Matrix", "Aksen hijau digital", "0101  MATRIX"),
    ThemeOption("glass", "Glass", "Panel kaca gelap transparan", "◈  GLASS  ◈"),
    ThemeOption("frost", "Frost", "Kaca dingin dengan aksen es", "❄  FROST"),
    ThemeOption("crystal", "Crystal", "Permukaan jernih dan berkilau", "◇  CRYSTAL"),
    ThemeOption("liquid", "Liquid", "Gradasi cair bernuansa biru", "≈  LIQUID  ≈"),
    ThemeOption("premium", "Premium", "Hitam AMOLED dengan aksen hangat", "◆  PREMIUM"),
    ThemeOption("midnight", "Midnight", "Gelap pekat dengan aksen slate", "☾  MIDNIGHT"),
    ThemeOption("titanium", "Titanium", "Finishing metalik elegan", "▰  TITANIUM"),
    ThemeOption("gold", "Gold", "Aksen emas hangat", "◆  GOLD"),
    ThemeOption("silver", "Silver", "Aksen perak minimalis", "◇  SILVER"),
    ThemeOption("aurora", "Aurora", "Cahaya ungu-biru bergradasi", "✧  AURORA  ✧"),
    ThemeOption("sunset", "Sunset", "Gradasi jingga dan merah muda", "☼  SUNSET"),
    ThemeOption("ocean", "Ocean", "Biru laut yang segar", "≈  OCEAN"),
    ThemeOption("forest", "Forest", "Hijau alami dan teduh", "❧  FOREST"),
    ThemeOption("lavender", "Lavender", "Ungu pastel yang lembut", "✿  LAVENDER"),
    ThemeOption("rose", "Rose", "Aksen merah muda elegan", "❀  ROSE")
)

@Composable
private fun ThemeSettings(
    selected: String,
    glow: Boolean,
    gradient: Boolean,
    onThemeChange: (String) -> Unit,
    onGlowChange: (Boolean) -> Unit,
    onGradientChange: (Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Gaya tampilan Dynamic Island & Nexa", style = MaterialTheme.typography.titleMedium)
            Text("Pilih satu gaya visual. Bentuk pil, panel notifikasi, kartu media, dan dashboard akan mengikuti tema yang dipilih.")
            themeOptions.forEach { option ->
                val chosen = selected == option.id
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onThemeChange(option.id) },
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            color = Color(themeAccent(option.id)),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                            modifier = Modifier.height(42.dp).fillMaxWidth(0.16f)
                        ) {
                            BoxThemePreview(option = option)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(option.label, style = MaterialTheme.typography.titleSmall)
                            Text(option.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (chosen) Text("✓", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            androidx.compose.material3.HorizontalDivider()
            Text("Penyesuaian efek", style = MaterialTheme.typography.titleSmall)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) { Text("Glow tambahan", style = MaterialTheme.typography.bodyLarge); Text("Perkuat cahaya di tepi pil", style = MaterialTheme.typography.bodySmall) }
                Switch(checked = glow, onCheckedChange = onGlowChange)
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) { Text("Gradasi tambahan", style = MaterialTheme.typography.bodyLarge); Text("Aktifkan transisi warna pada permukaan", style = MaterialTheme.typography.bodySmall) }
                Switch(checked = gradient, onCheckedChange = onGradientChange)
            }
        }
    }
}

@Composable
private fun IndependentThemeSettings() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("vision_theme", android.content.Context.MODE_PRIVATE) }
    var pill by remember { mutableStateOf(prefs.getString("pill_style", "classic") ?: "classic") }
    var motion by remember { mutableStateOf(prefs.getString("motion_style", "silk") ?: "silk") }
    var dashboard by remember { mutableStateOf(prefs.getString("dashboard_style", "aurora_glass") ?: "aurora_glass") }
    val pillOptions = listOf("classic" to "Classic", "crystal" to "Crystal Glass", "outline" to "Outline")
    val motionOptions = listOf("silk" to "Silk", "iris" to "Iris", "black_hole" to "Black Hole", "lightspeed" to "Lightspeed")
    val dashboardOptions = listOf("aurora_glass" to "Aurora Glass", "smoke_glass" to "Smoke Glass", "crystal_glass" to "Crystal Glass")
    @Composable
    fun choiceRow(title: String, selected: String, options: List<Pair<String, String>>, onSelect: (String) -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                options.forEach { (id, label) ->
                    TextButton(onClick = { onSelect(id) }) {
                        Text(if (selected == id) "✓ $label" else label, color = if (selected == id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Kustomisasi per bagian", style = MaterialTheme.typography.titleMedium)
            Text("Pilih bentuk pill, animasi, dan dashboard secara independen. Kombinasikan sesukamu.")
            choiceRow("Pill Style", pill, pillOptions) {
                pill = it
                prefs.edit().putString("pill_style", it).apply()
            }
            androidx.compose.material3.HorizontalDivider()
            choiceRow("Motion", motion, motionOptions) {
                motion = it
                prefs.edit().putString("motion_style", it).apply()
            }
            androidx.compose.material3.HorizontalDivider()
            choiceRow("Dashboard Nexa", dashboard, dashboardOptions) {
                dashboard = it
                prefs.edit().putString("dashboard_style", it).apply()
            }
        }
    }
}

@Composable
private fun BoxThemePreview(option: ThemeOption) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(option.preview, color = Color.Black, style = MaterialTheme.typography.labelSmall)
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
            Text("Pengaturan Nexa", style = MaterialTheme.typography.titleMedium)
            Text("Atur empat pintasan yang muncul di dashboard Nexa. Perubahan tersimpan otomatis.")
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


@Composable
private fun SettingsGroup(title: String, subtitle: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    var expanded by androidx.compose.runtime.remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if (expanded) "−" else "+", style = MaterialTheme.typography.titleLarge)
            }
            if (expanded) Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}


@Composable
private fun IslandSizeSettings(
    widthDp: Int,
    heightDp: Int,
    expandedWidthDp: Int,
    onSizeChange: (String, Int) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ukuran Dynamic Island", style = MaterialTheme.typography.titleMedium)
            Text("Atur ukuran tampilan normal dan panel saat dibuka. Perubahan tersimpan otomatis.")
            Text("Lebar saat tertutup: $widthDp dp")
            Slider(value = widthDp.toFloat(), onValueChange = { onSizeChange("collapsed_width", it.toInt()) }, valueRange = 110f..220f, steps = 21)
            Text("Tinggi saat tertutup: $heightDp dp")
            Slider(value = heightDp.toFloat(), onValueChange = { onSizeChange("collapsed_height", it.toInt()) }, valueRange = 30f..60f, steps = 14)
            Text("Lebar saat dibuka: $expandedWidthDp dp")
            Slider(value = expandedWidthDp.toFloat(), onValueChange = { onSizeChange("expanded_width", it.toInt()) }, valueRange = 240f..390f, steps = 29)
        }
    }
}


private data class LauncherApp(val packageName: String, val label: String)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun VisionOfflineApp(
    hasNotificationAccess: Boolean,
    accessibilityEnabled: Boolean,
    showAccessibilityGuide: Boolean,
    onDismissAccessibilityGuide: () -> Unit,
    notificationsEnabled: Boolean,
    canDrawOverlays: Boolean,
    overlayRequested: Boolean,
    launcherApps: List<LauncherApp>,
    blockedPackages: Set<String>,
    dashboardTiles: List<String>,
    islandWidthDp: Int,
    islandHeightDp: Int,
    islandExpandedWidthDp: Int,
    themeId: String,
    themeGlow: Boolean,
    themeGradient: Boolean,
    onThemeChange: (String) -> Unit,
    onThemeGlowChange: (Boolean) -> Unit,
    onThemeGradientChange: (Boolean) -> Unit,
    onIslandSizeChange: (String, Int) -> Unit,
    onDashboardTileChange: (Int, String) -> Unit,
    onPackageBlockedChange: (LauncherApp, Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenRestrictedSettings: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit
) {
    val accent = Color(themeAccent(themeId))
    val context = LocalContext.current
    var hasWeatherLocationPermission by remember {
        mutableStateOf(context.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val requestWeatherLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasWeatherLocationPermission = granted
    }
    MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme(primary = accent, secondary = accent, tertiary = accent)) {
        if (showAccessibilityGuide) AlertDialog(
            onDismissRequest = onDismissAccessibilityGuide,
            title = { Text("Aktifkan Aksesibilitas") },
            text = { Text("Agar Dynamic Island dapat tampil dan menerima sentuhan di atas aplikasi lain, aktifkan layanan aplikasi ini pada Pengaturan > Aksesibilitas. Setelah diaktifkan, kembali ke aplikasi.") },
            confirmButton = { Button(onClick = onOpenOverlaySettings) { Text("Buka pengaturan") } },
            dismissButton = { TextButton(onClick = onDismissAccessibilityGuide) { Text("Nanti") } }
        )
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

                SettingsGroup("Tema", "Pilih tema global atau atur setiap bagian secara terpisah") {
                    ThemeSettings(selected = themeId, glow = themeGlow, gradient = themeGradient, onThemeChange = onThemeChange, onGlowChange = onThemeGlowChange, onGradientChange = onThemeGradientChange)
                    IndependentThemeSettings()
                }

                SettingsGroup("Cuaca Nexa", "Kartu cuaca opsional pada dashboard") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Cuaca langsung", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (hasWeatherLocationPermission)
                                    "Izin lokasi perkiraan aktif. Kartu cuaca mengambil kondisi saat ini saat dashboard dibuka atau diketuk."
                                else
                                    "Cuaca membutuhkan izin lokasi perkiraan. Izin ini opsional dan dapat dicabut kapan saja."
                            )
                            Text(
                                "Koordinat dibulatkan sebelum dikirim langsung ke Open-Meteo. Tidak ada server perantara buatan aplikasi dan koordinat tidak disimpan di perangkat.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    if (hasWeatherLocationPermission) {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                                    } else {
                                        requestWeatherLocation.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (hasWeatherLocationPermission) "Pengaturan lokasi" else "Izinkan lokasi perkiraan")
                            }
                        }
                    }
                }

                SettingsGroup("Nexa", "Atur empat pintasan dashboard") {
                    DashboardLayoutSettings(selected = dashboardTiles, onSelected = onDashboardTileChange)
                }

                    SettingsGroup("Notifikasi", "Izin notifikasi dan tampilan") {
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
                    }

                    SettingsGroup("Dynamic Island", "Aktifkan, kelola, dan sesuaikan ukuran") {
                    IslandSizeSettings(widthDp = islandWidthDp, heightDp = islandHeightDp, expandedWidthDp = islandExpandedWidthDp, onSizeChange = onIslandSizeChange)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Dynamic Island di atas aplikasi lain", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (accessibilityEnabled) "Aksesibilitas aktif. Dynamic Island dapat berjalan di atas aplikasi lain."
                                else "Aksesibilitas belum aktif. Aktifkan layanan aplikasi ini di daftar layanan Aksesibilitas Android."
                            )
                            Button(
                                onClick = onStartOverlay,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Buka pengaturan Aksesibilitas") }
                        }
                    }
                    }

                    SettingsGroup("Filter aplikasi", "Pilih aplikasi yang boleh tampil") {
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
                    }

                    SettingsGroup("Izin tambahan", "Restricted Settings Android") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Restricted Settings", style = MaterialTheme.typography.titleMedium)
                            Text("Jika Android memblokir akses khusus setelah instalasi, buka info aplikasi lalu pilih menu tiga titik > Izinkan setelan terbatas. Android mewajibkan konfirmasi manual; aplikasi tidak dapat menyetujuinya sendiri.")
                            Button(onClick = onOpenRestrictedSettings, modifier = Modifier.fillMaxWidth()) { Text("Buka info aplikasi") }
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
