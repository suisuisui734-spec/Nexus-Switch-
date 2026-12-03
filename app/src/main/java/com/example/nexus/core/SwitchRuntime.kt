package com.example.nexus.core

import android.graphics.Bitmap
import com.example.nexus.core.audio.AudioOutputEngine
import com.example.nexus.core.cpu.Arm64Cpu
import com.example.nexus.core.gpu.DisplayPresenter
import com.example.nexus.core.gpu.GpfifoProcessor
import com.example.nexus.core.gpu.MaxwellShaderTranslator
import com.example.nexus.core.hle.ServiceManager
import com.example.nexus.core.input.SwitchInputManager
import com.example.nexus.core.kernel.HandleTable
import com.example.nexus.core.kernel.KernelScheduler
import com.example.nexus.core.kernel.SvcDispatcher
import com.example.nexus.core.kernel.ThreadState
import com.example.nexus.core.loader.CleanRoomHomebrewBuilder
import com.example.nexus.core.loader.KeyStore
import com.example.nexus.core.loader.SwitchLoaders
import com.example.nexus.core.memory.GuestMemory
import com.example.nexus.platform.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

enum class EmulationState { IDLE, RUNNING, PAUSED, FAULTED, EXITED }

data class RuntimeTelemetry(
  val state: EmulationState = EmulationState.IDLE,
  val activeTitle: String = "No title loaded",
  val cpuBackend: String = "AArch64 Decoded Basic-Block Engine",
  val instructionsExecuted: Long = 0L,
  val svcCalls: Long = 0L,
  val basicBlockHits: Long = 0L,
  val basicBlockMisses: Long = 0L,
  val mappedMemoryMb: Double = 0.0,
  val framesPresented: Long = 0L,
  val measuredFps: Double = 0.0,
  val frameTimeMs: Double = 0.0,
  val shadersCached: Int = 0,
  val resolutionScale: Float = 1.0f,
  val lastError: String? = null,
  val registers: Map<String, String> = emptyMap(),
)

/**
 * Top-level Nintendo Switch emulation runtime coordinating CPU, MMU, Horizon OS kernel,
 * GPU command/shader pipeline, audio, and input.
 */
class SwitchRuntime(
  shaderCacheDir: File? = null,
  val keyStore: KeyStore = KeyStore(),
  val inputManager: SwitchInputManager = SwitchInputManager(),
) {
  val memory = GuestMemory()
  val cpu = Arm64Cpu()
  val handleTable = HandleTable()
  val scheduler = KernelScheduler()
  val audioEngine = AudioOutputEngine()
  val serviceManager = ServiceManager(handleTable, audioEngine, inputManager)
  val gpfifo = GpfifoProcessor()
  val shaderTranslator = MaxwellShaderTranslator(shaderCacheDir)
  val displayPresenter = DisplayPresenter()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private var loopJob: Job? = null

  private val _telemetry = MutableStateFlow(RuntimeTelemetry())
  val telemetry: StateFlow<RuntimeTelemetry> = _telemetry.asStateFlow()

  private val _framebuffer = MutableStateFlow<Bitmap?>(null)
  val framebuffer: StateFlow<Bitmap?> = _framebuffer.asStateFlow()

  @Volatile var resolutionScale: Float = 1.0f
  @Volatile var targetFpsLimit: Int = 60

  private var svcDispatcher: SvcDispatcher? = null

  fun bootBuiltInHomebrew() {
    val nroBytes = CleanRoomHomebrewBuilder.buildAArch64DemoNro()
    bootNroBytes(nroBytes, titleOverride = "Nexus AArch64 Probe (Clean-Room NRO0)")
  }

  @Synchronized
  fun bootNroBytes(nroBytes: ByteArray, titleOverride: String? = null) {
    stop()
    resetAllSubsystems()

    runCatching {
      val info = SwitchLoaders.loadNro(nroBytes, memory, GuestMemory.CODE_BASE)
      val title = titleOverride ?: info.nacp?.title ?: "Imported NRO"
      DiagnosticLogger.info(
        "LOADER",
        "Loaded NRO0 '$title' entry=0x${info.entryAddress.toString(16)} text=${info.textSize}B mapped=${info.totalMappedSize}B",
      )

      // Map Stack, TLS, and Framebuffer regions
      memory.mapRegion(
        GuestMemory.STACK_TOP - GuestMemory.STACK_SIZE,
        GuestMemory.STACK_SIZE,
        GuestMemory.PERM_RW,
        GuestMemory.MemoryType.STACK,
      )
      memory.mapRegion(
        GuestMemory.TLS_BASE,
        GuestMemory.PAGE_SIZE.toLong(),
        GuestMemory.PERM_RW,
        GuestMemory.MemoryType.THREAD_LOCAL,
      )
      memory.mapRegion(
        GuestMemory.FRAMEBUFFER_BASE,
        4L * 1024L * 1024L, // 4 MiB linear RGBA8888 FB window
        GuestMemory.PERM_RW,
        GuestMemory.MemoryType.SHARED_MEMORY,
      )

      val mainThread = scheduler.createThread(
        entryPoint = info.entryAddress,
        arg = 0L,
        stackTop = GuestMemory.STACK_TOP - 16L,
        priority = 44,
        coreId = 0,
        tlsAddress = GuestMemory.TLS_BASE,
      )

      val dispatcher = SvcDispatcher(
        memory = memory,
        handleTable = handleTable,
        scheduler = scheduler,
        serviceManager = serviceManager,
        onFramebufferPresent = { fbAddr, w, h ->
          val bmp = displayPresenter.presentRgba8888(memory, fbAddr, w, h, resolutionScale)
          _framebuffer.value = bmp
        },
      )
      svcDispatcher = dispatcher

      _telemetry.value = RuntimeTelemetry(
        state = EmulationState.RUNNING,
        activeTitle = title,
        cpuBackend = cpu.backendName,
        mappedMemoryMb = memory.totalMappedBytes / (1024.0 * 1024.0),
        shadersCached = shaderTranslator.cachedDiskShaderCount(),
        resolutionScale = resolutionScale,
        registers = mainThread.cpuState.snapshot(),
      )

      startExecutionLoop(title, dispatcher)
    }.onFailure { err ->
      DiagnosticLogger.error("BOOT", "Failed to boot NRO0: ${err.message}")
      _telemetry.value = _telemetry.value.copy(
        state = EmulationState.FAULTED,
        lastError = err.message ?: "Unknown boot error",
      )
    }
  }

  private fun startExecutionLoop(title: String, dispatcher: SvcDispatcher) {
    loopJob = scope.launch {
      while (isActive) {
        if (_telemetry.value.state == EmulationState.PAUSED) {
          delay(32)
          continue
        }
        val thread = scheduler.nextRunnableThread()
        if (thread == null) {
          if (scheduler.activeThreadCount() == 0) {
            _telemetry.value = _telemetry.value.copy(
              state = EmulationState.EXITED,
              activeTitle = title,
            )
            break
          }
          delay(4)
          continue
        }

        thread.state = ThreadState.RUNNING
        try {
          cpu.runQuantum(thread.cpuState, memory, maxInstructions = 45_000) { cpuState, svcId ->
            dispatcher.dispatch(cpuState, thread, svcId)
          }
        } catch (fault: GuestMemory.MemoryFaultException) {
          DiagnosticLogger.error("MMU", fault.message ?: "Memory fault")
          thread.cpuState.halted = true
          thread.cpuState.haltReason = fault.message ?: "Memory Fault"
          _telemetry.value = _telemetry.value.copy(
            state = EmulationState.FAULTED,
            lastError = fault.message,
            registers = thread.cpuState.snapshot(),
          )
          break
        }

        if (thread.cpuState.halted) {
          thread.state = ThreadState.TERMINATED
          DiagnosticLogger.info("CPU", "Thread ${thread.threadId} halted: ${thread.cpuState.haltReason}")
        } else if (thread.state == ThreadState.RUNNING) {
          thread.state = ThreadState.READY
        }

        _telemetry.value = RuntimeTelemetry(
          state = if (scheduler.activeThreadCount() == 0) EmulationState.EXITED else _telemetry.value.state,
          activeTitle = title,
          cpuBackend = cpu.backendName,
          instructionsExecuted = thread.cpuState.instructionsExecuted,
          svcCalls = dispatcher.svcCallCount,
          basicBlockHits = cpu.blockCache.cacheHits,
          basicBlockMisses = cpu.blockCache.cacheMisses,
          mappedMemoryMb = memory.totalMappedBytes / (1024.0 * 1024.0),
          framesPresented = displayPresenter.framesPresented,
          measuredFps = displayPresenter.measuredFps,
          frameTimeMs = displayPresenter.lastFrameTimeMs,
          shadersCached = shaderTranslator.cachedDiskShaderCount(),
          resolutionScale = resolutionScale,
          lastError = if (thread.cpuState.exitCode != 0) thread.cpuState.haltReason else null,
          registers = thread.cpuState.snapshot(),
        )

        if (thread.state == ThreadState.WAITING) {
          val minFrameMs = (1000L / targetFpsLimit.coerceIn(15, 60)).coerceAtLeast(1L)
          delay(minFrameMs)
        }
      }
    }
  }

  /**
   * Synchronous single-quantum helper useful for deterministic unit testing without background coroutine loops.
   */
  fun stepQuantumSync(maxInstructions: Int = 100_000): Int {
    val thread = scheduler.nextRunnableThread() ?: return 0
    val dispatcher = svcDispatcher ?: return 0
    return cpu.runQuantum(thread.cpuState, memory, maxInstructions) { st, svcId ->
      dispatcher.dispatch(st, thread, svcId)
    }
  }

  fun togglePause() {
    val cur = _telemetry.value.state
    if (cur == EmulationState.RUNNING) {
      _telemetry.value = _telemetry.value.copy(state = EmulationState.PAUSED)
      DiagnosticLogger.info("SYS", "Emulation paused")
    } else if (cur == EmulationState.PAUSED) {
      _telemetry.value = _telemetry.value.copy(state = EmulationState.RUNNING)
      DiagnosticLogger.info("SYS", "Emulation resumed")
    }
  }

  @Synchronized
  fun stop() {
    loopJob?.cancel()
    loopJob = null
    audioEngine.stopAndRelease()
    _telemetry.value = _telemetry.value.copy(state = EmulationState.IDLE)
  }

  private fun resetAllSubsystems() {
    memory.reset()
    cpu.blockCache.clear()
    handleTable.clear()
    scheduler.reset()
    gpfifo.reset()
    displayPresenter.resetStats()
    _framebuffer.value = null
  }
}
