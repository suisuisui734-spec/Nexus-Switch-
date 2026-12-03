package com.example.nexus.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.nexus.core.loader.KeyStore
import com.example.nexus.data.GameEntry
import com.example.nexus.data.PerGameConfig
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
fun LibraryScreen(
  games: List<GameEntry>,
  keySummary: KeyStore.KeyStoreSummary,
  editingConfig: PerGameConfig?,
  onImportGame: () -> Unit,
  onImportKeys: () -> Unit,
  onLaunchGame: (GameEntry) -> Unit,
  onOpenConfig: (String) -> Unit,
  onSaveConfig: (PerGameConfig) -> Unit,
  onCloseConfig: () -> Unit,
  onExportSave: (String) -> Unit,
  onDeleteGame: (GameEntry) -> Unit,
) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // Hero Hardware Header Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
        border = BorderStroke(1.dp, ObsidianOutline),
        shape = MaterialTheme.shapes.large,
      ) {
        Box(modifier = Modifier.fillMaxWidth().height(164.dp)) {
          Image(
            painter = painterResource(id = R.drawable.img_nexus_banner_1796336642265),
            contentDescription = "Nexus Switch hardware architecture banner",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
          )
          Box(
            modifier = Modifier
              .fillMaxSize()
              .background(
                Brush.verticalGradient(
                  listOf(Color.Transparent, ObsidianBg.copy(alpha = 0.72f), ObsidianSurface),
                ),
              ),
          )
          Column(
            modifier = Modifier
              .align(Alignment.BottomStart)
              .padding(16.dp),
          ) {
            Text(
              text = "NEXUS SWITCH",
              style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
              color = Color.White,
            )
            Text(
              text = "Clean-Room ARM64 Horizon & Tegra X1 Emulation Core",
              style = MaterialTheme.typography.bodyMedium,
              color = NexusCyan,
            )
          }
        }
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Button(
            onClick = onImportGame,
            modifier = Modifier.weight(1f).testTag("import_game_button"),
            colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = Color(0xFF001A24)),
          ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_import_game), maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          OutlinedButton(
            onClick = onImportKeys,
            modifier = Modifier.weight(1f).testTag("import_keys_button"),
            border = BorderStroke(1.dp, NexusCrimson.copy(alpha = 0.7f)),
          ) {
            Icon(Icons.Default.Key, contentDescription = null, tint = NexusCrimson, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_import_keys), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }

    // Keystore & Clean-Room Status Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = ObsidianSurfaceElevated),
        border = BorderStroke(1.dp, ObsidianOutline),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.Shield,
            contentDescription = "Legal and key status",
            tint = if (keySummary.hasHeaderKey) NexusEmerald else NexusAmber,
            modifier = Modifier.size(26.dp),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (keySummary.hasHeaderKey) {
                "prod.keys Active (${keySummary.totalKeys} keys, AES-XTS Ready)"
              } else {
                "No prod.keys Imported (NRO Homebrew Ready)"
              },
              style = MaterialTheme.typography.titleMedium,
            )
            Text(
              text = stringResource(R.string.legal_notice_body),
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
          }
        }
      }
    }

    // Section Header
    item {
      Text(
        text = "TITLES & HOMEBREW (${games.size})",
        style = MaterialTheme.typography.labelLarge,
        color = TextSecondary,
        modifier = Modifier.padding(top = 4.dp),
      )
    }

    items(games, key = { it.titleId }) { game ->
      GameLibraryCard(
        game = game,
        onPlay = { onLaunchGame(game) },
        onConfig = { onOpenConfig(game.titleId) },
        onExportSave = { onExportSave(game.titleId) },
        onDelete = { onDeleteGame(game) },
      )
    }
  }

  if (editingConfig != null) {
    PerGameConfigDialog(
      initial = editingConfig,
      onDismiss = onCloseConfig,
      onSave = onSaveConfig,
    )
  }
}

@Composable
private fun GameLibraryCard(
  game: GameEntry,
  onPlay: () -> Unit,
  onConfig: () -> Unit,
  onExportSave: () -> Unit,
  onDelete: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth().testTag("game_card_${game.titleId}"),
    colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
    border = BorderStroke(1.dp, if (game.isBuiltInProbe) NexusCyan.copy(alpha = 0.55f) else ObsidianOutline),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (game.isBuiltInProbe) NexusCyan.copy(alpha = 0.18f) else NexusCrimson.copy(alpha = 0.18f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
              Text(
                text = if (game.isBuiltInProbe) "BUILT-IN AARCH64" else game.format,
                style = MaterialTheme.typography.labelSmall,
                color = if (game.isBuiltInProbe) NexusCyan else NexusCrimson,
              )
            }
            Text(
              text = "v${game.version}",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
            )
          }
          Spacer(Modifier.height(4.dp))
          Text(
            text = game.title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${game.publisher}  •  ID: ${game.titleId}",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(
          onClick = onPlay,
          modifier = Modifier.weight(1f).testTag("play_button_${game.titleId}"),
          colors = ButtonDefaults.buttonColors(containerColor = NexusCyan, contentColor = Color(0xFF001A24)),
        ) {
          Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text("Boot Runtime")
        }
        IconButton(
          onClick = onConfig,
          modifier = Modifier.testTag("config_button_${game.titleId}"),
        ) {
          Icon(Icons.Default.Tune, contentDescription = "Per-game settings", tint = Color.White)
        }
        IconButton(
          onClick = onExportSave,
          modifier = Modifier.testTag("save_export_button_${game.titleId}"),
        ) {
          Icon(Icons.Default.FolderZip, contentDescription = "Export save archive", tint = NexusCyan)
        }
        if (!game.isBuiltInProbe) {
          IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag("delete_game_${game.titleId}"),
          ) {
            Icon(Icons.Default.DeleteOutline, contentDescription = "Remove title", tint = NexusCrimson)
          }
        }
      }
    }
  }
}

@Composable
private fun PerGameConfigDialog(
  initial: PerGameConfig,
  onDismiss: () -> Unit,
  onSave: (PerGameConfig) -> Unit,
) {
  var cfg by remember(initial) { mutableStateOf(initial) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = ObsidianSurfaceElevated,
    title = { Text("Per-Game Profile (${cfg.titleId})", style = MaterialTheme.typography.titleLarge) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Adaptive Resolution Scale", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(0.5f to "0.5x", 0.75f to "0.75x", 1.0f to "1.0x").forEach { (scale, label) ->
            FilterChip(
              selected = cfg.resolutionScale == scale,
              onClick = { cfg = cfg.copy(resolutionScale = scale) },
              label = { Text(label) },
            )
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Async Shader Compilation", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = cfg.asyncShaderCompile, onCheckedChange = { cfg = cfg.copy(asyncShaderCompile = it) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Vulkan Pipeline Cache", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = cfg.pipelineCacheEnabled, onCheckedChange = { cfg = cfg.copy(pipelineCacheEnabled = it) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Thermal-Aware Throttling", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = cfg.thermalThrottleAware, onCheckedChange = { cfg = cfg.copy(thermalThrottleAware = it) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Audio Output (48 kHz)", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = cfg.audioEnabled, onCheckedChange = { cfg = cfg.copy(audioEnabled = it) })
        }
      }
    },
    confirmButton = {
      Button(onClick = { onSave(cfg) }, modifier = Modifier.testTag("save_game_config_button")) {
        Text("Save Profile")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
