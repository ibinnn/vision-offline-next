package com.visionoffline.next.ui.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import android.os.Build
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.visionoffline.next.R
import com.visionoffline.next.theme.CutoutCalibration
import com.visionoffline.next.theme.NexaThemeSpec
import com.visionoffline.next.theme.NexaThemes
import com.visionoffline.next.ui.island.DynamicIslandHost
import kotlin.math.roundToInt

data class LauncherAppItem(val packageName: String, val label: String)

@Composable
fun NexaMainScreen(
    theme: NexaThemeSpec,
    hasNotificationAccess: Boolean,
    notificationsEnabled: Boolean,
    canDrawOverlays: Boolean,
    overlayRequested: Boolean,
    hasDndAccess: Boolean,
    hasCalendarPermission: Boolean,
    animationsEnabled: Boolean,
    showIdleIcon: Boolean,
    splitBubbleEnabled: Boolean,
    persistentMode: Boolean,
    calibration: CutoutCalibration,
    launcherApps: List<LauncherAppItem>,
    blockedPackages: Set<String>,
    onSelectTheme: (String) -> Unit,
    onAnimationsChange: (Boolean) -> Unit,
    onShowIdleIconChange: (Boolean) -> Unit,
    onSplitBubbleChange: (Boolean) -> Unit,
    onPersistentModeChange: (Boolean) -> Unit,
    onCalibrationChange: (CutoutCalibration) -> Unit,
    onPackageBlockedChange: (LauncherAppItem, Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenDndSettings: () -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onOpenOverlayDashboard: () -> Unit,
    onOpenOverlayStacked: () -> Unit
) {
    val scrollState = rememberScrollState()
    var searchQuery by remember { mutableStateOf("") }

    val filteredApps = remember(launcherApps, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) launcherApps
        else launcherApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(theme.backgroundTop, theme.backgroundMid, theme.backgroundBottom)
                )
            )
    ) {
        // Ambient glass glow backdrop
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(theme.accentStart.copy(alpha = 0.25f), Color.Transparent),
                    center = Offset(size.width * 0.12f, size.height * 0.08f),
                    radius = size.width * 0.7f
                ),
                radius = size.width * 0.7f,
                center = Offset(size.width * 0.12f, size.height * 0.08f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(theme.accentEnd.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(size.width * 0.92f, size.height * 0.38f),
                    radius = size.width * 0.65f
                ),
                radius = size.width * 0.65f,
                center = Offset(size.width * 0.92f, size.height * 0.38f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(scrollState)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Nexa Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(theme.accentSoft)
                        .border(1.dp, theme.glassBorder.copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_nexa_sparkle),
                        contentDescription = "Nexa Logo",
                        modifier = Modifier.size(30.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Nexa",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Dynamic Island · Smart Dashboard · Glass",
                        color = Color(0xFFBFCBFF),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Satu Sentuhan,\nLebih Mudah",
                    color = Color(0xFFDCE4FF),
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    textAlign = TextAlign.End
                )
            }

            // 2. Live Interactive Dynamic Island Preview Stage
            DynamicIslandHost(
                theme = theme,
                animationsEnabled = animationsEnabled,
                showIdleIcon = showIdleIcon
            )

            // 3. Overlay Controls Card
            GlassCard(theme = theme) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Dynamic Island Overlay",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = when {
                                !canDrawOverlays -> "Izin tampil di atas aplikasi lain diperlukan."
                                overlayRequested -> "Aktif · ketuk pill di atas layar untuk membuka."
                                else -> "Siap dijalankan di atas aplikasi lain."
                            },
                            color = Color(0xFFBFCBFF),
                            fontSize = 11.5.sp
                        )
                    }
                    StatusPill(
                        label = when {
                            !canDrawOverlays -> "Butuh Izin"
                            overlayRequested -> "Aktif"
                            else -> "Siap"
                        },
                        positive = canDrawOverlays && overlayRequested,
                        theme = theme
                    )
                }

                Spacer(Modifier.height(12.dp))

                if (!canDrawOverlays) {
                    GradientButton(
                        text = "Aktifkan Izin Overlay",
                        theme = theme,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenOverlaySettings
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GradientButton(
                            text = "Jalankan",
                            theme = theme,
                            modifier = Modifier.weight(1f),
                            onClick = onStartOverlay
                        )
                        GlassButton(
                            text = "Hentikan",
                            theme = theme,
                            modifier = Modifier.weight(1f),
                            onClick = onStopOverlay
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(
                            text = "Buka Dashboard",
                            theme = theme,
                            modifier = Modifier.weight(1f),
                            onClick = onOpenOverlayDashboard
                        )
                        GlassButton(
                            text = "Buka Notifikasi",
                            theme = theme,
                            modifier = Modifier.weight(1f),
                            onClick = onOpenOverlayStacked
                        )
                    }
                }
            }

            // 4. Pilihan Tema (4 gradient glass presets from mockup)
            GlassCard(theme = theme) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Pilihan Tema",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = theme.name,
                        color = theme.glow,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NexaThemes.all.forEach { preset ->
                        val selected = preset.id == theme.id
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                preset.backgroundMid,
                                                preset.accentStart,
                                                preset.accentEnd
                                            )
                                        )
                                    )
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) Color.White else Color.White.copy(alpha = 0.25f),
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    .clickable { onSelectTheme(preset.id) }
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(
                                text = preset.name.substringBefore(" "),
                                color = if (selected) Color.White else Color(0xFFBFCBFF),
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            // 5. 4 Feature Pillars strip matching Nexa mockup bottom bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FeaturePillar(
                    modifier = Modifier.weight(1f),
                    iconRes = R.drawable.ic_palette,
                    title = "Tema\nKustom",
                    subtitle = "4 preset glass",
                    theme = theme
                )
                FeaturePillar(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onAnimationsChange(!animationsEnabled) },
                    iconRes = R.drawable.ic_nexa_sparkle,
                    title = "Efek\nAnimasi",
                    subtitle = if (animationsEnabled) "Aktif" else "Nonaktif",
                    theme = theme
                )
                FeaturePillar(
                    modifier = Modifier.weight(1f),
                    iconRes = R.drawable.ic_shield,
                    title = "Sentuhan\nAman",
                    subtitle = "Non-blocking",
                    theme = theme
                )
                FeaturePillar(
                    modifier = Modifier.weight(1f),
                    iconRes = R.drawable.ic_bolt,
                    title = "Ringan &\nEfisien",
                    subtitle = "Tanpa iklan",
                    theme = theme
                )
            }

            // 6. Status, Izin & Pengaturan Visual
            GlassCard(theme = theme) {
                Text(
                    text = "Izin & Preferensi",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(10.dp))

                PermissionRow(
                    title = "Akses Notifikasi",
                    subtitle = if (hasNotificationAccess) "Aktif · menerima notif, media, dan timer" else "Diperlukan agar Island menerima notifikasi",
                    actionText = if (hasNotificationAccess) "Kelola" else "Aktifkan",
                    granted = hasNotificationAccess,
                    theme = theme,
                    onClick = onOpenNotificationSettings
                )
                GlassDivider()
                PermissionRow(
                    title = "Akses Jangan Ganggu (DND)",
                    subtitle = if (hasDndAccess) "Aktif · tile DND di Dashboard siap dipakai" else "Opsional · untuk toggle DND dari Dashboard",
                    actionText = if (hasDndAccess) "Kelola" else "Aktifkan",
                    granted = hasDndAccess,
                    theme = theme,
                    onClick = onOpenDndSettings
                )
                GlassDivider()
                PermissionRow(
                    title = "Akses Kalender Lokal",
                    subtitle = if (hasCalendarPermission) "Aktif · menampilkan Acara Mendatang asli" else "Opsional · untuk jadwal di Nexa Dashboard",
                    actionText = if (hasCalendarPermission) "Aktif" else "Izinkan",
                    granted = hasCalendarPermission,
                    theme = theme,
                    onClick = onRequestCalendarPermission
                )
                GlassDivider()
                ToggleRow(
                    title = "Tampilkan Notifikasi",
                    subtitle = "Sakelar global notifikasi di Dynamic Island",
                    checked = notificationsEnabled,
                    theme = theme,
                    onCheckedChange = onNotificationsEnabledChange
                )
                GlassDivider()
                ToggleRow(
                    title = "Efek Animasi Halus",
                    subtitle = "Transisi pill & visualizer equalizer musik",
                    checked = animationsEnabled,
                    theme = theme,
                    onCheckedChange = onAnimationsChange
                )
                GlassDivider()
                ToggleRow(
                    title = "Ikon Sparkle di Idle State",
                    subtitle = "Tampilkan logo Nexa di kapsul saat standby",
                    checked = showIdleIcon,
                    theme = theme,
                    onCheckedChange = onShowIdleIconChange
                )
                GlassDivider()
                ToggleRow(
                    title = "Split / Dual Bubble",
                    subtitle = "Pisahkan 2 aktivitas aktif sekaligus (mis. Musik + Timer)",
                    checked = splitBubbleEnabled,
                    theme = theme,
                    onCheckedChange = onSplitBubbleChange
                )
                GlassDivider()
                ToggleRow(
                    title = "Mode Persisten (Tahan Mati)",
                    subtitle = "Foreground service ringan agar tidak mudah dimatikan HyperOS/OEM",
                    checked = persistentMode,
                    theme = theme,
                    onCheckedChange = onPersistentModeChange
                )
            }

            // 6b. Kalibrasi Kamera (Kompatibel Semua Android)
            GlassCard(theme = theme) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Kalibrasi Kamera",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${Build.MODEL} · API ${Build.VERSION.SDK_INT}",
                        color = theme.glow,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Text(
                    text = "Geser slider agar kapsul menempel presisi di punch-hole / notch HP mana pun (termasuk POCO X8 Pro).",
                    color = Color(0xFFBFCBFF),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 3.dp, bottom = 10.dp)
                )

                // Preset chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PresetChip(
                        modifier = Modifier.weight(1f),
                        label = "Auto",
                        selected = calibration == CutoutCalibration.AutoUniversal,
                        theme = theme,
                        onClick = { onCalibrationChange(CutoutCalibration.AutoUniversal) }
                    )
                    PresetChip(
                        modifier = Modifier.weight(1f),
                        label = "Punch-Hole",
                        selected = calibration == CutoutCalibration.CenterPunchHole,
                        theme = theme,
                        onClick = { onCalibrationChange(CutoutCalibration.CenterPunchHole) }
                    )
                    PresetChip(
                        modifier = Modifier.weight(1f),
                        label = "Pill Lebar",
                        selected = calibration == CutoutCalibration.WidePill,
                        theme = theme,
                        onClick = { onCalibrationChange(CutoutCalibration.WidePill) }
                    )
                }

                Spacer(Modifier.height(10.dp))

                CalibrationSlider(
                    label = "Posisi Horizontal (X)",
                    value = calibration.offsetXdp,
                    range = -120f..120f,
                    unit = "dp",
                    theme = theme,
                    onValueChange = { onCalibrationChange(calibration.copy(offsetXdp = it)) }
                )
                CalibrationSlider(
                    label = "Posisi Vertikal (Y)",
                    value = calibration.offsetYdp,
                    range = -24f..48f,
                    unit = "dp",
                    theme = theme,
                    onValueChange = { onCalibrationChange(calibration.copy(offsetYdp = it)) }
                )
                CalibrationSlider(
                    label = "Lebar Kapsul Idle",
                    value = calibration.idleWidthDp,
                    range = 72f..220f,
                    unit = "dp",
                    theme = theme,
                    onValueChange = { onCalibrationChange(calibration.copy(idleWidthDp = it)) }
                )
                CalibrationSlider(
                    label = "Tinggi Kapsul Idle",
                    value = calibration.idleHeightDp,
                    range = 24f..50f,
                    unit = "dp",
                    theme = theme,
                    onValueChange = { onCalibrationChange(calibration.copy(idleHeightDp = it)) }
                )
            }

            // 6c. Panduan Gesture Dynamic Island
            GlassCard(theme = theme) {
                Text(
                    text = "Gesture Dynamic Island",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "• Tap singkat: Buka aplikasi sumber / Dashboard\n• Tahan (Long-press): Expand panel besar (Dashboard / Notifikasi)\n• Geser atas: Tutup / sembunyikan sementara\n• Geser kiri/kanan: Pindah mode (Notif ↔ Musik ↔ Timer)\n• Tap luar panel: Tutup otomatis",
                    color = Color(0xFFD0DBFF),
                    fontSize = 11.2.sp,
                    lineHeight = 17.sp
                )
            }

            // 7. Filter Notifikasi per Aplikasi
            GlassCard(theme = theme) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Filter Notifikasi per Aplikasi",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${(launcherApps.size - blockedPackages.size).coerceAtLeast(0)}/${launcherApps.size}",
                        color = theme.glow,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = "Matikan sakelar untuk menyembunyikan notifikasi aplikasi. Disimpan lokal saja.",
                    color = Color(0xFFBFCBFF),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 3.dp, bottom = 10.dp)
                )

                // Dark glass search field
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, theme.glassBorder.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Cari aplikasi...",
                            color = Color.White.copy(alpha = 0.45f),
                            fontSize = 12.5.sp
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 12.5.sp),
                        cursorBrush = SolidColor(theme.glow),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(10.dp))

                if (filteredApps.isEmpty()) {
                    Text(
                        text = if (launcherApps.isEmpty()) "Tidak ditemukan aplikasi peluncur." else "Tidak ada hasil untuk \"$searchQuery\".",
                        color = Color(0xFFBFCBFF),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(modifier = Modifier.height(260.dp)) {
                        items(filteredApps, key = { it.packageName }) { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = app.label,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.packageName,
                                        color = Color(0xFF9FB0EA),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Switch(
                                    checked = app.packageName !in blockedPackages,
                                    onCheckedChange = { allowed -> onPackageBlockedChange(app, !allowed) },
                                    colors = nexaSwitchColors(theme)
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Nexa (Vision Offline) · Dibangun ulang dengan Kotlin tanpa iklan, tanpa paywall, & 100% lokal.",
                color = Color(0xFF9FB0EA),
                fontSize = 10.5.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp)
            )
        }
    }
}

@Composable
private fun GlassCard(theme: NexaThemeSpec, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        theme.glassSurface.copy(alpha = 0.72f),
                        Color.Black.copy(alpha = 0.34f)
                    )
                )
            )
            .border(1.dp, theme.glassBorder.copy(alpha = 0.48f), RoundedCornerShape(22.dp))
            .padding(16.dp)
    ) {
        content()
    }
}

@Composable
private fun FeaturePillar(
    modifier: Modifier,
    iconRes: Int,
    title: String,
    subtitle: String,
    theme: NexaThemeSpec
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(theme.glassSurface.copy(alpha = 0.55f))
            .border(1.dp, theme.glassBorder.copy(alpha = 0.38f), RoundedCornerShape(18.dp))
            .padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = title,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = title,
            color = Color.White,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            color = Color(0xFFBFCBFF),
            fontSize = 8.8.sp,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun StatusPill(label: String, positive: Boolean, theme: NexaThemeSpec) {
    val bg = if (positive) Color(0x3334D399) else theme.accentSoft
    val border = if (positive) Color(0x8834D399) else theme.glassBorder.copy(alpha = 0.5f)
    val fg = if (positive) Color(0xFF6EE7B7) else Color.White
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (positive) Color(0xFF34D399) else theme.glow)
        )
        Spacer(Modifier.width(5.dp))
        Text(text = label, color = fg, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GradientButton(
    text: String,
    theme: NexaThemeSpec,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.horizontalGradient(listOf(theme.accentStart, theme.accentEnd)))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GlassButton(
    text: String,
    theme: NexaThemeSpec,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .border(1.dp, theme.glassBorder.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    actionText: String,
    granted: Boolean,
    theme: NexaThemeSpec,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(text = title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = Color(0xFFBFCBFF), fontSize = 10.5.sp)
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (granted) Color(0x3334D399)
                    else theme.accentSoft
                )
                .border(
                    1.dp,
                    if (granted) Color(0x6634D399) else theme.glassBorder.copy(alpha = 0.5f),
                    RoundedCornerShape(12.dp)
                )
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = actionText,
                color = if (granted) Color(0xFF6EE7B7) else Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    theme: NexaThemeSpec,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(text = title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = Color(0xFFBFCBFF), fontSize = 10.5.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = nexaSwitchColors(theme)
        )
    }
}

@Composable
private fun GlassDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.08f))
    )
}

@Composable
private fun nexaSwitchColors(theme: NexaThemeSpec) = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = theme.accentStart,
    uncheckedThumbColor = Color(0xFFBFCBFF),
    uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
    uncheckedBorderColor = Color.White.copy(alpha = 0.25f)
)

@Composable
private fun PresetChip(
    modifier: Modifier,
    label: String,
    selected: Boolean,
    theme: NexaThemeSpec,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) Brush.horizontalGradient(listOf(theme.accentStart, theme.accentEnd))
                else Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.09f), Color.White.copy(alpha = 0.05f)))
            )
            .border(
                1.dp,
                if (selected) Color.White.copy(alpha = 0.5f) else theme.glassBorder.copy(alpha = 0.35f),
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color(0xFFD0DBFF),
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
private fun CalibrationSlider(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    unit: String,
    theme: NexaThemeSpec,
    onValueChange: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, color = Color(0xFFD0DBFF), fontSize = 11.5.sp)
            Text(
                text = "${if (value > 0 && range.start < 0f) "+" else ""}$value $unit",
                color = theme.glow,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = theme.accentStart,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )
    }
}

