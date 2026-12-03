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
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.nexus.platform.BenchmarkMetric
import com.example.nexus.platform.DeviceHardwareReport
import com.example.nexus.platform.ThermalSnapshot
import com.example.ui.theme.NexusAmber
import com.example.ui.theme.NexusCrimson
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.NexusEmerald
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextSecondary

@Composable
fun HardwareBenchmarkScreen(
  report: DeviceHardwareReport,
  cpuFreqsKhz: List<Int>,
  thermal: ThermalSnapshot,
  benchmarks: List<BenchmarkMetric>,
  isRunning: Boolean,
  onRunBenchmarks: () -> Unit,
) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianOutline),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Memory, contentDescription = null, tint = NexusCyan)
            Text("Device Silicon & GPU Probe", style = MaterialTheme.typography.titleLarge)
          }
          ProbeLine("Device", report.deviceModel)
          ProbeLine("SoC / Board", report.socChipset)
          ProbeLine("Host ABIs", report.cpuAbis.joinToString(", "))
          ProbeLine(
            "ARM64 Native",
            if (report.isArm64Host) "Yes (arm64-v8a, zero ARM64EC)" else "No (non-ARM64 host)",
            accent = if (report.isArm64Host) NexusEmerald else NexusAmber,
          )
          ProbeLine("CPU Cores", "${report.cpuCoreCount} cores")
          val freqLabel = cpuFreqsKhz.filter { it > 0 }.takeIf { it.isNotEmpty() }
            ?.joinToString(" / ") { "${it / 1000} MHz" } ?: "Restricted by SELinux/sysfs"
          ProbeLine("Max Clocks", freqLabel)
          ProbeLine("Memory", "${report.availableRamMb} MB free / ${report.totalRamMb} MB total")
          ProbeLine("Vulkan Probe", report.vulkanVersionLabel, accent = if (report.vulkanSupported) NexusCyan else NexusAmber)
          ProbeLine("GPU Profile", report.gpuVendorProfile, accent = NexusCyan)
          ProbeLine("Recommended", report.recommendedProfile, accent = NexusEmerald)
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurfaceElevated),
        border = BorderStroke(1.dp, ObsidianOutline),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Icon(Icons.Default.Thermostat, contentDescription = "Thermal sensor status", tint = NexusAmber, modifier = Modifier.size(28.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text("Thermal-Aware Performance", style = MaterialTheme.typography.titleMedium)
            Text(
              "Status: ${thermal.advisory.label} (Scale ${thermal.advisory.scaleMultiplier}x, Max ${thermal.advisory.maxFps} FPS)",
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
            Text(
              "Battery Temp: ${thermal.batteryTempCelsius?.let { "%.1f °C".format(it) } ?: "Unavailable"}",
              style = MaterialTheme.typography.labelSmall,
              color = NexusCyan,
            )
          }
        }
      }
    }

    item {
      Button(
        onClick = onRunBenchmarks,
        enabled = !isRunning,
        modifier = Modifier.fillMaxWidth().testTag("run_benchmarks_button"),
        colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = Color(0xFF001A24)),
      ) {
        if (isRunning) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF001A24))
          Spacer(Modifier.width(8.dp))
          Text("Measuring Real Subsystem Throughput...")
        } else {
          Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(stringResource(R.string.action_run_benchmarks))
        }
      }
    }

    if (benchmarks.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
          border = BorderStroke(1.dp, ObsidianOutline),
        ) {
          Text(
            text = "Tap Run Hardware Benchmarks to measure real AArch64 execution, MMU page bandwidth, LZ4 decompression, AES-128-XTS throughput, and Maxwell-to-SPIR-V translation on this device. No commercial Switch compatibility or FPS is claimed without physical ARM64 testing.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(benchmarks, key = { it.name }) { metric ->
        Card(
          colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
          border = BorderStroke(1.dp, NexusCyan.copy(alpha = 0.4f)),
        ) {
          Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(metric.name, style = MaterialTheme.typography.titleMedium)
              Text(metric.measuredValue, style = MaterialTheme.typography.titleMedium, color = NexusCyan)
            }
            Text(metric.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          }
        }
      }
      item {
        Text(
          text = "Note: Metrics above are real micro-benchmarks measured on this host runtime. Commercial game compatibility & framerate require physical MediaTek/Mali or Adreno ARM64 hardware verification with an NDK Vulkan + Dynarmic JIT build.",
          style = MaterialTheme.typography.labelSmall,
          color = NexusCrimson,
        )
      }
    }
  }
}

@Composable
private fun ProbeLine(label: String, value: String, accent: Color = Color.White) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    Spacer(Modifier.width(12.dp))
    Text(value, style = MaterialTheme.typography.labelSmall, color = accent)
  }
}
