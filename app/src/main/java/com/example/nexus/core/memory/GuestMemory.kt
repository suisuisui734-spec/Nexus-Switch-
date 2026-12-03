package com.example.nexus.core.memory

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Nintendo Switch Horizon OS 4 KiB page-backed virtual Memory Management Unit (MMU).
 * Uses sparse page allocation so entry-level Android devices (3-4 GB RAM) only allocate
 * physical host backing for pages actually mapped by guest executables/heap.
 */
class GuestMemory {

  companion object {
    const val PAGE_SIZE = 4096
    const val PAGE_SHIFT = 12
    const val PAGE_MASK = PAGE_SIZE - 1L

    const val PERM_READ = 1 shl 0
    const val PERM_WRITE = 1 shl 1
    const val PERM_EXEC = 1 shl 2
    const val PERM_RW = PERM_READ or PERM_WRITE
    const val PERM_RX = PERM_READ or PERM_EXEC
    const val PERM_RWX = PERM_READ or PERM_WRITE or PERM_EXEC

    // Standard Switch AS39 layout regions
    const val CODE_BASE = 0x0800_0000L
    const val TLS_BASE = 0x1F00_0000L
    const val HEAP_BASE = 0x2000_0000L
    const val FRAMEBUFFER_BASE = 0x6000_0000L
    const val STACK_TOP = 0x7FFF_0000L
    const val STACK_SIZE = 0x0010_0000L // 1 MiB default main thread stack
  }

  enum class MemoryType(val horizonCode: Int) {
    FREE(0x00),
    IO(0x01),
    STATIC(0x02),
    CODE(0x03),
    CODE_DATA(0x04),
    HEAP(0x05),
    SHARED_MEMORY(0x06),
    THREAD_LOCAL(0x0B),
    TRANSFER_MEMORY(0x0C),
    STACK(0x0E),
  }

  data class MemoryRegionInfo(
    val baseAddress: Long,
    val size: Long,
    val type: MemoryType,
    val permissions: Int,
  )

  class MemoryFaultException(
    val address: Long,
    val accessType: String,
    message: String,
  ) : RuntimeException(message)

  private class Page(
    val data: ByteArray,
    var permissions: Int,
    var type: MemoryType,
  )

  private val pages = ConcurrentHashMap<Long, Page>()
  private val codeGeneration = AtomicLong(1L)

  // ARM64 LDXR/STXR single-core/multi-core exclusive reservation tracking
  @Volatile private var exclusiveAddress: Long = -1L
  @Volatile private var exclusiveValid: Boolean = false

  // Telemetry counters
  @Volatile var totalMappedBytes: Long = 0L
    private set
  @Volatile var readCount: Long = 0L
    private set
  @Volatile var writeCount: Long = 0L
    private set

  val currentCodeGeneration: Long
    get() = codeGeneration.get()

  @Synchronized
  fun mapRegion(
    address: Long,
    size: Long,
    permissions: Int,
    type: MemoryType,
  ) {
    require(address >= 0 && (address and PAGE_MASK) == 0L) {
      "Address 0x${address.toString(16)} must be 4 KiB page-aligned"
    }
    require(size >= 0) { "Region size must be non-negative" }
    val alignedSize = alignUpPage(size)
    var offset = 0L
    while (offset < alignedSize) {
      val pageIdx = (address + offset) ushr PAGE_SHIFT
      if (!pages.containsKey(pageIdx)) {
        pages[pageIdx] = Page(ByteArray(PAGE_SIZE), permissions, type)
        totalMappedBytes += PAGE_SIZE
      } else {
        pages[pageIdx]?.let {
          it.permissions = permissions
          it.type = type
        }
      }
      offset += PAGE_SIZE
    }
    if ((permissions and PERM_EXEC) != 0) {
      codeGeneration.incrementAndGet()
    }
  }

  @Synchronized
  fun unmapRegion(address: Long, size: Long) {
    val alignedStart = address and PAGE_MASK.inv()
    val alignedSize = alignUpPage(size)
    var offset = 0L
    while (offset < alignedSize) {
      val pageIdx = (alignedStart + offset) ushr PAGE_SHIFT
      val removed = pages.remove(pageIdx)
      if (removed != null) {
        totalMappedBytes = (totalMappedBytes - PAGE_SIZE).coerceAtLeast(0L)
        if ((removed.permissions and PERM_EXEC) != 0) {
          codeGeneration.incrementAndGet()
        }
      }
      offset += PAGE_SIZE
    }
  }

  @Synchronized
  fun protectRegion(address: Long, size: Long, newPermissions: Int) {
    val alignedStart = address and PAGE_MASK.inv()
    val alignedSize = alignUpPage(size)
    var offset = 0L
    while (offset < alignedSize) {
      val pageIdx = (alignedStart + offset) ushr PAGE_SHIFT
      pages[pageIdx]?.permissions = newPermissions
      offset += PAGE_SIZE
    }
    codeGeneration.incrementAndGet()
  }

  fun queryMemory(address: Long): MemoryRegionInfo {
    val pageIdx = address ushr PAGE_SHIFT
    val targetPage = pages[pageIdx]
    if (targetPage == null) {
      val alignedAddr = pageIdx shl PAGE_SHIFT
      return MemoryRegionInfo(alignedAddr, PAGE_SIZE.toLong(), MemoryType.FREE, 0)
    }
    var startIdx = pageIdx
    while (startIdx > 0) {
      val prev = pages[startIdx - 1] ?: break
      if (prev.type != targetPage.type || prev.permissions != targetPage.permissions) break
      startIdx--
    }
    var endIdx = pageIdx + 1
    while (true) {
      val next = pages[endIdx] ?: break
      if (next.type != targetPage.type || next.permissions != targetPage.permissions) break
      endIdx++
    }
    return MemoryRegionInfo(
      baseAddress = startIdx shl PAGE_SHIFT,
      size = (endIdx - startIdx) shl PAGE_SHIFT,
      type = targetPage.type,
      permissions = targetPage.permissions,
    )
  }

  private fun getPageChecked(address: Long, requiredPerm: Int, opName: String): Page {
    val pageIdx = address ushr PAGE_SHIFT
    val page = pages[pageIdx]
      ?: throw MemoryFaultException(
        address = address,
        accessType = opName,
        message = "Unmapped $opName at guest VA 0x${address.toULong().toString(16)}",
      )
    if ((page.permissions and requiredPerm) != requiredPerm) {
      throw MemoryFaultException(
        address = address,
        accessType = opName,
        message = "Permission fault on $opName at guest VA 0x${address.toULong().toString(16)} (perm=${page.permissions})",
      )
    }
    return page
  }

  fun fetchInstruction32(pc: Long): Int {
    val page = getPageChecked(pc, PERM_EXEC, "EXEC")
    val off = (pc and PAGE_MASK).toInt()
    if (off + 4 > PAGE_SIZE) {
      return read32(pc)
    }
    val d = page.data
    return (d[off].toInt() and 0xFF) or
      ((d[off + 1].toInt() and 0xFF) shl 8) or
      ((d[off + 2].toInt() and 0xFF) shl 16) or
      ((d[off + 3].toInt() and 0xFF) shl 24)
  }

  fun read8(address: Long): Int {
    readCount++
    val page = getPageChecked(address, PERM_READ, "READ8")
    return page.data[(address and PAGE_MASK).toInt()].toInt() and 0xFF
  }

  fun read16(address: Long): Int {
    val off = (address and PAGE_MASK).toInt()
    if (off + 2 <= PAGE_SIZE) {
      readCount++
      val d = getPageChecked(address, PERM_READ, "READ16").data
      return (d[off].toInt() and 0xFF) or ((d[off + 1].toInt() and 0xFF) shl 8)
    }
    return read8(address) or (read8(address + 1) shl 8)
  }

  fun read32(address: Long): Int {
    val off = (address and PAGE_MASK).toInt()
    if (off + 4 <= PAGE_SIZE) {
      readCount++
      val d = getPageChecked(address, PERM_READ, "READ32").data
      return (d[off].toInt() and 0xFF) or
        ((d[off + 1].toInt() and 0xFF) shl 8) or
        ((d[off + 2].toInt() and 0xFF) shl 16) or
        ((d[off + 3].toInt() and 0xFF) shl 24)
    }
    return read16(address) or (read16(address + 2) shl 16)
  }

  fun read64(address: Long): Long {
    val off = (address and PAGE_MASK).toInt()
    if (off + 8 <= PAGE_SIZE) {
      readCount++
      val d = getPageChecked(address, PERM_READ, "READ64").data
      return ByteBuffer.wrap(d, off, 8).order(ByteOrder.LITTLE_ENDIAN).long
    }
    val lo = read32(address).toLong() and 0xFFFF_FFFFL
    val hi = read32(address + 4).toLong() and 0xFFFF_FFFFL
    return lo or (hi shl 32)
  }

  fun write8(address: Long, value: Int) {
    writeCount++
    val page = getPageChecked(address, PERM_WRITE, "WRITE8")
    page.data[(address and PAGE_MASK).toInt()] = (value and 0xFF).toByte()
    invalidateIfExclusive(address)
    if ((page.permissions and PERM_EXEC) != 0) codeGeneration.incrementAndGet()
  }

  fun write16(address: Long, value: Int) {
    val off = (address and PAGE_MASK).toInt()
    if (off + 2 <= PAGE_SIZE) {
      writeCount++
      val page = getPageChecked(address, PERM_WRITE, "WRITE16")
      page.data[off] = (value and 0xFF).toByte()
      page.data[off + 1] = ((value ushr 8) and 0xFF).toByte()
      invalidateIfExclusive(address)
      if ((page.permissions and PERM_EXEC) != 0) codeGeneration.incrementAndGet()
      return
    }
    write8(address, value)
    write8(address + 1, value ushr 8)
  }

  fun write32(address: Long, value: Int) {
    val off = (address and PAGE_MASK).toInt()
    if (off + 4 <= PAGE_SIZE) {
      writeCount++
      val page = getPageChecked(address, PERM_WRITE, "WRITE32")
      val d = page.data
      d[off] = (value and 0xFF).toByte()
      d[off + 1] = ((value ushr 8) and 0xFF).toByte()
      d[off + 2] = ((value ushr 16) and 0xFF).toByte()
      d[off + 3] = ((value ushr 24) and 0xFF).toByte()
      invalidateIfExclusive(address)
      if ((page.permissions and PERM_EXEC) != 0) codeGeneration.incrementAndGet()
      return
    }
    write16(address, value)
    write16(address + 2, value ushr 16)
  }

  fun write64(address: Long, value: Long) {
    val off = (address and PAGE_MASK).toInt()
    if (off + 8 <= PAGE_SIZE) {
      writeCount++
      val page = getPageChecked(address, PERM_WRITE, "WRITE64")
      ByteBuffer.wrap(page.data, off, 8).order(ByteOrder.LITTLE_ENDIAN).putLong(value)
      invalidateIfExclusive(address)
      if ((page.permissions and PERM_EXEC) != 0) codeGeneration.incrementAndGet()
      return
    }
    write32(address, value.toInt())
    write32(address + 4, (value ushr 32).toInt())
  }

  fun writeBytes(address: Long, src: ByteArray, srcOffset: Int = 0, length: Int = src.size) {
    var remaining = length
    var curSrc = srcOffset
    var curAddr = address
    while (remaining > 0) {
      val page = getPageChecked(curAddr, PERM_WRITE, "WRITE_BULK")
      val pageOff = (curAddr and PAGE_MASK).toInt()
      val chunk = minOf(remaining, PAGE_SIZE - pageOff)
      System.arraycopy(src, curSrc, page.data, pageOff, chunk)
      if ((page.permissions and PERM_EXEC) != 0) codeGeneration.incrementAndGet()
      curSrc += chunk
      curAddr += chunk
      remaining -= chunk
    }
    writeCount++
  }

  /**
   * Loader helper to populate code/rodata pages before marking them R-X.
   */
  fun loadSegmentBytes(address: Long, src: ByteArray) {
    var remaining = src.size
    var curSrc = 0
    var curAddr = address
    while (remaining > 0) {
      val pageIdx = curAddr ushr PAGE_SHIFT
      val page = pages[pageIdx]
        ?: throw MemoryFaultException(curAddr, "LOAD", "Unmapped segment load at 0x${curAddr.toString(16)}")
      val pageOff = (curAddr and PAGE_MASK).toInt()
      val chunk = minOf(remaining, PAGE_SIZE - pageOff)
      System.arraycopy(src, curSrc, page.data, pageOff, chunk)
      curSrc += chunk
      curAddr += chunk
      remaining -= chunk
    }
    codeGeneration.incrementAndGet()
  }

  fun readBytes(address: Long, length: Int): ByteArray {
    val out = ByteArray(length)
    var remaining = length
    var curDst = 0
    var curAddr = address
    while (remaining > 0) {
      val page = getPageChecked(curAddr, PERM_READ, "READ_BULK")
      val pageOff = (curAddr and PAGE_MASK).toInt()
      val chunk = minOf(remaining, PAGE_SIZE - pageOff)
      System.arraycopy(page.data, pageOff, out, curDst, chunk)
      curDst += chunk
      curAddr += chunk
      remaining -= chunk
    }
    readCount++
    return out
  }

  fun readCString(address: Long, maxLength: Int = 512): String {
    val bytes = ArrayList<Byte>()
    for (i in 0 until maxLength) {
      val b = read8(address + i)
      if (b == 0) break
      bytes.add(b.toByte())
    }
    return bytes.toByteArray().decodeToString()
  }

  fun setExclusive(address: Long) {
    exclusiveAddress = address and -8L
    exclusiveValid = true
  }

  fun clearExclusive() {
    exclusiveValid = false
  }

  fun tryConsumeExclusive(address: Long): Boolean {
    val match = exclusiveValid && exclusiveAddress == (address and -8L)
    exclusiveValid = false
    return match
  }

  private fun invalidateIfExclusive(address: Long) {
    if (exclusiveValid && exclusiveAddress == (address and -8L)) {
      exclusiveValid = false
    }
  }

  @Synchronized
  fun reset() {
    pages.clear()
    totalMappedBytes = 0L
    readCount = 0L
    writeCount = 0L
    exclusiveValid = false
    codeGeneration.incrementAndGet()
  }

  private fun alignUpPage(size: Long): Long {
    return (size + PAGE_MASK) and PAGE_MASK.inv()
  }
}
