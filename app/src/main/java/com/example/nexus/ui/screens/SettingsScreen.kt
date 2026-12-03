package com.example.nexus.ui.screens

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.nexus.core.input.SwitchButton
import com.example.nexus.data.GlobalSettings
import com.example.ui.theme.NexusCrimson
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TextSecondary

@Composable
fun SettingsScreen(
  settings: GlobalSettings,
  cachedShadersCount: Int,
  keyBindings: Map<Int, SwitchButton>,
  onUpdateSettings: ((GlobalSettings) -> GlobalSettings) -> Unit,
  onClearShaderCache: () -> Unit,
  onSwapFaceButtons: () -> Unit,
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
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text("Entry-Level Hardware & GPU Optimizations", style = MaterialTheme.typography.titleLarge)

          Text("Default Adaptive Resolution Scale", style = MaterialTheme.typography.labelLarge)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.5f to "0.5x (540p)", 0.75f to "0.75x (720p)", 1.0f to "1.0x Native").forEach { (scale, label) ->
              FilterChip(
                selected = settings.defaultResolutionScale == scale,
                onClick = { onUpdateSettings { it.copy(defaultResolutionScale = scale) } },
                label = { Text(label) },
                modifier = Modifier.testTag("res_scale_$scale"),
              )
            }
          }

          Text("Frame Pacing Limit", style = MaterialTheme.typography.labelLarge)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(30, 45, 60).forEach { fps ->
              FilterChip(
                selected = settings.targetFpsLimit == fps,
                onClick = { onUpdateSettings { it.copy(targetFpsLimit = fps) } },
                label = { Text("$fps FPS") },
              )
            }
          }

          SettingToggle(
            title = "Asynchronous Shader Compilation",
            subtitle = "Translate Maxwell shaders on background worker threads to prevent Mali/Adreno stutters",
            checked = settings.asyncShaderCompile,
            testTag = "toggle_async_shader",
          ) { v -> onUpdateSettings { it.copy(asyncShaderCompile = v) } }

          SettingToggle(
            title = "Disk SPIR-V & Pipeline Cache",
            subtitle = "Persist compiled shader modules ($cachedShadersCount cached on disk)",
            checked = settings.pipelineCacheEnabled,
            testTag = "toggle_pipeline_cache",
          ) { v -> onUpdateSettings { it.copy(pipelineCacheEnabled = v) } }

          SettingToggle(
            title = "Thermal-Aware Scaling",
            subtitle = "Automatically lower resolution and FPS cap on Android PowerManager thermal alerts",
            checked = settings.thermalAdaptiveThrottle,
            testTag = "toggle_thermal",
          ) { v -> onUpdateSettings { it.copy(thermalAdaptiveThrottle = v) } }

          SettingToggle(
            title = "48 kHz Stereo Audio Output",
            subtitle = "Enable audout:u Android AudioTrack PCM playback",
            checked = settings.audioEnabled,
            testTag = "toggle_audio",
          ) { v -> onUpdateSettings { it.copy(audioEnabled = v) } }

          OutlinedButton(
            onClick = onClearShaderCache,
            modifier = Modifier.fillMaxWidth().testTag("clear_shader_cache_button"),
            border = BorderStroke(1.dp, NexusCrimson.copy(alpha = 0.6f)),
          ) {
            Text("Clear Disk Shader Cache ($cachedShadersCount .spv)", color = NexusCrimson)
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianOutline),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Controller & Touch Overlay", style = MaterialTheme.typography.titleLarge)

          SettingToggle(
            title = "Show Virtual Touch Controls",
            subtitle = "Render multi-touch Joy-Con/Pro overlay in the Runtime screen",
            checked = settings.showTouchOverlay,
            testTag = "toggle_touch_overlay",
          ) { v -> onUpdateSettings { it.copy(showTouchOverlay = v) } }

          Text("Overlay Opacity: ${(settings.touchOverlayOpacity * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
          Slider(
            value = settings.touchOverlayOpacity,
            onValueChange = { v -> onUpdateSettings { it.copy(touchOverlayOpacity = v) } },
            valueRange = 0.3f..1.0f,
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Physical Gamepad Face Layout", style = MaterialTheme.typography.bodyLarge)
              val aMapsTo = keyBindings[KeyEvent.KEYCODE_BUTTON_B]?.label ?: "A"
              Text("Xbox B -> Switch $aMapsTo (tap to swap Nintendo/Xbox layout)", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
            Spacer(Modifier.width(8.dp))
            Button(
              onClick = onSwapFaceButtons,
              modifier = Modifier.testTag("swap_controller_layout_button"),
              colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = Color(0xFF001A24)),
            ) {
              Text("Swap A/B")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SettingToggle(
  title: String,
  subtitle: String,
  checked: Boolean,
  testTag: String,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(testTag),
    )
  }
}
