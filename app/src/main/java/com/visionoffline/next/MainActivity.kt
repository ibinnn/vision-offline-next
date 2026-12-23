package com.visionoffline.next

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { VisionOfflineApp() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VisionOfflineApp() {
    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Text("Vision Offline") }) }
        ) { padding ->
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.padding(padding).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Fondasi Vision Offline Next", style = MaterialTheme.typography.headlineSmall)
                    Text("Proyek Android sedang disusun ulang. Fitur akan ditambahkan setelah inventaris dan perilaku aplikasi sumber diverifikasi.")
                    Text("Prioritas: tanpa iklan dan billing, fitur pengguna tetap dipertahankan, serta performa yang ringan.")
                }
            }
        }
    }
}
