package com.example.nexus.core.loader

import com.example.nexus.core.memory.GuestMemory
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Clean-room AArch64 NRO0 builder that emits a genuine, self-contained Switch-format
 * NRO0 homebrew test binary containing real ARM64 machine code and NACP metadata.
 * Used to verify CPU decoding, basic-block caching, memory mapping, Horizon SVCs,
 * and framebuffer presentation without any proprietary assets.
 */
object CleanRoomHomebrewBuilder {

  const val DEMO_FB_WIDTH = 256
  const val DEMO_FB_HEIGHT = 144

  fun buildAArch64DemoNro(): ByteArray {
    val code = ArrayList<Int>()

    // Emit helpers for AArch64 encodings
    fun b(wordOffset: Int) = 0x14000000 or (wordOffset and 0x03FF_FFFF)
    fun movz(rd: Int, imm16: Int, hw: Int = 0, is64: Boolean = true): Int {
      val sf = if (is64) 1 else 0
      return (sf shl 31) or (0b10100101 shl 23) or (hw shl 21) or ((imm16 and 0xFFFF) shl 5) or rd
    }
    fun movk(rd: Int, imm16: Int, hw: Int = 0, is64: Boolean = true): Int {
      val sf = if (is64) 1 else 0
      return (sf shl 31) or (0b11100101 shl 23) or (hw shl 21) or ((imm16 and 0xFFFF) shl 5) or rd
    }
    fun addImm(rd: Int, rn: Int, imm12: Int, is64: Boolean = true): Int {
      val sf = if (is64) 1 else 0
      return (sf shl 31) or (0b00100010 shl 23) or ((imm12 and 0xFFF) shl 10) or (rn shl 5) or rd
    }
    fun subImmS(rd: Int, rn: Int, imm12: Int, is64: Boolean = true): Int {
      val sf = if (is64) 1 else 0
      return (sf shl 31) or (0b11100010 shl 23) or ((imm12 and 0xFFF) shl 10) or (rn shl 5) or rd
    }
    fun addReg(rd: Int, rn: Int, rm: Int, is64: Boolean = true): Int {
      val sf = if (is64) 1 else 0
      return (sf shl 31) or (0b0001011 shl 24) or (rm shl 16) or (rn shl 5) or rd
    }
    fun eorReg(rd: Int, rn: Int, rm: Int, is64: Boolean = false): Int {
      val sf = if (is64) 1 else 0
      return (sf shl 31) or (0b1001010 shl 24) or (rm shl 16) or (rn shl 5) or rd
    }
    fun orrRegLsl(rd: Int, rn: Int, rm: Int, shift: Int, is64: Boolean = false): Int {
      val sf = if (is64) 1 else 0
      return (sf shl 31) or (0b0101010 shl 24) or (rm shl 16) or ((shift and 0x3F) shl 10) or (rn shl 5) or rd
    }
    fun bCond(cond: Int, wordOffset: Int): Int {
      return 0x54000000 or ((wordOffset and 0x7FFFF) shl 5) or (cond and 0xF)
    }
    fun str32PostIdx(rt: Int, rn: Int, imm9: Int): Int {
      // STR Wt, [Xn], #imm9  (size=10, V=0, opc=00, idx=01)
      return 0xB8000400.toInt() or ((imm9 and 0x1FF) shl 12) or (rn shl 5) or rt
    }
    fun adr(rd: Int, byteOffset: Int): Int {
      val immlo = byteOffset and 0x3
      val immhi = (byteOffset ushr 2) and 0x7FFFF
      return (immlo shl 29) or (0b10000 shl 24) or (immhi shl 5) or rd
    }
    fun svc(imm16: Int): Int = 0xD4000001.toInt() or ((imm16 and 0xFFFF) shl 5)

    // Code starts at offset 0x80 (32 words into NRO0).
    // 0: ADR X0, msg (msg will be placed after instructions)
    val adrIdx = code.size
    code.add(0) // placeholder for ADR X0, msg
    val debugMsg = "Nexus AArch64 Kernel Probe Booted OK\u0000".encodeToByteArray()
    code.add(movz(1, debugMsg.size)) // X1 = len
    code.add(svc(0x27)) // OutputDebugString

    // Allocate 2 MiB heap via SVC #0x01 SetHeapSize
    code.add(movz(1, 0x0020, hw = 1)) // X1 = 0x0020_0000 (2 MiB)
    code.add(svc(0x01))

    // Frame counter X15 = 0
    code.add(movz(15, 0))

    // Frame loop start
    val frameLoopIdx = code.size
    // X11 = FRAMEBUFFER_BASE (0x6000_0000)
    code.add(movz(11, (GuestMemory.FRAMEBUFFER_BASE ushr 16).toInt(), hw = 1))
    // X12 = DEMO_FB_HEIGHT (y countdown)
    code.add(movz(12, DEMO_FB_HEIGHT))

    val yLoopIdx = code.size
    code.add(movz(13, DEMO_FB_WIDTH)) // x countdown

    val xLoopIdx = code.size
    // Compute animated RGBA8888 pixel in W14:
    // W5 = X13 + X15 (animated horizontal wave)
    code.add(addReg(5, 13, 15, is64 = false))
    // W6 = W5 EOR W12 (interference pattern)
    code.add(eorReg(6, 5, 12, is64 = false))
    // W14 = 0xFF000000 (opaque alpha)
    code.add(movz(14, 0xFF00, hw = 1, is64 = false))
    // W14 |= (W6 << 16) (blue channel)
    code.add(orrRegLsl(14, 14, 6, 16, is64 = false))
    // W14 |= (W12 << 8) (green channel)
    code.add(orrRegLsl(14, 14, 12, 8, is64 = false))
    // W14 |= W5 (red channel)
    code.add(orrRegLsl(14, 14, 5, 0, is64 = false))
    // STR W14, [X11], #4
    code.add(str32PostIdx(14, 11, 4))
    // SUBS X13, X13, #1; B.NE xLoop
    code.add(subImmS(13, 13, 1, is64 = true))
    val xBranchOff = xLoopIdx - code.size
    code.add(bCond(0x1, xBranchOff)) // B.NE

    // SUBS X12, X12, #1; B.NE yLoop
    code.add(subImmS(12, 12, 1, is64 = true))
    val yBranchOff = yLoopIdx - code.size
    code.add(bCond(0x1, yBranchOff)) // B.NE

    // Present framebuffer via SVC #0xF0(fbAddr, width, height)
    code.add(movz(0, (GuestMemory.FRAMEBUFFER_BASE ushr 16).toInt(), hw = 1))
    code.add(movz(1, DEMO_FB_WIDTH))
    code.add(movz(2, DEMO_FB_HEIGHT))
    code.add(svc(0xF0))

    // Sleep 16ms via SVC #0x0B(16_000_000 ns)
    code.add(movz(0, 0x2400, hw = 0))
    code.add(movk(0, 0x00F4, hw = 1)) // 0x00F4_2400 = 16,000,000 ns
    code.add(svc(0x0B))

    // Increment frame counter X15 += 2 and loop back
    code.add(addImm(15, 15, 2, is64 = true))
    code.add(b(frameLoopIdx - code.size))

    // Patch ADR X0, msg offset (after code instructions, aligned to 4 bytes)
    val msgOffsetBytes = (code.size - adrIdx) * 4
    code[adrIdx] = adr(0, msgOffsetBytes)

    val textBytesSize = ((0x80 + code.size * 4 + debugMsg.size) + 0xFFF) and -0x1000
    val rodataSize = 0x1000
    val dataSize = 0x1000
    val totalNroSize = textBytesSize + rodataSize + dataSize

    // Build NACP (0x4000 bytes) for ASET section
    val nacp = ByteArray(0x4000)
    "Nexus AArch64 Probe".encodeToByteArray().copyInto(nacp, 0)
    "Nexus Clean-Room".encodeToByteArray().copyInto(nacp, 0x200)
    "1.0.0".encodeToByteArray().copyInto(nacp, 0x3060)
    ByteBuffer.wrap(nacp).order(ByteOrder.LITTLE_ENDIAN).putLong(0x3038, 0x0100_0000_0000_9001L)

    val asetSize = 0x38 + nacp.size
    val out = ByteArray(totalNroSize + asetSize)
    val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)

    // NRO0 Header (0x80 bytes)
    bb.putInt(0x00, b(0x80 / 4)) // B +0x80
    bb.putInt(0x10, 0x304F524E) // "NRO0"
    bb.putInt(0x14, 0) // version
    bb.putInt(0x18, totalNroSize)
    bb.putInt(0x20, 0) // text offset
    bb.putInt(0x24, textBytesSize)
    bb.putInt(0x28, textBytesSize) // rodata offset
    bb.putInt(0x2C, rodataSize)
    bb.putInt(0x30, textBytesSize + rodataSize) // data offset
    bb.putInt(0x34, dataSize)
    bb.putInt(0x38, 0x1000) // bss size

    // Write machine code at 0x80
    for (i in code.indices) {
      bb.putInt(0x80 + i * 4, code[i])
    }
    debugMsg.copyInto(out, 0x80 + code.size * 4)

    // Write ASET header at totalNroSize
    bb.putInt(totalNroSize, 0x54455341) // "ASET"
    bb.putInt(totalNroSize + 0x04, 0)
    bb.putLong(totalNroSize + 0x08, 0L) // icon offset
    bb.putLong(totalNroSize + 0x10, 0L) // icon size
    bb.putLong(totalNroSize + 0x18, 0x38L) // nacp offset relative to ASET
    bb.putLong(totalNroSize + 0x20, nacp.size.toLong())
    nacp.copyInto(out, totalNroSize + 0x38)

    return out
  }

  private fun align4(v: Int): Int = (v + 3) and -4
}
