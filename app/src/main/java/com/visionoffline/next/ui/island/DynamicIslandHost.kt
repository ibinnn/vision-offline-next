package com.visionoffline.next.ui.island

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.visionoffline.next.R
import com.visionoffline.next.dashboard.CalendarHelper
import com.visionoffline.next.dashboard.DeviceStatusHelper
import com.visionoffline.next.dashboard.QuickTileHelper
import com.visionoffline.next.notification.NotificationEvent
import com.visionoffline.next.notification.NotificationEventStore
import com.visionoffline.next.notification.NotificationKind
import com.visionoffline.next.theme.NexaThemeSpec
import com.visionoffline.next.theme.NexaThemes
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.sin

enum class NexaPreviewMode(val label: String) {
    IDLE("Idle"),
    NOTIF("WhatsApp"),
    MEDIA("Musik"),
    TIMER("Timer"),
    DASHBOARD("Dashboard"),
    STACKED("Stacked")
}

/**
 * Interactive in-app Nexa Dynamic Island showcase mirroring all 6 states from the design:
 * Idle State, Notifikasi WhatsApp, Music Player, Timer & Stopwatch, Nexa Dashboard,
 * and Notifikasi Stacked. Displays live NotificationEventStore data when present or
 * crisp sample previews otherwise.
 */
@Composable
fun DynamicIslandHost(
    modifier: Modifier = Modifier,
    theme: NexaThemeSpec = NexaThemes.AuroraBlue,
    animationsEnabled: Boolean = true,
    showIdleIcon: Boolean = true,
    onIslandClick: (NotificationEvent) -> Unit = {}
) {
    val context = LocalContext.current
    var activeNotifs by remember { mutableStateOf(NotificationEventStore.activeSnapshot()) }
    var selectedMode by remember { mutableStateOf(NexaPreviewMode.DASHBOARD) }
    var demoPlaying by remember { mutableStateOf(true) }
    var demoTimerRunning by remember { mutableStateOf(true) }
    var demoTimerSeconds by remember { mutableIntStateOf(24 * 60 + 17) }

    DisposableEffect(Unit) {
        activeNotifs = NotificationEventStore.activeSnapshot()
        val observer = NotificationEventStore.Observer {
            activeNotifs = NotificationEventStore.activeSnapshot()
        }
        NotificationEventStore.addObserver(observer)
        onDispose { NotificationEventStore.removeObserver(observer) }
    }

    LaunchedEffect(selectedMode, demoTimerRunning) {
        while (selectedMode == NexaPreviewMode.TIMER && demoTimerRunning) {
            delay(1_000L)
            demoTimerSeconds = (demoTimerSeconds + 1) % (24 * 3600)
        }
    }

    val liveStandard = activeNotifs.lastOrNull {
        it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS
    }
    val liveMedia = activeNotifs.lastOrNull { it.kind == NotificationKind.MEDIA }
    val liveTimer = activeNotifs.lastOrNull { it.kind == NotificationKind.TIMER }
    val realStacked = activeNotifs.filter {
        it.kind == NotificationKind.STANDARD || it.kind == NotificationKind.PROGRESS
    }.asReversed()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Glass phone-top stage simulating wallpaper behind Dynamic Island
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            theme.backgroundTop,
                            theme.backgroundMid,
                            theme.accentStart.copy(alpha = 0.45f),
                            theme.backgroundBottom
                        )
                    )
                )
                .border(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            theme.glassBorder,
                            Color.White.copy(alpha = 0.14f),
                            theme.accentEnd.copy(alpha = 0.4f)
                        )
                    ),
                    RoundedCornerShape(26.dp)
                )
                .padding(horizontal = 14.dp, vertical = 14.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            // Decorative ambient glow orbs
            Canvas(modifier = Modifier.matchParentSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(theme.glow.copy(alpha = 0.30f), Color.Transparent),
                        center = Offset(size.width * 0.2f, size.height * 0.2f),
                        radius = size.width * 0.55f
                    ),
                    radius = size.width * 0.55f,
                    center = Offset(size.width * 0.2f, size.height * 0.2f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(theme.accentEnd.copy(alpha = 0.26f), Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.85f),
                        radius = size.width * 0.5f
                    ),
                    radius = size.width * 0.5f,
                    center = Offset(size.width * 0.85f, size.height * 0.85f)
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val deviceStatus = remember(selectedMode) { DeviceStatusHelper.snapshot(context) }
                // Simulated mini status bar header
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = deviceStatus.clockText,
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${deviceStatus.batteryPercent}%${if (deviceStatus.isCharging) " ⚡" else ""}",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                AnimatedContent(
                    targetState = selectedMode,
                    transitionSpec = {
                        if (animationsEnabled) {
                            (fadeIn(tween(180)) + scaleIn(initialScale = 0.93f, animationSpec = spring(stiffness = 460f))) togetherWith
                                fadeOut(tween(130)) using
                                SizeTransform(clip = false)
                        } else {
                            fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                        }
                    },
                    label = "nexa_island_preview"
                ) { mode ->
                    when (mode) {
                        NexaPreviewMode.IDLE -> PreviewIdlePill(theme, showIdleIcon) {
                            selectedMode = NexaPreviewMode.DASHBOARD
                        }
                        NexaPreviewMode.NOTIF -> PreviewNotifPill(theme, liveStandard) {
                            liveStandard?.let(onIslandClick)
                            selectedMode = NexaPreviewMode.STACKED
                        }
                        NexaPreviewMode.MEDIA -> PreviewMediaPill(
                            theme = theme,
                            event = liveMedia,
                            isPlaying = liveMedia?.isPlaying ?: demoPlaying,
                            animationsEnabled = animationsEnabled,
                            onTogglePlay = {
                                if (liveMedia?.primaryActionIntent != null) {
                                    runCatching { liveMedia.primaryActionIntent.send() }
                                } else {
                                    demoPlaying = !demoPlaying
                                }
                            }
                        )
                        NexaPreviewMode.TIMER -> PreviewTimerPill(
                            theme = theme,
                            event = liveTimer,
                            demoSeconds = demoTimerSeconds,
                            isRunning = demoTimerRunning,
                            onToggle = {
                                if (liveTimer?.primaryActionIntent != null) {
                                    runCatching { liveTimer.primaryActionIntent.send() }
                                } else {
                                    demoTimerRunning = !demoTimerRunning
                                }
                            }
                        )
                        NexaPreviewMode.DASHBOARD -> PreviewDashboardPanel(
                            theme = theme,
                            onSwitchToStacked = { selectedMode = NexaPreviewMode.STACKED }
                        )
                        NexaPreviewMode.STACKED -> PreviewStackedPanel(
                            theme = theme,
                            realItems = realStacked,
                            onClearAll = { NotificationEventStore.requestDismissAll() },
                            onSwitchToDashboard = { selectedMode = NexaPreviewMode.DASHBOARD }
                        )
                    }
                }

                // Caption matching mockup cards
                val caption = when (selectedMode) {
                    NexaPreviewMode.IDLE -> "Idle State · Ringkas & Elegan"
                    NexaPreviewMode.NOTIF -> "Notifikasi · Prioritas & Detail Lengkap"
                    NexaPreviewMode.MEDIA -> "Music Player · Kontrol Cepat & Visualizer"
                    NexaPreviewMode.TIMER -> "Timer & Stopwatch · Pantau Waktu Praktis"
                    NexaPreviewMode.DASHBOARD -> "Nexa Dashboard · Lebih Luas & Powerful"
                    NexaPreviewMode.STACKED -> "Notifikasi Stacked · Rapi & Interaktif"
                }
                Text(
                    text = caption,
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.28f))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        // Mode switcher chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NexaPreviewMode.entries.forEach { mode ->
                val selected = mode == selectedMode
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (selected) {
                                Brush.horizontalGradient(listOf(theme.accentStart, theme.accentEnd))
                            } else {
                                Brush.horizontalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.08f),
                                        Color.White.copy(alpha = 0.05f)
                                    )
                                )
                            }
                        )
                        .border(
                            1.dp,
                            if (selected) Color.White.copy(alpha = 0.45f) else theme.glassBorder.copy(alpha = 0.35f),
                            RoundedCornerShape(50)
                        )
                        .clickable { selectedMode = mode }
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = mode.label,
                        color = if (selected) Color.White else Color.White.copy(alpha = 0.75f),
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewIdlePill(theme: NexaThemeSpec, showIcon: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(152.dp)
            .height(38.dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0xF2080A14))
            .border(1.dp, theme.glassBorder.copy(alpha = 0.4f), RoundedCornerShape(50))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (showIcon) {
            Image(
                painter = painterResource(R.drawable.ic_nexa_sparkle),
                contentDescription = "Nexa Idle",
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
private fun PreviewNotifPill(
    theme: NexaThemeSpec,
    event: NotificationEvent?,
    onClick: () -> Unit
) {
    val title = event?.title?.takeIf { it.isNotBlank() } ?: "Rizky"
    val body = event?.text?.takeIf { it.isNotBlank() } ?: "Oke, sampai nanti ya!"
    val count = event?.messageCount?.coerceAtLeast(1) ?: 2

    Row(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .clip(RoundedCornerShape(50))
            .background(
                Brush.horizontalGradient(listOf(Color(0xF00B0E1E), Color(0xF0131938)))
            )
            .border(1.dp, theme.glassBorder.copy(alpha = 0.55f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.ic_chat_badge),
            contentDescription = null,
            modifier = Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = body,
                color = Color(0xFFBFCBFF),
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(theme.accentStart, theme.accentEnd)))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = count.toString(),
                color = Color.White,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold
            )
            Image(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

@Composable
private fun PreviewMediaPill(
    theme: NexaThemeSpec,
    event: NotificationEvent?,
    isPlaying: Boolean,
    animationsEnabled: Boolean,
    onTogglePlay: () -> Unit
) {
    val song = event?.title?.takeIf { it.isNotBlank() } ?: "Better Together"
    val artist = event?.mediaArtist ?: event?.text ?: "Sabrina Carpenter"

    Row(
        modifier = Modifier
            .fillMaxWidth(0.95f)
            .clip(RoundedCornerShape(50))
            .background(
                Brush.horizontalGradient(listOf(Color(0xF00B0E1E), Color(0xF018153A)))
            )
            .border(1.dp, theme.glassBorder.copy(alpha = 0.55f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.ic_music),
            contentDescription = null,
            modifier = Modifier.size(26.dp)
        )
        Spacer(Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song,
                color = Color.White,
                fontSize = 11.8.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = artist,
                color = Color(0xFFBFCBFF),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        ComposeEqualizer(theme = theme, isPlaying = isPlaying && animationsEnabled)
        Spacer(Modifier.width(9.dp))
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.18f))
                .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                .clickable(onClick = onTogglePlay),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = "Play/Pause",
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun ComposeEqualizer(theme: NexaThemeSpec, isPlaying: Boolean) {
    val infinite = rememberInfiniteTransition(label = "eq")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 6.2831855f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "eq_phase"
    )
    Canvas(modifier = Modifier.size(width = 26.dp, height = 18.dp)) {
        val bars = 5
        val gap = 2.dp.toPx()
        val w = (size.width - gap * (bars - 1)) / bars
        val brush = Brush.verticalGradient(listOf(theme.glow, theme.accentEnd))
        for (i in 0 until bars) {
            val frac = if (isPlaying) {
                (0.28f + ((sin(phase + i * 1.15f) + 1f) / 2f) * 0.72f)
            } else {
                listOf(0.28f, 0.45f, 0.55f, 0.4f, 0.25f)[i]
            }
            val h = (size.height * frac).coerceAtLeast(w)
            drawRoundRect(
                brush = brush,
                topLeft = Offset(i * (w + gap), (size.height - h) / 2f),
                size = Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2f, w / 2f)
            )
        }
    }
}

@Composable
private fun PreviewTimerPill(
    theme: NexaThemeSpec,
    event: NotificationEvent?,
    demoSeconds: Int,
    isRunning: Boolean,
    onToggle: () -> Unit
) {
    val display = if (event != null && event.chronometerBase > 0L) {
        DeviceStatusHelper.formatChronometer(event.chronometerBase, event.chronometerCountDown)
    } else {
        val h = demoSeconds / 3600
        val m = (demoSeconds % 3600) / 60
        val s = demoSeconds % 60
        String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    Row(
        modifier = Modifier
            .width(230.dp)
            .clip(RoundedCornerShape(50))
            .background(Color(0xF00B0E1E))
            .border(1.dp, theme.glassBorder.copy(alpha = 0.55f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color(0x33FFB347))
                .border(1.dp, Color(0x88FFB347), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_timer),
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = display,
            color = Color(0xFFFFC466),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.16f))
                .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(if (isRunning) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = "Pause/Resume",
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun PreviewDashboardPanel(
    theme: NexaThemeSpec,
    onSwitchToStacked: () -> Unit
) {
    val context = LocalContext.current
    val status = remember { DeviceStatusHelper.snapshot(context) }
    val event = remember { CalendarHelper.nextEvent(context) }
    var dndActive by remember { mutableStateOf(QuickTileHelper.isDndActive(context)) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black.copy(alpha = 0.32f))
            .border(1.dp, theme.glassBorder.copy(alpha = 0.6f), RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Mascot + greeting + clock/date/battery
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.ic_nexa_mascot),
                contentDescription = "Nexa Mascot",
                modifier = Modifier.size(48.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = status.greeting,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${status.subtitle} ✨",
                    color = Color(0xFFD0DBFF),
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = status.clockText,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = status.dateText,
                    color = Color(0xFFC5D0F5),
                    fontSize = 10.sp
                )
                Text(
                    text = "${status.batteryPercent}%${if (status.isCharging) " ⚡" else ""}",
                    color = theme.glow,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // 4 Quick Tiles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DashboardTile(
                modifier = Modifier.weight(1f),
                iconRes = R.drawable.ic_tile_dnd,
                label = "DND",
                theme = theme,
                active = dndActive
            ) {
                dndActive = QuickTileHelper.toggleDnd(context)
            }
            DashboardTile(
                modifier = Modifier.weight(1f),
                iconRes = R.drawable.ic_tile_record,
                label = "Rekam\nLayar",
                theme = theme
            ) { QuickTileHelper.openScreenRecordShortcut(context) }
            DashboardTile(
                modifier = Modifier.weight(1f),
                iconRes = R.drawable.ic_tile_screenshot,
                label = "Screenshot",
                theme = theme
            ) { QuickTileHelper.openScreenshotShortcut(context) }
            DashboardTile(
                modifier = Modifier.weight(1f),
                iconRes = R.drawable.ic_tile_hotspot,
                label = "Hotspot",
                theme = theme
            ) { QuickTileHelper.openHotspotSettings(context) }
        }

        // Upcoming event card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.12f))
                .border(1.dp, theme.glassBorder.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                .clickable { QuickTileHelper.openCalendarApp(context) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(theme.accentStart.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_calendar),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Acara Mendatang",
                    color = Color(0xFFBFCBFF),
                    fontSize = 9.5.sp
                )
                Text(
                    text = if (event.isRealEvent) event.title else "Meeting Project Nexa",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (event.isRealEvent) event.timeLabel else "Hari ini · 14.00 WIB",
                    color = Color(0xFFD0DBFF),
                    fontSize = 10.sp
                )
            }
            Image(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        }

        // Page indicator dots (tap switches to Stacked Notifications)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onSwitchToStacked),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 16.dp, height = 5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White)
            )
            Spacer(Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.4f))
            )
        }
    }
}

@Composable
private fun DashboardTile(
    modifier: Modifier,
    iconRes: Int,
    label: String,
    theme: NexaThemeSpec,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .height(68.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (active) {
                    Brush.linearGradient(listOf(theme.accentStart, theme.accentEnd))
                } else {
                    Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.07f))
                    )
                }
            )
            .border(
                1.dp,
                if (active) Color.White.copy(alpha = 0.55f) else theme.glassBorder.copy(alpha = 0.4f),
                RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = label,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 9.5.sp,
            lineHeight = 11.sp,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
    }
}

@Composable
private fun PreviewStackedPanel(
    theme: NexaThemeSpec,
    realItems: List<NotificationEvent>,
    onClearAll: () -> Unit,
    onSwitchToDashboard: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black.copy(alpha = 0.32f))
            .border(1.dp, theme.glassBorder.copy(alpha = 0.6f), RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (realItems.isNotEmpty()) {
            realItems.take(3).forEach { item ->
                StackedRow(
                    theme = theme,
                    iconRes = if (item.kind == NotificationKind.PROGRESS) R.drawable.ic_download else R.drawable.ic_chat_badge,
                    title = item.title?.takeIf { it.isNotBlank() } ?: item.packageName,
                    subtitle = item.text?.takeIf { it.isNotBlank() } ?: item.packageName,
                    timeText = DeviceStatusHelper.formatRelativeTime(item.postedAt),
                    progressPercent = item.progressPercent.takeIf { it >= 0 }
                )
            }
        } else {
            StackedRow(
                theme = theme,
                iconRes = R.drawable.ic_chat_badge,
                title = "Rizky",
                subtitle = "Oke, sampai nanti ya!",
                timeText = "now",
                progressPercent = null
            )
            StackedRow(
                theme = theme,
                iconRes = R.drawable.ic_social_badge,
                title = "Instagram",
                subtitle = "2 new notifications",
                timeText = "2m",
                progressPercent = null
            )
            StackedRow(
                theme = theme,
                iconRes = R.drawable.ic_download,
                title = "Download",
                subtitle = "File sedang diunduh...",
                timeText = null,
                progressPercent = 72
            )
        }

        // Hapus Semua glass button
        Row(
            modifier = Modifier
                .padding(top = 4.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.14f))
                .border(1.dp, theme.glassBorder.copy(alpha = 0.45f), RoundedCornerShape(50))
                .clickable(onClick = onClearAll)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.ic_trash),
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Hapus Semua",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Page indicator dots
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onSwitchToDashboard),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.4f))
            )
            Spacer(Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .size(width = 16.dp, height = 5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun StackedRow(
    theme: NexaThemeSpec,
    iconRes: Int,
    title: String,
    subtitle: String,
    timeText: String?,
    progressPercent: Int?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .border(1.dp, theme.glassBorder.copy(alpha = 0.38f), RoundedCornerShape(16.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(9.dp))
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = Color(0xFFD0DBFF),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (progressPercent != null) {
            Canvas(modifier = Modifier.size(24.dp)) {
                val stroke = 2.6.dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = 0.25f),
                    style = Stroke(width = stroke)
                )
                drawArc(
                    color = theme.glow,
                    startAngle = -90f,
                    sweepAngle = 360f * (progressPercent / 100f),
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = "$progressPercent%",
                color = Color.White,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (timeText != null) {
                    Text(
                        text = timeText,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 9.5.sp
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(theme.glow)
                )
            }
        }
    }
}
