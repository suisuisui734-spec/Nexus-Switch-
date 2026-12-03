package com.example.nexus.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.nexus.core.EmulationState
import com.example.nexus.core.RuntimeTelemetry
import com.example.nexus.core.input.HidInputState
import com.example.nexus.core.input.SwitchInputManager
import com.example.nexus.platform.ThermalSnapshot
import com.example.nexus.ui.components.TouchControllerOverlay
import com.example.ui.theme.NexusAmber
import com.example.ui.theme.NexusCrimson
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.NexusEmerald
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceElevated
import com.example.ui.theme.TextSecondary

@Composable
fun EmulationScreen(
  telemetry: RuntimeTelemetry,
  framebuffer: Bitmap?,
  inputState: HidInputState,
  inputManager: SwitchInputManager,
  thermal: ThermalSnapshot,
  showTouchOverlay: Boolean,
  touchOpacity: Float,
  onBootDemo: () -> Unit,
  onTogglePause: () -> Unit,
  onStop: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Live Framebuffer Display Viewport (16:9 Switch Handheld Aspect)
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(16f / 9f)
        .clip(RoundedCornerShape(14.dp))
        .background(Color.Black)
        .border(
          1.5.dp,
          when (telemetry.state) {
            EmulationState.RUNNING -> NexusCyan
            EmulationState.PAUSED -> NexusAmber
            EmulationState.FAULTED -> NexusCrimson
            else -> ObsidianOutline
          },
          RoundedCornerShape(14.dp),
        ),
      contentAlignment = Alignment.Center,
    ) {
      if (framebuffer != null && !framebuffer.isRecycled) {
        Image(
          bitmap = framebuffer.asImageBitmap(),
          contentDescription = "Guest Switch framebuffer output",
          modifier = Modifier.fillMaxSize(),
          contentScale = ContentScale.FillBounds,
          filterQuality = FilterQuality.Low,
        )
      } else {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.padding(20.dp),
        ) {
          Text(
            text = "NO ACTIVE GUEST PROCESS",
            style = MaterialTheme.typography.titleMedium,
            color = TextSecondary,
          )
          Text(
            text = "Boot an imported .nro title from the Library or run the self-contained AArch64 Kernel Probe to verify live CPU, MMU, SVC, and framebuffer execution.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center,
          )
          Button(
            onClick = onBootDemo,
            modifier = Modifier.testTag("runtime_boot_demo_button"),
            colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = Color(0xFF001A24)),
          ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Boot AArch64 Probe")
          }
        }
      }

      // Live Telemetry HUD Pill
      Row(
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(8.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(ObsidianBg.copy(alpha = 0.82f))
          .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        val stateColor = when (telemetry.state) {
          EmulationState.RUNNING -> NexusEmerald
          EmulationState.PAUSED -> NexusAmber
          EmulationState.FAULTED -> NexusCrimson
          else -> TextSecondary
        }
        Text(telemetry.state.name, style = MaterialTheme.typography.labelSmall, color = stateColor)
        Text("%.1f FPS".format(telemetry.measuredFps), style = MaterialTheme.typography.labelSmall, color = NexusCyan)
        Text("%.1f ms".format(telemetry.frameTimeMs), style = MaterialTheme.typography.labelSmall, color = Color.White)
        Text("${telemetry.resolutionScale}x", style = MaterialTheme.typography.labelSmall, color = NexusAmber)
      }
    }

    // Runtime Control Bar
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Button(
        onClick = {
          if (telemetry.state == EmulationState.IDLE || telemetry.state == EmulationState.EXITED || telemetry.state == EmulationState.FAULTED) {
            onBootDemo()
          } else {
            onTogglePause()
          }
        },
        modifier = Modifier.weight(1f).testTag("emulation_pause_resume_button"),
        colors = ButtonDefaults.buttonColors(
          containerColor = if (telemetry.state == EmulationState.RUNNING) NexusAmber else NexusCyan,
          contentColor = Color(0xFF0A0D14),
        ),
      ) {
        Icon(
          imageVector = if (telemetry.state == EmulationState.RUNNING) Icons.Default.Pause else Icons.Default.PlayArrow,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          when (telemetry.state) {
            EmulationState.RUNNING -> "Pause"
            EmulationState.PAUSED -> "Resume"
            else -> "Start Probe"
          },
        )
      }
      OutlinedButton(
        onClick = onStop,
        enabled = telemetry.state != EmulationState.IDLE,
        modifier = Modifier.weight(1f).testTag("emulation_stop_button"),
        border = BorderStroke(1.dp, NexusCrimson.copy(alpha = 0.65f)),
      ) {
        Icon(Icons.Default.Stop, contentDescription = null, tint = NexusCrimson, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Stop", color = Color.White)
      }
    }

    // Live Subsystem Metrics Grid
    Card(
      colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
      border = BorderStroke(1.dp, ObsidianOutline),
    ) {
      Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(telemetry.activeTitle, style = MaterialTheme.typography.titleMedium)
        Text(
          text = "Backend: ${telemetry.cpuBackend}",
          style = MaterialTheme.typography.labelSmall,
          color = NexusCyan,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          MetricCell("Insns", "${telemetry.instructionsExecuted}")
          MetricCell("SVCs", "${telemetry.svcCalls}")
          MetricCell("Cache Hits", "${telemetry.basicBlockHits}")
          MetricCell("Mapped RAM", "%.1f MB".format(telemetry.mappedMemoryMb))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          MetricCell("Thermal", thermal.advisory.label)
          MetricCell("Input", "${inputState.activeDeviceName} (0x${inputState.buttonsMask.toString(16)})")
        }
        telemetry.lastError?.let { err ->
          Text("Fault: $err", style = MaterialTheme.typography.labelSmall, color = NexusCrimson)
        }
      }
    }

    if (showTouchOverlay) {
      Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurfaceElevated.copy(alpha = 0.55f)),
        border = BorderStroke(1.dp, ObsidianOutline),
      ) {
        TouchControllerOverlay(
          inputManager = inputManager,
          opacity = touchOpacity,
        )
      }
    }
  }
}

@Composable
private fun MetricCell(label: String, value: String) {
  Column {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    Text(value, style = MaterialTheme.typography.labelSmall, color = Color.White)
  }
}
