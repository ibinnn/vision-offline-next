package com.visionoffline.next.ui.glance

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CalendarContract
import android.os.BatteryManager
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun GlancePanels() {
    val context = LocalContext.current
    var calendarPage by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(java.time.LocalDateTime.now()) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var calendarAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
    }
    var nextEvent by remember { mutableStateOf<String?>(null) }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        calendarAllowed = granted
        if (granted) nextEvent = readNextEvent(context)
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = java.time.LocalDateTime.now()
            delay(1000)
        }
    }
    LaunchedEffect(calendarAllowed) {
        if (calendarAllowed) nextEvent = readNextEvent(context)
    }

    Column(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF08090D), RoundedCornerShape(34.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!calendarPage) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(now.format(DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.getDefault())), color = Color.White, fontSize = 18.sp)
                    Spacer(Modifier.height(22.dp))
                    Text(now.format(DateTimeFormatter.ofPattern("HH:mm")), color = Color.White, fontSize = 58.sp, fontWeight = FontWeight.Light)
                    val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    val info = ActivityManager.MemoryInfo()
                    memory.getMemoryInfo(info)
                    Text(String.format(Locale.getDefault(), "%.1f GB free", info.availMem / (1024.0 * 1024 * 1024)), color = Color.LightGray, fontSize = 14.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                    val percent = if (level >= 0 && scale > 0) level * 100 / scale else 0
                    Text("🔋 $percent%", color = Color(0xFF54D878), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Text("♿\nAllow", color = Color.LightGray, fontSize = 13.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0xFF292A30), RoundedCornerShape(24.dp))
                    .clickable { if (!calendarAllowed) permissionRequest.launch(Manifest.permission.READ_CALENDAR) else calendarPage = true }
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("▦", color = Color.LightGray, fontSize = 24.sp)
                Spacer(Modifier.width(18.dp))
                Text(if (!calendarAllowed) "Tap to allow calendar access" else nextEvent ?: "No upcoming events", color = Color.LightGray, fontSize = 16.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("🔦", "⛔", "◎", "☾").forEach { item ->
                    Box(Modifier.weight(1f).height(62.dp).background(Color(0xFF30313B), RoundedCornerShape(22.dp)), contentAlignment = Alignment.Center) {
                        Text(item, color = Color.White, fontSize = 24.sp)
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())), color = Color.White, fontSize = 20.sp, modifier = Modifier.weight(1f))
                Text("‹", color = Color.LightGray, fontSize = 32.sp, modifier = Modifier.clickable { month = month.minusMonths(1) }.padding(horizontal = 12.dp))
                Text("›", color = Color.LightGray, fontSize = 32.sp, modifier = Modifier.clickable { month = month.plusMonths(1) }.padding(horizontal = 12.dp))
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("M","T","W","T","F","S","S").forEach { day ->
                    Text(day, color = Color.Gray, modifier = Modifier.weight(1f), fontSize = 13.sp)
                }
            }
            val firstOffset = month.atDay(1).dayOfWeek.value - 1
            val cells = List(firstOffset) { 0 } + (1..month.lengthOfMonth()).toList()
            cells.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEach { day ->
                        Box(Modifier.weight(1f).height(44.dp).clickable(enabled = day > 0) {
                            selectedDate = month.atDay(day)
                        }, contentAlignment = Alignment.Center) {
                            if (day > 0) {
                                val date = month.atDay(day)
                                val selected = date == selectedDate
                                Box(Modifier.size(36.dp).background(if (selected) Color(0xFF1685F8) else Color.Transparent, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                    Text(day.toString(), color = if (selected) Color.White else if (date.dayOfWeek.value >= 6) Color.Gray else Color.White, fontSize = 16.sp)
                                }
                            }
                        }
                    }
                    repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("▦", color = Color(0xFF1685F8), fontSize = 20.sp)
                Spacer(Modifier.width(10.dp))
                Text(if (calendarAllowed) "Agenda ${selectedDate.format(DateTimeFormatter.ofPattern("dd MMM"))}" else "Tap to allow calendar access", color = Color.LightGray)
            }
            if (!calendarAllowed) Button(onClick = { permissionRequest.launch(Manifest.permission.READ_CALENDAR) }) { Text("Izinkan kalender") }
        }
        Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("●", color = if (!calendarPage) Color.White else Color.Gray, modifier = Modifier.clickable { calendarPage = false })
            Text("●", color = if (calendarPage) Color.White else Color.Gray, modifier = Modifier.clickable { calendarPage = true })
        }
    }
}

private fun readNextEvent(context: Context): String? {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
    val nowMillis = System.currentTimeMillis()
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
        appendPath(nowMillis.toString())
        appendPath((nowMillis + 90L * 24 * 60 * 60 * 1000).toString())
    }.build()
    return try {
        val cursor: Cursor? = context.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN),
            "${CalendarContract.Instances.BEGIN} >= ?",
            arrayOf(nowMillis.toString()),
            "${CalendarContract.Instances.BEGIN} ASC"
        )
        cursor?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: Exception) { null }
}
