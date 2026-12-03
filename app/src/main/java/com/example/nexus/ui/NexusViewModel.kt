package com.example.nexus.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.nexus.core.EmulationState
import com.example.nexus.core.SwitchRuntime
import com.example.nexus.core.input.SwitchButton
import com.example.nexus.core.loader.KeyStore
import com.example.nexus.core.loader.SwitchLoaders
import com.example.nexus.data.GameEntry
import com.example.nexus.data.GlobalSettings
import com.example.nexus.data.LibraryRepository
import com.example.nexus.data.NexusDatabase
import com.example.nexus.data.PerGameConfig
import com.example.nexus.data.SettingsRepository
import com.example.nexus.platform.BenchmarkMetric
import com.example.nexus.platform.BenchmarkRunner
import com.example.nexus.platform.DeviceHardwareReport
import com.example.nexus.platform.DiagnosticLogger
import com.example.nexus.platform.HardwareProbe
import com.example.nexus.platform.ThermalPerformanceManager
import com.example.nexus.platform.ThermalSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NexusViewModel(application: Application) : AndroidViewModel(application) {

  private val appContext = application.applicationContext
  private val romCacheDir = File(appContext.filesDir, "roms").apply { mkdirs() }
  private val keyFile = File(appContext.filesDir, "keys/prod.keys").apply { parentFile?.mkdirs() }
  private val saveRootDir = File(appContext.filesDir, "nand/user/save").apply { mkdirs() }
  private val logDir = File(appContext.filesDir, "logs").apply { mkdirs() }
  private val shaderCacheDir = File(appContext.filesDir, "shader_cache").apply { mkdirs() }

  private val db = NexusDatabase.getInstance(appContext)
  private val libraryRepo = LibraryRepository(db.gameDao())
  private val settingsRepo = SettingsRepository(appContext)
  val thermalManager = ThermalPerformanceManager(appContext)

  val runtime = SwitchRuntime(shaderCacheDir = shaderCacheDir)

  val games: StateFlow<List<GameEntry>> = libraryRepo.games
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val globalSettings: StateFlow<GlobalSettings> = settingsRepo.settings
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GlobalSettings())

  val telemetry = runtime.telemetry
  val framebuffer = runtime.framebuffer
  val inputState = runtime.inputManager.state
  val logs = DiagnosticLogger.entries
  val thermalSnapshot: StateFlow<ThermalSnapshot> = thermalManager.snapshot

  private val _hardwareReport = MutableStateFlow(HardwareProbe.inspect(appContext))
  val hardwareReport: StateFlow<DeviceHardwareReport> = _hardwareReport.asStateFlow()

  private val _cpuFreqsKhz = MutableStateFlow(HardwareProbe.readCpuMaxFrequenciesKhz())
  val cpuFreqsKhz: StateFlow<List<Int>> = _cpuFreqsKhz.asStateFlow()

  private val _keySummary = MutableStateFlow(KeyStore.KeyStoreSummary(0, false, 0, 0))
  val keySummary: StateFlow<KeyStore.KeyStoreSummary> = _keySummary.asStateFlow()

  private val _benchmarks = MutableStateFlow<List<BenchmarkMetric>>(emptyList())
  val benchmarks: StateFlow<List<BenchmarkMetric>> = _benchmarks.asStateFlow()

  private val _isRunningBenchmarks = MutableStateFlow(false)
  val isRunningBenchmarks: StateFlow<Boolean> = _isRunningBenchmarks.asStateFlow()

  private val _statusBanner = MutableStateFlow<String?>(null)
  val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

  private val _lastCrashReport = MutableStateFlow<String?>(null)
  val lastCrashReport: StateFlow<String?> = _lastCrashReport.asStateFlow()

  private val _editingGameConfig = MutableStateFlow<PerGameConfig?>(null)
  val editingGameConfig: StateFlow<PerGameConfig?> = _editingGameConfig.asStateFlow()

  init {
    DiagnosticLogger.init(logDir)
    installCrashHandler()
    thermalManager.refreshAndRegister()

    viewModelScope.launch {
      libraryRepo.ensureBuiltInEntry()
      if (keyFile.exists()) {
        val loaded = runtime.keyStore.loadFromFile(keyFile)
        _keySummary.value = runtime.keyStore.summary()
        DiagnosticLogger.info("KEYS", "Loaded $loaded keys from local keystore")
      }
      val crashFile = File(logDir, "last_crash.txt")
      if (crashFile.exists()) {
        _lastCrashReport.value = crashFile.readText()
      }
    }

    // Apply thermal & global settings dynamically to runtime
    viewModelScope.launch {
      globalSettings.collect { cfg ->
        runtime.audioEngine.enabled = cfg.audioEnabled
        applyEffectiveScale(cfg, thermalSnapshot.value)
      }
    }
    viewModelScope.launch {
      thermalSnapshot.collect { therm ->
        applyEffectiveScale(globalSettings.value, therm)
      }
    }
  }

  private fun applyEffectiveScale(cfg: GlobalSettings, therm: ThermalSnapshot) {
    val effectiveScale = if (cfg.thermalAdaptiveThrottle) {
      minOf(cfg.defaultResolutionScale, therm.advisory.scaleMultiplier)
    } else {
      cfg.defaultResolutionScale
    }
    val effectiveFps = if (cfg.thermalAdaptiveThrottle) {
      minOf(cfg.targetFpsLimit, therm.advisory.maxFps)
    } else {
      cfg.targetFpsLimit
    }
    runtime.resolutionScale = effectiveScale
    runtime.targetFpsLimit = effectiveFps
  }

  private fun installCrashHandler() {
    val prev = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      val report = buildString {
        appendLine("Thread: ${thread.name}")
        appendLine("Exception: ${throwable::class.java.name}: ${throwable.message}")
        appendLine(throwable.stackTraceToString())
      }
      runCatching {
        File(logDir, "last_crash.txt").writeText(report)
        DiagnosticLogger.error("CRASH", "Uncaught exception on ${thread.name}: ${throwable.message}")
      }
      prev?.uncaughtException(thread, throwable)
    }
  }

  fun dismissBanner() {
    _statusBanner.value = null
  }

  fun importProdKeys(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        val text = appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
          ?: error("Unable to open selected key file")
        val count = runtime.keyStore.loadFromText(text)
        if (count == 0) error("No valid 16/32-byte hex keys found in file")
        keyFile.writeText(text)
        _keySummary.value = runtime.keyStore.summary()
        DiagnosticLogger.info("KEYS", "Imported $count keys (header_key=${runtime.keyStore.hasHeaderKey})")
        _statusBanner.value = "Imported $count keys successfully"
      }.onFailure { err ->
        DiagnosticLogger.error("KEYS", "Key import failed: ${err.message}")
        _statusBanner.value = "Key import failed: ${err.message}"
      }
    }
  }

  fun importGameUri(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        val displayName = resolveDisplayName(uri) ?: "imported_title.nro"
        val ext = displayName.substringAfterLast('.', "").uppercase()
        val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
          ?: error("Could not read selected file")

        val sanitizedName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val cachedFile = File(romCacheDir, sanitizedName)
        cachedFile.writeBytes(bytes)

        val entry = when {
          ext == "NRO" || bytes.size >= 0x14 && String(bytes, 0x10, 4) == "NRO0" -> {
            val probeMem = com.example.nexus.core.memory.GuestMemory()
            val info = SwitchLoaders.loadNro(bytes, probeMem)
            val titleId = info.nacp?.titleIdHex ?: "NRO_${sanitizedName.hashCode().toUInt().toString(16)}"
            GameEntry(
              titleId = titleId,
              title = info.nacp?.title ?: displayName.substringBeforeLast('.'),
              publisher = info.nacp?.publisher ?: "Homebrew / Local",
              version = info.nacp?.displayVersion ?: "1.0.0",
              format = "NRO",
              uriString = cachedFile.absolutePath,
              fileSizeBytes = bytes.size.toLong(),
            )
          }
          ext == "NSO" || bytes.size >= 4 && String(bytes, 0, 4) == "NSO0" -> {
            GameEntry(
              titleId = "NSO_${sanitizedName.hashCode().toUInt().toString(16)}",
              title = displayName.substringBeforeLast('.'),
              publisher = "NSO0 Executable",
              version = "1.0.0",
              format = "NSO",
              uriString = cachedFile.absolutePath,
              fileSizeBytes = bytes.size.toLong(),
            )
          }
          ext == "NSP" || bytes.size >= 4 && String(bytes, 0, 4) == "PFS0" -> {
            val entries = SwitchLoaders.parsePfs0(bytes)
            val firstNca = entries.firstOrNull { it.name.endsWith(".nca", true) }
            val ncaSummary = if (firstNca != null && firstNca.offset + 0xC00 <= bytes.size) {
              SwitchLoaders.inspectNcaHeader(
                bytes.copyOfRange(firstNca.offset.toInt(), firstNca.offset.toInt() + 0xC00),
                runtime.keyStore,
              )
            } else null
            GameEntry(
              titleId = ncaSummary?.titleIdHex ?: "NSP_${sanitizedName.hashCode().toUInt().toString(16)}",
              title = displayName.substringBeforeLast('.'),
              publisher = "PFS0 (${entries.size} entries)",
              version = if (ncaSummary?.isDecrypted == true) ncaSummary.contentType else "Locked/Encrypted",
              format = "NSP",
              uriString = cachedFile.absolutePath,
              fileSizeBytes = bytes.size.toLong(),
            )
          }
          ext == "XCI" || bytes.size >= 0x104 && String(bytes, 0x100, 4) == "HEAD" -> {
            val entries = SwitchLoaders.parseXciHfs0(bytes)
            GameEntry(
              titleId = "XCI_${sanitizedName.hashCode().toUInt().toString(16)}",
              title = displayName.substringBeforeLast('.'),
              publisher = "HFS0 Cartridge (${entries.size} partitions)",
              version = "1.0.0",
              format = "XCI",
              uriString = cachedFile.absolutePath,
              fileSizeBytes = bytes.size.toLong(),
            )
          }
          else -> error("Unsupported file format: $displayName (supported: .nro, .nso, .nsp, .xci)")
        }

        File(saveRootDir, entry.titleId).mkdirs()
        libraryRepo.saveGame(entry)
        DiagnosticLogger.info("LIBRARY", "Imported '${entry.title}' (${entry.format}, ${entry.fileSizeBytes} bytes)")
        _statusBanner.value = "Added ${entry.title} (${entry.format})"
      }.onFailure { err ->
        DiagnosticLogger.error("LIBRARY", "Import failed: ${err.message}")
        _statusBanner.value = "Import failed: ${err.message}"
      }
    }
  }

  fun launchGame(game: GameEntry, onLaunched: () -> Unit) {
    viewModelScope.launch {
      libraryRepo.markPlayed(game.titleId)
      File(saveRootDir, game.titleId).mkdirs()
      val cfg = db.gameDao().getConfigOnce(game.titleId)
      if (cfg != null) {
        runtime.resolutionScale = cfg.resolutionScale
        runtime.audioEngine.enabled = cfg.audioEnabled
      }

      if (game.isBuiltInProbe) {
        runtime.bootBuiltInHomebrew()
        onLaunched()
        return@launch
      }

      val file = File(game.uriString)
      if (!file.exists()) {
        _statusBanner.value = "Cached file missing for ${game.title}"
        return@launch
      }

      when (game.format) {
        "NRO" -> {
          val bytes = withContext(Dispatchers.IO) { file.readBytes() }
          runtime.bootNroBytes(bytes, titleOverride = game.title)
          onLaunched()
        }
        "NSP", "XCI", "NSO" -> {
          val msg = "${game.format} container parsed (${game.publisher}). Full multi-NCA/Exosphere boot requires decrypted Program NCA ExeFS; use NRO0 binaries for active execution."
          DiagnosticLogger.warn("LOADER", msg)
          _statusBanner.value = msg
        }
        else -> {
          _statusBanner.value = "Unsupported format ${game.format}"
        }
      }
    }
  }

  fun openGameConfig(titleId: String) {
    viewModelScope.launch {
      val cfg = db.gameDao().getConfigOnce(titleId) ?: PerGameConfig(titleId = titleId)
      _editingGameConfig.value = cfg
    }
  }

  fun closeGameConfig() {
    _editingGameConfig.value = null
  }

  fun saveGameConfig(config: PerGameConfig) {
    viewModelScope.launch {
      libraryRepo.saveConfig(config)
      _editingGameConfig.value = null
      DiagnosticLogger.info("CONFIG", "Saved per-game config for ${config.titleId} (scale=${config.resolutionScale}x)")
      _statusBanner.value = "Saved per-game profile"
    }
  }

  fun deleteGame(game: GameEntry) {
    if (game.isBuiltInProbe) return
    viewModelScope.launch(Dispatchers.IO) {
      runCatching { File(game.uriString).delete() }
      libraryRepo.deleteGame(game.titleId)
      _statusBanner.value = "Removed ${game.title}"
    }
  }

  fun exportSaveZip(titleId: String, destUri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        val dir = File(saveRootDir, titleId).apply { mkdirs() }
        val meta = File(dir, "save_meta.txt")
        if (!meta.exists()) meta.writeText("titleId=$titleId\ncreated=${System.currentTimeMillis()}\n")
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
          dir.listFiles()?.forEach { f ->
            if (f.isFile) {
              zos.putNextEntry(ZipEntry(f.name))
              zos.write(f.readBytes())
              zos.closeEntry()
            }
          }
        }
        appContext.contentResolver.openOutputStream(destUri)?.use { it.write(baos.toByteArray()) }
        DiagnosticLogger.info("SAVE", "Exported save archive for $titleId")
        _statusBanner.value = "Save archive exported for $titleId"
      }.onFailure {
        _statusBanner.value = "Save export failed: ${it.message}"
      }
    }
  }

  fun exportDiagnostics(destUri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        val text = buildString {
          appendLine("=== NEXUS SWITCH DIAGNOSTIC REPORT ===")
          appendLine("Device: ${_hardwareReport.value.deviceModel}")
          appendLine("SoC: ${_hardwareReport.value.socChipset}")
          appendLine("ABIs: ${_hardwareReport.value.cpuAbis.joinToString()}")
          appendLine("Vulkan: ${_hardwareReport.value.vulkanVersionLabel}")
          appendLine("GPU Profile: ${_hardwareReport.value.gpuVendorProfile}")
          appendLine("Thermal: ${thermalSnapshot.value.advisory.label}")
          appendLine()
          _lastCrashReport.value?.let {
            appendLine("=== LAST CRASH ===")
            appendLine(it)
            appendLine()
          }
          appendLine("=== RUNTIME LOGS ===")
          appendLine(DiagnosticLogger.dumpAsText())
        }
        appContext.contentResolver.openOutputStream(destUri)?.use { it.write(text.encodeToByteArray()) }
        _statusBanner.value = "Diagnostics exported"
      }.onFailure {
        _statusBanner.value = "Log export failed: ${it.message}"
      }
    }
  }

  fun runBenchmarks() {
    if (_isRunningBenchmarks.value) return
    viewModelScope.launch {
      _isRunningBenchmarks.value = true
      _hardwareReport.value = HardwareProbe.inspect(appContext)
      _cpuFreqsKhz.value = HardwareProbe.readCpuMaxFrequenciesKhz()
      thermalManager.refreshAndRegister()
      val results = BenchmarkRunner.runAll(runtime.shaderTranslator)
      _benchmarks.value = results
      DiagnosticLogger.info("BENCH", "Completed ${results.size} on-device benchmarks")
      _isRunningBenchmarks.value = false
    }
  }

  fun updateSettings(transform: (GlobalSettings) -> GlobalSettings) {
    viewModelScope.launch {
      settingsRepo.updateSettings(transform)
    }
  }

  fun clearShaderCache() {
    runtime.shaderTranslator.clearCache()
    _statusBanner.value = "Shader cache cleared"
  }

  fun clearCrashReport() {
    File(logDir, "last_crash.txt").delete()
    _lastCrashReport.value = null
  }

  fun rebindControllerKey(keyCode: Int, button: SwitchButton) {
    runtime.inputManager.rebindKey(keyCode, button)
    DiagnosticLogger.info("INPUT", "Bound Android keyCode=$keyCode -> ${button.label}")
  }

  private fun resolveDisplayName(uri: Uri): String? {
    return appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
      val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
      if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
    }
  }

  override fun onCleared() {
    super.onCleared()
    runtime.stop()
    thermalManager.unregister()
  }
}
