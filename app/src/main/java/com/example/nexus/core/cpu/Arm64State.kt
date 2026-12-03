package com.example.nexus.core.cpu

/**
 * Architectural state of a single Nintendo Switch ARM Cortex-A57 (AArch64) core.
 */
class Arm64State {
  // General-purpose registers X0..X30
  val x = LongArray(31)

  // Stack Pointer (SP_EL0) & Program Counter (PC)
  var sp: Long = 0L
  var pc: Long = 0L

  // Processor State flags (N, Z, C, V)
  var flagN: Boolean = false
  var flagZ: Boolean = false
  var flagC: Boolean = false
  var flagV: Boolean = false

  // System registers used by Horizon OS / libnx / Switch SDK
  var tpidrEl0: Long = 0L
  var tpidrroEl0: Long = 0L
  val cntfrqEl0: Long = 19_200_000L // Tegra X1 19.2 MHz reference counter

  // 32 x 128-bit SIMD/FP registers (stored as [lo, hi] 64-bit pairs)
  val vLo = LongArray(32)
  val vHi = LongArray(32)

  // Execution status & counters
  var halted: Boolean = false
  var haltReason: String = ""
  var exitCode: Int = 0
  var instructionsExecuted: Long = 0L
  var cyclesExecuted: Long = 0L

  fun readReg(index: Int, zeroIsSp: Boolean = false): Long {
    return if (index == 31) {
      if (zeroIsSp) sp else 0L
    } else {
      x[index]
    }
  }

  fun writeReg(index: Int, value: Long, zeroIsSp: Boolean = false) {
    if (index == 31) {
      if (zeroIsSp) sp = value
    } else {
      x[index] = value
    }
  }

  fun nzcvBits(): Int {
    var v = 0
    if (flagN) v = v or (1 shl 31)
    if (flagZ) v = v or (1 shl 30)
    if (flagC) v = v or (1 shl 29)
    if (flagV) v = v or (1 shl 28)
    return v
  }

  fun checkCondition(cond: Int): Boolean {
    return when (cond and 0xF) {
      0x0 -> flagZ // EQ
      0x1 -> !flagZ // NE
      0x2 -> flagC // CS / HS
      0x3 -> !flagC // CC / LO
      0x4 -> flagN // MI
      0x5 -> !flagN // PL
      0x6 -> flagV // VS
      0x7 -> !flagV // VC
      0x8 -> flagC && !flagZ // HI
      0x9 -> !flagC || flagZ // LS
      0xA -> flagN == flagV // GE
      0xB -> flagN != flagV // LT
      0xC -> !flagZ && (flagN == flagV) // GT
      0xD -> flagZ || (flagN != flagV) // LE
      0xE, 0xF -> true // AL / NV
      else -> false
    }
  }

  fun reset() {
    x.fill(0L)
    vLo.fill(0L)
    vHi.fill(0L)
    sp = 0L
    pc = 0L
    flagN = false
    flagZ = false
    flagC = false
    flagV = false
    tpidrEl0 = 0L
    tpidrroEl0 = 0L
    halted = false
    haltReason = ""
    exitCode = 0
    instructionsExecuted = 0L
    cyclesExecuted = 0L
  }

  fun snapshot(): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    for (i in 0 until 8) {
      map["X$i"] = "0x${x[i].toULong().toString(16).padStart(16, '0')}"
    }
    map["SP"] = "0x${sp.toULong().toString(16).padStart(16, '0')}"
    map["LR"] = "0x${x[30].toULong().toString(16).padStart(16, '0')}"
    map["PC"] = "0x${pc.toULong().toString(16).padStart(16, '0')}"
    map["NZCV"] = buildString {
      append(if (flagN) 'N' else '-')
      append(if (flagZ) 'Z' else '-')
      append(if (flagC) 'C' else '-')
      append(if (flagV) 'V' else '-')
    }
    return map
  }
}
