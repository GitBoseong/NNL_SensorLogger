package com.example.nll_sensortotext

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.nll_sensortotext.monitoring.MonitoringStore
import com.example.nll_sensortotext.ui.LoggingActivity
import com.example.nll_sensortotext.ui.MonitoringActivity
import com.example.nll_sensortotext.ui.theme.NLL_SensorToTextTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NLL_SensorToTextTheme {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                    ModeSelector(
                        openLogging = { startActivity(Intent(this, LoggingActivity::class.java)) },
                        openMonitoring = { startActivity(Intent(this, MonitoringActivity::class.java)) },
                        openCellularLogging = { startActivity(Intent(this, CellularLoggingActivity::class.java)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeSelector(
    openLogging: () -> Unit,
    openMonitoring: () -> Unit,
    openCellularLogging: () -> Unit
) {
    val state by MonitoringStore.state.collectAsState()
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("NNL", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text("센서 로거", style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
        Text(
            "고정 주기 센서 데이터 수집",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        ModeCard("📱 PDR + RF 데이터 로거", "센서 · GPS · BLE · Wi-Fi RSSI 수집", true, openLogging)
        Spacer(Modifier.height(12.dp))
        ModeCard("📊 로깅 + 실시간 확인", "동일한 CSV와 센서 파형을 함께 확인", false, openMonitoring)
        Spacer(Modifier.height(12.dp))
        ModeCard("📡 Cellular Logging", "기지국 (Cell Info) + GPS 데이터 수집", false, openCellularLogging)
        if (state.isRecording) {
            Spacer(Modifier.height(24.dp))
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(if (state.loggingStarted) "기록 중" else "센서 준비 중", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (state.loggingStarted) state.fileName else state.readinessStatus,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Button(onClick = openMonitoring) { Text("열기") }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ModeCard(title: String, subtitle: String, highlighted: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            if (highlighted) 2.dp else 1.dp,
            if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            Modifier.fillMaxWidth().padding(PaddingValues(20.dp)),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("→", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}