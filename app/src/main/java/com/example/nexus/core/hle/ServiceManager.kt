package com.example.nexus.core.hle

import com.example.nexus.core.audio.AudioOutputEngine
import com.example.nexus.core.input.SwitchInputManager
import com.example.nexus.core.kernel.HandleTable
import com.example.nexus.core.kernel.KEvent
import com.example.nexus.core.kernel.KSession
import com.example.nexus.core.memory.GuestMemory
import com.example.nexus.platform.DiagnosticLogger
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * High-Level Emulation (HLE) Horizon OS Service Manager & core IPC service handlers.
 * Routes guest IPC requests to clean-room implementations of sm:, fsp-srv, vi:u, nvdrv, hid, audout:u, am, set:sys, time:u.
 */
class ServiceManager(
  private val handleTable: HandleTable,
  private val audioEngine: AudioOutputEngine,
  private val inputManager: SwitchInputManager,
) {

  companion object {
    const val RESULT_SUCCESS = 0
    const val RESULT_NOT_FOUND = 0x1015
  }

  fun connectToPort(portName: String): Int {
    val session = KSession(portName)
    val handle = handleTable.add(session)
    DiagnosticLogger.info("HLE", "Connected to named port '$portName' -> handle=0x${handle.toString(16)}")
    return handle
  }

  fun handleSyncRequest(sessionHandle: Int, memory: GuestMemory, tlsAddr: Long): Int {
    val session = handleTable.getTyped<KSession>(sessionHandle)
      ?: return 0xF001

    val req = IpcMessage.parseTlsRequest(memory, tlsAddr)

    if (req.type == IpcMessage.TYPE_CLOSE) {
      handleTable.close(sessionHandle)
      return RESULT_SUCCESS
    }

    if (req.type == IpcMessage.TYPE_CONTROL) {
      // Tipc/CMIF Control domain commands (0=ConvertCurrentObjectToDomain, 3=QueryPointerBufferSize)
      IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(0x1000))
      return RESULT_SUCCESS
    }

    when (session.serviceName) {
      "sm:" -> handleSm(req, memory, tlsAddr)
      "fsp-srv" -> handleFsp(req, memory, tlsAddr)
      "vi:u", "vi:m", "vi:s" -> handleVi(req, memory, tlsAddr)
      "nvdrv", "nvdrv:a" -> handleNvdrv(req, memory, tlsAddr)
      "hid" -> handleHid(req, memory, tlsAddr)
      "audout:u" -> handleAudout(req, memory, tlsAddr)
      "am", "appletOE" -> handleAm(req, memory, tlsAddr)
      "time:u", "time:s" -> handleTime(req, memory, tlsAddr)
      else -> {
        DiagnosticLogger.warn("HLE", "Unhandled service '${session.serviceName}' cmd=${req.commandId}")
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
      }
    }
    return RESULT_SUCCESS
  }

  private fun handleSm(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    when (req.commandId) {
      0 -> { // RegisterClient / Initialize
        DiagnosticLogger.info("SM", "sm: Initialize")
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
      }
      1 -> { // GetService
        val nameBytes = if (req.payloadBytes.size >= 24) {
          req.payloadBytes.copyOfRange(16, 24)
        } else ByteArray(8)
        val serviceName = nameBytes.takeWhile { it != 0.toByte() }.toByteArray().decodeToString()
        val newHandle = handleTable.add(KSession(serviceName))
        DiagnosticLogger.info("SM", "sm: GetService('$serviceName') -> handle=0x${newHandle.toString(16)}")
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, moveHandles = intArrayOf(newHandle))
      }
      else -> IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
    }
  }

  private fun handleFsp(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    when (req.commandId) {
      1 -> { // SetCurrentProcess
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
      }
      18, 200 -> { // OpenSdCardFileSystem / OpenSaveDataFileSystem
        val subSession = handleTable.add(KSession("IFileSystem"))
        DiagnosticLogger.info("FS", "fsp-srv: Opened filesystem session -> 0x${subSession.toString(16)}")
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, moveHandles = intArrayOf(subSession))
      }
      else -> IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
    }
  }

  private fun handleVi(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    when (req.commandId) {
      0, 1, 2, 3 -> { // GetDisplayService
        val sub = handleTable.add(KSession("IApplicationDisplayService"))
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, moveHandles = intArrayOf(sub))
      }
      1010 -> { // OpenDisplay ("Default") -> displayId = 1
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(1, 0))
      }
      2020 -> { // OpenLayer -> native window buffer ID
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(1, 0))
      }
      5202 -> { // GetDisplayVsyncEvent
        val evt = handleTable.add(KEvent("VsyncEvent", signaled = true))
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, moveHandles = intArrayOf(evt))
      }
      else -> IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
    }
  }

  private fun handleNvdrv(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    when (req.commandId) {
      0 -> { // Open device -> fd=1, error=0
        DiagnosticLogger.info("NVDRV", "nvdrv: Open device node")
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(1, 0))
      }
      1 -> { // Ioctl -> error=0
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(0))
      }
      4 -> { // QueryEvent
        val evt = handleTable.add(KEvent("NvEvent", signaled = true))
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(0), moveHandles = intArrayOf(evt))
      }
      else -> IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(0))
    }
  }

  private fun handleHid(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    when (req.commandId) {
      0 -> { // CreateAppletResource
        val sub = handleTable.add(KSession("IAppletResource"))
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, moveHandles = intArrayOf(sub))
      }
      else -> {
        val buttons = inputManager.currentState.buttonsMask
        val lx = inputManager.currentState.leftStickX
        val ly = inputManager.currentState.leftStickY
        IpcMessage.writeCmifResponse(
          memory,
          tlsAddr,
          RESULT_SUCCESS,
          intArrayOf(buttons.toInt(), (buttons ushr 32).toInt(), (lx * 32767f).toInt(), (ly * 32767f).toInt()),
        )
      }
    }
  }

  private fun handleAudout(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    when (req.commandId) {
      1 -> { // OpenAudioOut -> sampleRate=48000, channels=2, pcmFormat=INT16(2), state=Started(0)
        val sub = handleTable.add(KSession("IAudioOut"))
        audioEngine.ensureStarted()
        DiagnosticLogger.info("AUDIO", "audout:u OpenAudioOut 48kHz Stereo INT16")
        IpcMessage.writeCmifResponse(
          memory,
          tlsAddr,
          RESULT_SUCCESS,
          intArrayOf(48000, 2, 2, 0),
          moveHandles = intArrayOf(sub),
        )
      }
      else -> IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
    }
  }

  private fun handleAm(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    when (req.commandId) {
      0, 1 -> { // OpenLibraryAppletProxy / GetApplicationFunctions
        val sub = handleTable.add(KSession("IApplicationFunctions"))
        IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, moveHandles = intArrayOf(sub))
      }
      else -> IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS)
    }
  }

  private fun handleTime(req: IpcMessage.ParsedRequest, memory: GuestMemory, tlsAddr: Long) {
    val epochSec = System.currentTimeMillis() / 1000L
    val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(epochSec)
    buf.flip()
    IpcMessage.writeCmifResponse(memory, tlsAddr, RESULT_SUCCESS, intArrayOf(buf.int, buf.int))
  }
}
