package com.example.nexus.core.kernel

import com.example.nexus.core.cpu.Arm64State
import com.example.nexus.core.hle.ServiceManager
import com.example.nexus.core.memory.GuestMemory
import com.example.nexus.platform.DiagnosticLogger
import java.security.SecureRandom

/**
 * Horizon OS Supervisor Call (SVC #imm) dispatcher.
 * Handles process, memory, threading, synchronization, IPC, and debug SVCs.
 */
class SvcDispatcher(
  private val memory: GuestMemory,
  private val handleTable: HandleTable,
  private val scheduler: KernelScheduler,
  private val serviceManager: ServiceManager,
  private val programId: Long = 0x0100_0000_0000_1000L,
  private val onFramebufferPresent: ((Long, Int, Int) -> Unit)? = null,
) {

  private val rng = SecureRandom()
  private var currentHeapSize: Long = 0L
  private var nextStackCursor: Long = GuestMemory.STACK_TOP - GuestMemory.STACK_SIZE
  private var nextTlsCursor: Long = GuestMemory.TLS_BASE + 0x1000L

  @Volatile var svcCallCount: Long = 0L
    private set

  fun dispatch(state: Arm64State, thread: KThread, svcId: Int) {
    svcCallCount++
    when (svcId) {
      0x01 -> { // SetHeapSize(out addr, size)
        val requestedSize = state.x[1]
        val alignedSize = (requestedSize + 0x1FFFFFL) and -0x200000L // 2 MiB Horizon alignment
        if (alignedSize > currentHeapSize) {
          memory.mapRegion(
            GuestMemory.HEAP_BASE + currentHeapSize,
            alignedSize - currentHeapSize,
            GuestMemory.PERM_RW,
            GuestMemory.MemoryType.HEAP,
          )
        } else if (alignedSize < currentHeapSize) {
          memory.unmapRegion(
            GuestMemory.HEAP_BASE + alignedSize,
            currentHeapSize - alignedSize,
          )
        }
        currentHeapSize = alignedSize
        state.x[0] = 0L
        state.x[1] = GuestMemory.HEAP_BASE
        DiagnosticLogger.debug("SVC", "SetHeapSize(0x${requestedSize.toString(16)}) -> 0x${GuestMemory.HEAP_BASE.toString(16)}")
      }

      0x03 -> { // SetMemoryAttribute
        state.x[0] = 0L
      }

      0x06 -> { // QueryMemory(out MemoryInfo, out pageInfo, addr)
        val outMemInfo = state.x[0]
        val queryAddr = state.x[2]
        val info = memory.queryMemory(queryAddr)
        memory.write64(outMemInfo, info.baseAddress)
        memory.write64(outMemInfo + 8L, info.size)
        memory.write32(outMemInfo + 16L, info.type.horizonCode)
        memory.write32(outMemInfo + 20L, 0) // attributes
        memory.write32(outMemInfo + 24L, info.permissions)
        memory.write32(outMemInfo + 28L, 0) // ipcRefCount
        memory.write32(outMemInfo + 32L, 0) // deviceRefCount
        memory.write32(outMemInfo + 36L, 0)
        state.x[0] = 0L
        state.x[1] = 0L
      }

      0x07 -> { // ExitProcess
        DiagnosticLogger.info("SVC", "ExitProcess() called cleanly")
        state.halted = true
        state.haltReason = "Guest invoked svcExitProcess"
        state.exitCode = 0
      }

      0x08 -> { // CreateThread(out handle, entry, arg, stackTop, priority, coreId)
        val entry = state.x[1]
        val arg = state.x[2]
        val stackTop = if (state.x[3] != 0L) state.x[3] else {
          val s = nextStackCursor
          memory.mapRegion(s - 0x40000L, 0x40000L, GuestMemory.PERM_RW, GuestMemory.MemoryType.STACK)
          nextStackCursor -= 0x40000L
          s
        }
        val priority = state.x[4].toInt()
        val coreId = state.x[5].toInt()
        val tls = nextTlsCursor
        memory.mapRegion(tls, GuestMemory.PAGE_SIZE.toLong(), GuestMemory.PERM_RW, GuestMemory.MemoryType.THREAD_LOCAL)
        nextTlsCursor += GuestMemory.PAGE_SIZE

        val newThread = scheduler.createThread(entry, arg, stackTop, priority, coreId, tls)
        newThread.state = ThreadState.WAITING // Started via StartThread (0x09)
        val handle = handleTable.add(newThread)
        state.x[0] = 0L
        state.x[1] = handle.toLong()
        DiagnosticLogger.info("SVC", "CreateThread entry=0x${entry.toString(16)} core=$coreId -> handle=0x${handle.toString(16)}")
      }

      0x09 -> { // StartThread(handle)
        val handle = state.x[0].toInt()
        val target = handleTable.getTyped<KThread>(handle)
        if (target != null) {
          target.state = ThreadState.READY
          state.x[0] = 0L
        } else {
          state.x[0] = 0xF001L
        }
      }

      0x0A -> { // ExitThread
        thread.state = ThreadState.TERMINATED
        state.halted = true
        state.haltReason = "Thread ${thread.threadId} exited"
      }

      0x0B -> { // SleepThread(nanos)
        val nanos = state.x[0]
        if (nanos > 0) {
          val clamped = nanos.coerceAtMost(50_000_000L) // cap single sleep quantum to 50ms for UI responsiveness
          thread.sleepUntilNanos = System.nanoTime() + clamped
          thread.state = ThreadState.WAITING
        }
        state.x[0] = 0L
      }

      0x0C -> { // GetThreadPriority(out priority, handle)
        val handle = state.x[1].toInt()
        val target = if (handle == HandleTable.PSEUDO_CURRENT_THREAD) thread else handleTable.getTyped<KThread>(handle)
        if (target != null) {
          state.x[0] = 0L
          state.x[1] = target.priority.toLong()
        } else {
          state.x[0] = 0xF001L
        }
      }

      0x13 -> { // MapSharedMemory(handle, addr, size, perm)
        val handle = state.x[0].toInt()
        val addr = state.x[1]
        val size = state.x[2]
        val perm = state.x[3].toInt()
        val shm = handleTable.getTyped<KSharedMemory>(handle)
        if (shm != null) {
          memory.mapRegion(addr, size, perm, GuestMemory.MemoryType.SHARED_MEMORY)
          state.x[0] = 0L
        } else {
          state.x[0] = 0xF001L
        }
      }

      0x15 -> { // UnmapSharedMemory(handle, addr, size)
        memory.unmapRegion(state.x[1], state.x[2])
        state.x[0] = 0L
      }

      0x18 -> { // WaitSynchronization(out index, handlesPtr, numHandles, timeoutNs)
        state.x[0] = 0L
        state.x[1] = 0L
      }

      0x1A -> state.x[0] = 0L // CancelSynchronization

      0x1B -> { // ArbitrateLock(ownerHandle, mutexAddr, requesterHandle)
        val mutexAddr = state.x[1]
        val cur = memory.read32(mutexAddr)
        if (cur == 0) {
          memory.write32(mutexAddr, state.x[2].toInt())
        } else {
          memory.write32(mutexAddr, cur or 0x40000000)
          scheduler.parkOnAddress(mutexAddr, thread)
        }
        state.x[0] = 0L
      }

      0x1C -> { // ArbitrateUnlock(mutexAddr)
        val mutexAddr = state.x[0]
        val woken = scheduler.signalAddress(mutexAddr, 1)
        memory.write32(mutexAddr, if (woken > 0) 0x40000000 else 0)
        state.x[0] = 0L
      }

      0x1D -> { // WaitProcessWideKeyAtomic(mutexAddr, condVarAddr, threadHandle, timeout)
        val mutexAddr = state.x[0]
        val condAddr = state.x[1]
        scheduler.signalAddress(mutexAddr, 1)
        memory.write32(mutexAddr, 0)
        scheduler.parkOnAddress(condAddr, thread)
        state.x[0] = 0L
      }

      0x1E -> { // SignalProcessWideKey(condVarAddr, count)
        scheduler.signalAddress(state.x[0], state.x[1].toInt())
        state.x[0] = 0L
      }

      0x1F -> { // ConnectToNamedPort(out sessionHandle, namePtr)
        val name = memory.readCString(state.x[1], 32)
        val handle = serviceManager.connectToPort(name)
        state.x[0] = 0L
        state.x[1] = handle.toLong()
      }

      0x21 -> { // SendSyncRequest(sessionHandle)
        val handle = state.x[0].toInt()
        val rc = serviceManager.handleSyncRequest(handle, memory, thread.tlsAddress)
        state.x[0] = rc.toLong()
      }

      0x24 -> { // GetThreadId(out tid, handle)
        val handle = state.x[1].toInt()
        val target = if (handle == HandleTable.PSEUDO_CURRENT_THREAD) thread else handleTable.getTyped<KThread>(handle)
        state.x[0] = if (target != null) 0L else 0xF001L
        state.x[1] = target?.threadId ?: 0L
      }

      0x26 -> { // Break(reason, arg1, arg2)
        DiagnosticLogger.error("SVC", "Guest svcBreak(reason=0x${state.x[0].toString(16)})")
        state.halted = true
        state.haltReason = "svcBreak reason=0x${state.x[0].toString(16)}"
        state.exitCode = -1
      }

      0x27 -> { // OutputDebugString(strPtr, size)
        val size = state.x[1].toInt().coerceIn(0, 1024)
        val text = if (size > 0) memory.readBytes(state.x[0], size).decodeToString() else ""
        DiagnosticLogger.info("GUEST", text.trimEnd('\u0000', '\n'))
        state.x[0] = 0L
      }

      0x29 -> { // GetInfo(out value, infoType, handle, subId)
        val infoType = state.x[1].toInt()
        val value = when (infoType) {
          0 -> 0x7L // CoreMask (cores 0,1,2)
          1 -> 0x0FFFFFFFFFFFFFFFL // PriorityMask
          2 -> 0x1000_0000L // AliasRegionAddress
          3 -> 0x1000_0000L // AliasRegionSize
          4 -> GuestMemory.HEAP_BASE // HeapRegionAddress
          5 -> 0x2000_0000L // HeapRegionSize
          6 -> 0x1_0000_0000L // TotalMemorySize (4 GiB)
          7 -> memory.totalMappedBytes // UsedMemorySize
          8 -> 0L // IdleTickCount
          11 -> rng.nextLong() // RandomEntropy
          12 -> 0x0800_0000L // AddressSpaceBaseAddress
          13 -> 0x7800_0000L // AddressSpaceSize
          14 -> GuestMemory.STACK_TOP - 0x0200_0000L // StackRegionAddress
          15 -> 0x0200_0000L // StackRegionSize
          18 -> programId // ProgramId
          else -> 0L
        }
        state.x[0] = 0L
        state.x[1] = value
      }

      // Custom clean-room Nexus Homebrew Framebuffer Present hypercall (0xF0)
      // Allows self-hosted clean-room AArch64 homebrew binaries to signal frame completion directly.
      0xF0 -> {
        val fbAddr = state.x[0]
        val width = state.x[1].toInt().coerceIn(64, 1920)
        val height = state.x[2].toInt().coerceIn(64, 1080)
        onFramebufferPresent?.invoke(fbAddr, width, height)
        state.x[0] = 0L
      }

      else -> {
        DiagnosticLogger.warn("SVC", "Unimplemented SVC #0x${svcId.toString(16)} at PC=0x${state.pc.toString(16)}")
        state.x[0] = 0xCC01L // NotImplemented
      }
    }
  }
}
