package com.example.nexus.core.hle

import com.example.nexus.core.memory.GuestMemory
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Horizon OS HIPC / CMIF IPC message parser & response serializer operating on Thread Local Storage (TLS + 0x00..0x100).
 */
object IpcMessage {

  const val TYPE_CLOSE = 0x2
  const val TYPE_REQUEST = 0x4
  const val TYPE_CONTROL = 0x5
  const val TYPE_REQUEST_WITH_CONTEXT = 0x6

  const val CMIF_IN_MAGIC = 0x49434653 // "SFCI"
  const val CMIF_OUT_MAGIC = 0x4F434653 // "SFCO"

  data class ParsedRequest(
    val type: Int,
    val numX: Int,
    val numA: Int,
    val numB: Int,
    val numW: Int,
    val rawDataWords: Int,
    val hasHandleDesc: Boolean,
    val commandId: Int,
    val payloadBytes: ByteArray,
    val rawHeaderOffset: Long,
  )

  fun parseTlsRequest(memory: GuestMemory, tlsAddr: Long): ParsedRequest {
    val w0 = memory.read32(tlsAddr)
    val w1 = memory.read32(tlsAddr + 4)

    val type = w0 and 0xFFFF
    val numX = (w0 ushr 16) and 0xF
    val numA = (w0 ushr 20) and 0xF
    val numB = (w0 ushr 24) and 0xF
    val numW = (w0 ushr 28) and 0xF

    val rawDataWords = w1 and 0x3FF
    val hasHandleDesc = ((w1 ushr 31) and 1) == 1

    var cursor = tlsAddr + 8L
    if (hasHandleDesc) {
      val hDesc = memory.read32(cursor)
      cursor += 4L
      val sendPid = hDesc and 1
      val numCopy = (hDesc ushr 1) and 0xF
      val numMove = (hDesc ushr 5) and 0xF
      if (sendPid == 1) cursor += 8L
      cursor += (numCopy + numMove) * 4L
    }

    cursor += numX * 8L
    cursor += (numA + numB + numW) * 12L

    // Align to 16 bytes from TLS start for CMIF raw section
    val offsetFromTls = cursor - tlsAddr
    val alignedOffset = (offsetFromTls + 15L) and -16L
    val rawStart = tlsAddr + alignedOffset

    val rawBytes = if (rawDataWords > 0) {
      memory.readBytes(rawStart, rawDataWords * 4)
    } else {
      ByteArray(0)
    }

    var commandId = -1
    if (rawBytes.size >= 16) {
      val bb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
      val magic = bb.int
      if (magic == CMIF_IN_MAGIC) {
        bb.int // version / padding
        commandId = bb.int
      }
    }

    return ParsedRequest(
      type = type,
      numX = numX,
      numA = numA,
      numB = numB,
      numW = numW,
      rawDataWords = rawDataWords,
      hasHandleDesc = hasHandleDesc,
      commandId = commandId,
      payloadBytes = rawBytes,
      rawHeaderOffset = alignedOffset,
    )
  }

  fun writeCmifResponse(
    memory: GuestMemory,
    tlsAddr: Long,
    resultCode: Int,
    extraWords: IntArray = intArrayOf(),
    moveHandles: IntArray = intArrayOf(),
  ) {
    val totalRawWords = 4 + extraWords.size
    val hasHandles = moveHandles.isNotEmpty()
    val w0 = 0 // response header type 0
    val w1 = (totalRawWords and 0x3FF) or (if (hasHandles) (1 shl 31) else 0)
    memory.write32(tlsAddr, w0)
    memory.write32(tlsAddr + 4L, w1)

    var cursor = tlsAddr + 8L
    if (hasHandles) {
      val hDesc = (moveHandles.size and 0xF) shl 5
      memory.write32(cursor, hDesc)
      cursor += 4L
      for (h in moveHandles) {
        memory.write32(cursor, h)
        cursor += 4L
      }
    }

    val alignedOff = ((cursor - tlsAddr) + 15L) and -16L
    val rawStart = tlsAddr + alignedOff
    memory.write32(rawStart, CMIF_OUT_MAGIC)
    memory.write32(rawStart + 4L, 0)
    memory.write32(rawStart + 8L, resultCode)
    memory.write32(rawStart + 12L, 0)
    for (i in extraWords.indices) {
      memory.write32(rawStart + 16L + i * 4L, extraWords[i])
    }
  }
}
