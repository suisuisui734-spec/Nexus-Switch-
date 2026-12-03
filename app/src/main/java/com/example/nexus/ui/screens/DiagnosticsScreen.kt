package com.example.nexus.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.nexus.core.RuntimeTelemetry
import com.example.nexus.platform.DiagnosticLogger
import com.example.ui.theme.NexusAmber
import com.example.ui.theme.NexusCrimson
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextSecondary

@Composable
fun DiagnosticsScreen(
  logs: List<DiagnosticLogger.LogEntry>,
  telemetry: RuntimeTelemetry,
  lastCrashReport: String?,
  onExportLogs: () -> Unit,
  onClearLogs: () -> Unit,
  onClearCrash: () -> Unit,
) {
  var filterLevel by remember { mutableStateOf<DiagnosticLogger.Level?>(null) }
  val filtered = remember(logs, filterLevel) {
    val base = if (filterLevel == null) logs else logs.filter { it.level == filterLevel }
    base.asReversed()
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = onExportLogs,
          modifier = Modifier.weight(1f).testTag("export_logs_button"),
          colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = Color(0xFF001A24)),
        ) {
          Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.action_export_logs))
        }
        OutlinedButton(
          onClick = onClearLogs,
          modifier = Modifier.testTag("clear_logs_button"),
          border = BorderStroke(1.dp, ObsidianOutline),
        ) {
          Icon(Icons.Default.DeleteSweep, contentDescription = "Clear logs", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text("Clear")
        }
      }
    }

    if (!lastCrashReport.isNullOrBlank()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = NexusCrimson.copy(alpha = 0.14f)),
          border = BorderStroke(1.dp, NexusCrimson),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.BugReport, contentDescription = null, tint = NexusCrimson)
                Text("Captured Crash Diagnostic", style = MaterialTheme.typography.titleMedium, color = NexusCrimson)
              }
              TextButton(onClick = onClearCrash) { Text("Dismiss") }
            }
            Text(lastCrashReport.take(600), style = MaterialTheme.typography.labelSmall, color = Color.White)
          }
        }
      }
    }

    if (telemetry.registers.isNotEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = ObsidianSurfaceElevated),
          border = BorderStroke(1.dp, ObsidianOutline),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Guest AArch64 Register Snapshot", style = MaterialTheme.typography.titleMedium, color = NexusCyan)
            telemetry.registers.entries.chunked(2).forEach { pair ->
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                pair.forEach { (reg, hex) ->
                  Text("$reg: $hex", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
              }
            }
          }
        }
      }
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = filterLevel == null,
          onClick = { filterLevel = null },
          label = { Text("ALL (${logs.size})") },
        )
        FilterChip(
          selected = filterLevel == DiagnosticLogger.Level.INFO,
          onClick = { filterLevel = DiagnosticLogger.Level.INFO },
          label = { Text("INFO") },
        )
        FilterChip(
          selected = filterLevel == DiagnosticLogger.Level.WARN,
          onClick = { filterLevel = DiagnosticLogger.Level.WARN },
          label = { Text("WARN") },
        )
        FilterChip(
          selected = filterLevel == DiagnosticLogger.Level.ERROR,
          onClick = { filterLevel = DiagnosticLogger.Level.ERROR },
          label = { Text("ERR") },
        )
      }
    }

    items(filtered) { entry ->
      val color = when (entry.level) {
        DiagnosticLogger.Level.ERROR -> NexusCrimson
        DiagnosticLogger.Level.WARN -> NexusAmber
        DiagnosticLogger.Level.INFO -> NexusCyan
        DiagnosticLogger.Level.DEBUG -> TextSecondary
      }
      Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianOutline),
      ) {
        Text(
          text = entry.formatLine(),
          style = MaterialTheme.typography.labelSmall,
          color = color,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
        )
      }
    }
  }
}
