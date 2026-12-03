package com.example

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.Gamepad
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.nexus.core.input.SwitchButton
import com.example.nexus.ui.NexusViewModel
import com.example.nexus.ui.screens.DiagnosticsScreen
import com.example.nexus.ui.screens.EmulationScreen
import com.example.nexus.ui.screens.HardwareBenchmarkScreen
import com.example.nexus.ui.screens.LibraryScreen
import com.example.nexus.ui.screens.SettingsScreen
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.NexusSwitchTheme
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.TextSecondary

object NexusRoutes {
  const val LIBRARY = "library"
  const val RUNTIME = "runtime"
  const val HARDWARE = "hardware"
  const val DIAGNOSTICS = "diagnostics"
  const val SETTINGS = "settings"
}

private data class NavTab(
  val route: String,
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
)

class MainActivity : ComponentActivity() {

  private val viewModel: NexusViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      NexusSwitchTheme {
        NexusSwitchApp(viewModel = viewModel)
      }
    }
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    if (viewModel.runtime.inputManager.handleKeyEvent(event)) {
      return true
    }
    return super.dispatchKeyEvent(event)
  }

  override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
    if (viewModel.runtime.inputManager.handleMotionEvent(ev)) {
      return true
    }
    return super.dispatchGenericMotionEvent(ev)
  }
}

@Composable
fun NexusSwitchApp(viewModel: NexusViewModel) {
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route ?: NexusRoutes.LIBRARY

  val games by viewModel.games.collectAsStateWithLifecycle()
  val keySummary by viewModel.keySummary.collectAsStateWithLifecycle()
  val editingConfig by viewModel.editingGameConfig.collectAsStateWithLifecycle()
  val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
  val framebuffer by viewModel.framebuffer.collectAsStateWithLifecycle()
  val inputState by viewModel.inputState.collectAsStateWithLifecycle()
  val logs by viewModel.logs.collectAsStateWithLifecycle()
  val thermal by viewModel.thermalSnapshot.collectAsStateWithLifecycle()
  val hardwareReport by viewModel.hardwareReport.collectAsStateWithLifecycle()
  val cpuFreqs by viewModel.cpuFreqsKhz.collectAsStateWithLifecycle()
  val benchmarks by viewModel.benchmarks.collectAsStateWithLifecycle()
  val isRunningBenchmarks by viewModel.isRunningBenchmarks.collectAsStateWithLifecycle()
  val settings by viewModel.globalSettings.collectAsStateWithLifecycle()
  val lastCrash by viewModel.lastCrashReport.collectAsStateWithLifecycle()
  val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(statusBanner) {
    val msg = statusBanner
    if (msg != null) {
      snackbarHostState.showSnackbar(msg)
      viewModel.dismissBanner()
    }
  }

  var pendingSaveTitleId by remember { mutableStateOf<String?>(null) }

  val gamePickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.importGameUri(it) }
  }

  val keyPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.importProdKeys(it) }
  }

  val exportLogsLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("text/plain"),
  ) { uri ->
    uri?.let { viewModel.exportDiagnostics(it) }
  }

  val exportSaveLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/zip"),
  ) { uri ->
    val tid = pendingSaveTitleId
    if (uri != null && tid != null) {
      viewModel.exportSaveZip(tid, uri)
    }
    pendingSaveTitleId = null
  }

  val tabs = remember {
    listOf(
      NavTab(NexusRoutes.LIBRARY, R.string.nav_library, Icons.Filled.SportsEsports, Icons.Outlined.SportsEsports, "nav_library"),
      NavTab(NexusRoutes.RUNTIME, R.string.nav_emulate, Icons.Filled.Gamepad, Icons.Outlined.Gamepad, "nav_runtime"),
      NavTab(NexusRoutes.HARDWARE, R.string.nav_hardware, Icons.Filled.Memory, Icons.Outlined.Memory, "nav_hardware"),
      NavTab(NexusRoutes.DIAGNOSTICS, R.string.nav_diagnostics, Icons.Filled.Terminal, Icons.Outlined.Terminal, "nav_diagnostics"),
      NavTab(NexusRoutes.SETTINGS, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings"),
    )
  }

  fun navigateTo(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    Scaffold(
      containerColor = ObsidianBg,
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(snackbarHostState) },
      bottomBar = {
        if (!useRail) {
          NavigationBar(containerColor = ObsidianSurface) {
            tabs.forEach { tab ->
              val selected = currentRoute == tab.route
              NavigationBarItem(
                selected = selected,
                onClick = { navigateTo(tab.route) },
                modifier = Modifier.testTag(tab.testTag),
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = stringResource(tab.labelRes),
                  )
                },
                label = { Text(stringResource(tab.labelRes)) },
                colors = NavigationBarItemDefaults.colors(
                  selectedIconColor = NexusCyan,
                  selectedTextColor = NexusCyan,
                  indicatorColor = NexusCyan.copy(alpha = 0.16f),
                  unselectedIconColor = TextSecondary,
                  unselectedTextColor = TextSecondary,
                ),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useRail) {
          NavigationRail(containerColor = ObsidianSurface) {
            tabs.forEach { tab ->
              val selected = currentRoute == tab.route
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(tab.route) },
                modifier = Modifier.testTag(tab.testTag),
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = stringResource(tab.labelRes),
                  )
                },
                label = { Text(stringResource(tab.labelRes)) },
                colors = NavigationRailItemDefaults.colors(
                  selectedIconColor = NexusCyan,
                  selectedTextColor = NexusCyan,
                  indicatorColor = NexusCyan.copy(alpha = 0.16f),
                  unselectedIconColor = TextSecondary,
                  unselectedTextColor = TextSecondary,
                ),
              )
            }
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
          NavHost(
            navController = navController,
            startDestination = NexusRoutes.LIBRARY,
          ) {
            composable(NexusRoutes.LIBRARY) {
              LibraryScreen(
                games = games,
                keySummary = keySummary,
                editingConfig = editingConfig,
                onImportGame = { gamePickerLauncher.launch(arrayOf("*/*")) },
                onImportKeys = { keyPickerLauncher.launch(arrayOf("*/*")) },
                onLaunchGame = { game ->
                  viewModel.launchGame(game) {
                    navigateTo(NexusRoutes.RUNTIME)
                  }
                },
                onOpenConfig = { viewModel.openGameConfig(it) },
                onSaveConfig = { viewModel.saveGameConfig(it) },
                onCloseConfig = { viewModel.closeGameConfig() },
                onExportSave = { titleId ->
                  pendingSaveTitleId = titleId
                  exportSaveLauncher.launch("nexus_save_$titleId.zip")
                },
                onDeleteGame = { viewModel.deleteGame(it) },
              )
            }

            composable(NexusRoutes.RUNTIME) {
              EmulationScreen(
                telemetry = telemetry,
                framebuffer = framebuffer,
                inputState = inputState,
                inputManager = viewModel.runtime.inputManager,
                thermal = thermal,
                showTouchOverlay = settings.showTouchOverlay,
                touchOpacity = settings.touchOverlayOpacity,
                onBootDemo = { viewModel.runtime.bootBuiltInHomebrew() },
                onTogglePause = { viewModel.runtime.togglePause() },
                onStop = { viewModel.runtime.stop() },
              )
            }

            composable(NexusRoutes.HARDWARE) {
              HardwareBenchmarkScreen(
                report = hardwareReport,
                cpuFreqsKhz = cpuFreqs,
                thermal = thermal,
                benchmarks = benchmarks,
                isRunning = isRunningBenchmarks,
                onRunBenchmarks = { viewModel.runBenchmarks() },
              )
            }

            composable(NexusRoutes.DIAGNOSTICS) {
              DiagnosticsScreen(
                logs = logs,
                telemetry = telemetry,
                lastCrashReport = lastCrash,
                onExportLogs = { exportLogsLauncher.launch("nexus_diagnostics.txt") },
                onClearLogs = { com.example.nexus.platform.DiagnosticLogger.clear() },
                onClearCrash = { viewModel.clearCrashReport() },
              )
            }

            composable(NexusRoutes.SETTINGS) {
              val bindings = viewModel.runtime.inputManager.getBindings()
              SettingsScreen(
                settings = settings,
                cachedShadersCount = viewModel.runtime.shaderTranslator.cachedDiskShaderCount(),
                keyBindings = bindings,
                onUpdateSettings = { viewModel.updateSettings(it) },
                onClearShaderCache = { viewModel.clearShaderCache() },
                onSwapFaceButtons = {
                  val curB = bindings[KeyEvent.KEYCODE_BUTTON_B]
                  if (curB == SwitchButton.A) {
                    viewModel.rebindControllerKey(KeyEvent.KEYCODE_BUTTON_B, SwitchButton.B)
                    viewModel.rebindControllerKey(KeyEvent.KEYCODE_BUTTON_A, SwitchButton.A)
                  } else {
                    viewModel.rebindControllerKey(KeyEvent.KEYCODE_BUTTON_B, SwitchButton.A)
                    viewModel.rebindControllerKey(KeyEvent.KEYCODE_BUTTON_A, SwitchButton.B)
                  }
                },
              )
            }
          }
        }
      }
    }
  }
}
