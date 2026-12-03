package com.example.nexus.core.kernel

import com.example.nexus.core.cpu.Arm64State
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Clean-room Horizon OS kernel object hierarchy, handle table, and thread scheduler.
 */
sealed class KObject(val handleName: String) {
  var refCount: Int = 1
}

class KEvent(name: String = "KEvent", @Volatile var signaled: Boolean = false) : KObject(name)

class KSharedMemory(
  val guestAddress: Long,
  val size: Long,
  name: String = "KSharedMemory",
) : KObject(name)

class KTransferMemory(
  val guestAddress: Long,
  val size: Long,
  val permissions: Int,
  name: String = "KTransferMemory",
) : KObject(name)

class KSession(val serviceName: String) : KObject("KSession($serviceName)") {
  @Volatile var closed: Boolean = false
}

enum class ThreadState { READY, RUNNING, WAITING, TERMINATED }

class KThread(
  val threadId: Long,
  val entryPoint: Long,
  val arg: Long,
  val stackTop: Long,
  val priority: Int,
  val coreId: Int,
  val tlsAddress: Long,
) : KObject("KThread($threadId)") {
  val cpuState = Arm64State().apply {
    pc = entryPoint
    sp = stackTop
    x[0] = arg
    tpidrroEl0 = tlsAddress
    tpidrEl0 = tlsAddress
  }
  @Volatile var state: ThreadState = ThreadState.READY
  @Volatile var sleepUntilNanos: Long = 0L
}

/**
 * Per-process Horizon OS handle table (0x0001..0x7FFF, plus pseudo-handles 0xFFFF8000 / 0xFFFF8001).
 */
class HandleTable {
  companion object {
    const val PSEUDO_CURRENT_THREAD = 0xFFFF8000.toInt()
    const val PSEUDO_CURRENT_PROCESS = 0xFFFF8001.toInt()
  }

  private val nextHandle = AtomicInteger(0x100)
  private val table = ConcurrentHashMap<Int, KObject>()

  fun add(obj: KObject): Int {
    val handle = nextHandle.getAndIncrement()
    table[handle] = obj
    return handle
  }

  fun get(handle: Int): KObject? = table[handle]

  inline fun <reified T : KObject> getTyped(handle: Int): T? = get(handle) as? T

  fun close(handle: Int): Boolean {
    val removed = table.remove(handle) ?: return false
    if (removed is KSession) removed.closed = true
    return true
  }

  fun clear() {
    table.clear()
  }

  fun count(): Int = table.size
}

/**
 * Cooperative/time-sliced Horizon thread scheduler across the 3 Switch application cores (0, 1, 2).
 */
class KernelScheduler {
  private val threads = ArrayList<KThread>()
  private var rrIndex = 0
  private val nextTid = AtomicInteger(1)
  private val atomicWaiters = ConcurrentHashMap<Long, MutableList<KThread>>()

  @Synchronized
  fun createThread(
    entryPoint: Long,
    arg: Long,
    stackTop: Long,
    priority: Int,
    coreId: Int,
    tlsAddress: Long,
  ): KThread {
    val tid = nextTid.getAndIncrement().toLong()
    val t = KThread(tid, entryPoint, arg, stackTop, priority, coreId.coerceIn(0, 2), tlsAddress)
    threads.add(t)
    return t
  }

  @Synchronized
  fun nextRunnableThread(nowNanos: Long = System.nanoTime()): KThread? {
    if (threads.isEmpty()) return null
    for (t in threads) {
      if (t.state == ThreadState.WAITING && t.sleepUntilNanos in 1..nowNanos) {
        t.sleepUntilNanos = 0L
        t.state = ThreadState.READY
      }
    }
    val n = threads.size
    for (offset in 0 until n) {
      val idx = (rrIndex + offset) % n
      val candidate = threads[idx]
      if (candidate.state == ThreadState.READY || candidate.state == ThreadState.RUNNING) {
        rrIndex = (idx + 1) % n
        return candidate
      }
    }
    return null
  }

  @Synchronized
  fun parkOnAddress(addr: Long, thread: KThread) {
    thread.state = ThreadState.WAITING
    atomicWaiters.getOrPut(addr) { mutableListOf() }.add(thread)
  }

  @Synchronized
  fun signalAddress(addr: Long, maxWake: Int): Int {
    val list = atomicWaiters[addr] ?: return 0
    var woken = 0
    val iter = list.iterator()
    while (iter.hasNext() && (maxWake <= 0 || woken < maxWake)) {
      val t = iter.next()
      if (t.state == ThreadState.WAITING) {
        t.state = ThreadState.READY
        woken++
      }
      iter.remove()
    }
    if (list.isEmpty()) atomicWaiters.remove(addr)
    return woken
  }

  @Synchronized
  fun activeThreadCount(): Int = threads.count { it.state != ThreadState.TERMINATED }

  @Synchronized
  fun reset() {
    threads.clear()
    atomicWaiters.clear()
    rrIndex = 0
    nextTid.set(1)
  }
}
