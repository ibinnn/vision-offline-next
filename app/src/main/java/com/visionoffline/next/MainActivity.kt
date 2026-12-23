package com.visionoffline.next

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.visionoffline.next.notification.NotificationPreferences
import com.visionoffline.next.notification.VisionNotificationListener
import com.visionoffline.next.ui.island.DynamicIslandHost

class MainActivity : ComponentActivity() {
    private var hasNotificationAccess by mutableStateOf(false)
    private var notificationsEnabled by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshSettingsState()
        setContent {
            VisionOfflineApp(
                hasNotificationAccess = hasNotificationAccess,
                notificationsEnabled = notificationsEnabled,
                onOpenNotificationSettings = {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                },
                onNotificationsEnabledChange = { enabled ->
                    NotificationPreferences.setEnabled(this, enabled)
                    notificationsEnabled = enabled
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSettingsState()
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
    }
}

@androidx.compose.material3.ExperimentalMaterial3Api
@androidx.compose.runtime.Composable
private fun VisionOfflineApp(
    hasNotificationAccess: Boolean,
    notificationsEnabled: Boolean,
    onOpenNotificationSettings: () -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit
) {
    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Text("Vision Offline") }) }
        ) { padding ->
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .padding(padding)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text("Status dan pengaturan", style = MaterialTheme.typography.headlineSmall)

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

                    Text("Dynamic Island", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Pratinjau saat ini tampil di dalam aplikasi. Overlay di atas aplikasi lain akan dibuat pada tahap berikutnya."
                    )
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
