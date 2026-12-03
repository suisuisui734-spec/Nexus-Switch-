package com.example.nexus.core.cpu

import com.example.nexus.core.memory.GuestMemory

/**
 * Abstraction for guest ARM64 CPU execution backends.
 * Active APK uses [Arm64Cpu] (decoded basic-block interpreter).
 * Native NDK builds can attach an ARM64-to-ARM64 Dynarmic JIT backend (never ARM64EC).
 */
interface CpuBackend {
  val backendName: String
  val isNativeJit: Boolean
  fun stepInstruction(state: Arm64State, memory: GuestMemory, svcHandler: (Arm64State, Int) -> Unit)
  fun runQuantum(state: Arm64State, memory: GuestMemory, maxInstructions: Int, svcHandler: (Arm64State, Int) -> Unit): Int
}

/**
 * Clean-room AArch64 CPU execution engine with basic-block caching.
 */
class Arm64Cpu(
  val blockCache: Arm64BasicBlockCache = Arm64BasicBlockCache(),
) : CpuBackend {

  override val backendName: String = "AArch64 Decoded Basic-Block Engine (Kotlin)"
  override val isNativeJit: Boolean = false

  private val startNanos = System.nanoTime()

  override fun stepInstruction(
    state: Arm64State,
    memory: GuestMemory,
    svcHandler: (Arm64State, Int) -> Unit,
  ) {
    if (state.halted) return
    val word = memory.fetchInstruction32(state.pc)
    val insn = Arm64Decoder.decode(word)
    executeInsn(state, memory, insn, svcHandler)
  }

  override fun runQuantum(
    state: Arm64State,
    memory: GuestMemory,
    maxInstructions: Int,
    svcHandler: (Arm64State, Int) -> Unit,
  ): Int {
    var executed = 0
    while (executed < maxInstructions && !state.halted) {
      val block = blockCache.getOrCompileBlock(state.pc, memory)
      for (insn in block.instructions) {
        if (state.halted || executed >= maxInstructions) break
        executeInsn(state, memory, insn, svcHandler)
        executed++
      }
    }
    return executed
  }

  private fun executeInsn(
    s: Arm64State,
    mem: GuestMemory,
    insn: Arm64Decoder.Insn,
    svcHandler: (Arm64State, Int) -> Unit,
  ) {
    val curPc = s.pc
    var nextPc = curPc + 4L

    when (insn) {
      is Arm64Decoder.Nop, is Arm64Decoder.Barrier -> Unit

      is Arm64Decoder.Svc -> {
        s.pc = nextPc
        s.instructionsExecuted++
        s.cyclesExecuted += 4
        svcHandler(s, insn.imm16)
        return
      }

      is Arm64Decoder.Brk -> {
        s.halted = true
        s.haltReason = "Guest BRK #0x${insn.imm16.toString(16)} at 0x${curPc.toULong().toString(16)}"
        s.exitCode = -1
        return
      }

      is Arm64Decoder.MoveWide -> {
        val shifted = insn.imm16 shl insn.shift
        val result = when (insn.opc) {
          0 -> shifted.inv() // MOVN
          2 -> shifted // MOVZ
          3 -> { // MOVK
            val cur = s.readReg(insn.rd)
            val clearMask = (0xFFFFL shl insn.shift).inv()
            (cur and clearMask) or shifted
          }
          else -> 0L
        }
        s.writeReg(insn.rd, maskWidth(result, insn.is64))
      }

      is Arm64Decoder.Adr -> {
        val base = if (insn.isPage) curPc and -4096L else curPc
        s.writeReg(insn.rd, base + insn.offset)
      }

      is Arm64Decoder.AddSubImm -> {
        val lhs = s.readReg(insn.rn, zeroIsSp = true)
        val res = addSub(s, insn.is64, insn.isSub, insn.setFlags, lhs, insn.imm)
        s.writeReg(insn.rd, res, zeroIsSp = !insn.setFlags)
      }

      is Arm64Decoder.AddSubReg -> {
        val lhs = s.readReg(insn.rn)
        val rhsRaw = s.readReg(insn.rm)
        val rhs = applyShift(rhsRaw, insn.is64, insn.shiftType, insn.shiftAmt)
        val res = addSub(s, insn.is64, insn.isSub, insn.setFlags, lhs, rhs)
        s.writeReg(insn.rd, res)
      }

      is Arm64Decoder.LogicalImm -> {
        val lhs = maskWidth(s.readReg(insn.rn), insn.is64)
        val res = evalLogical(s, insn.is64, insn.opc, lhs, insn.imm)
        s.writeReg(insn.rd, res, zeroIsSp = insn.opc != 3)
      }

      is Arm64Decoder.LogicalReg -> {
        val lhs = maskWidth(s.readReg(insn.rn), insn.is64)
        var rhs = applyShift(s.readReg(insn.rm), insn.is64, insn.shiftType, insn.shiftAmt)
        if (insn.invert) rhs = maskWidth(rhs.inv(), insn.is64)
        val res = evalLogical(s, insn.is64, insn.opc, lhs, rhs)
        s.writeReg(insn.rd, res)
      }

      is Arm64Decoder.Bitfield -> {
        val width = if (insn.is64) 64 else 32
        val src = maskWidth(s.readReg(insn.rn), insn.is64)
        val res = evalBitfield(insn.opc, width, src, insn.immr, insn.imms, s.readReg(insn.rd))
        s.writeReg(insn.rd, maskWidth(res, insn.is64))
      }

      is Arm64Decoder.MaddSub -> {
        val rn = s.readReg(insn.rn)
        val rm = s.readReg(insn.rm)
        val ra = s.readReg(insn.ra)
        val prod = rn * rm
        val res = if (insn.isSub) ra - prod else ra + prod
        s.writeReg(insn.rd, maskWidth(res, insn.is64))
      }

      is Arm64Decoder.DataProc2Src -> {
        val rn = s.readReg(insn.rn)
        val rm = s.readReg(insn.rm)
        val width = if (insn.is64) 64 else 32
        val res = when (insn.opcode) {
          2 -> { // UDIV
            if (rm == 0L) 0L
            else if (insn.is64) java.lang.Long.divideUnsigned(rn, rm)
            else Integer.divideUnsigned(rn.toInt(), rm.toInt()).toLong() and 0xFFFF_FFFFL
          }
          3 -> { // SDIV
            if (rm == 0L) 0L
            else if (insn.is64) rn / rm
            else (rn.toInt() / rm.toInt()).toLong() and 0xFFFF_FFFFL
          }
          8 -> applyShift(rn, insn.is64, 0, (rm and (width - 1).toLong()).toInt())
          9 -> applyShift(rn, insn.is64, 1, (rm and (width - 1).toLong()).toInt())
          10 -> applyShift(rn, insn.is64, 2, (rm and (width - 1).toLong()).toInt())
          11 -> applyShift(rn, insn.is64, 3, (rm and (width - 1).toLong()).toInt())
          else -> 0L
        }
        s.writeReg(insn.rd, maskWidth(res, insn.is64))
      }

      is Arm64Decoder.BranchImm -> {
        if (insn.isLink) s.x[30] = nextPc
        nextPc = curPc + insn.offset
      }

      is Arm64Decoder.BranchCond -> {
        if (s.checkCondition(insn.cond)) {
          nextPc = curPc + insn.offset
        }
      }

      is Arm64Decoder.CompareBranch -> {
        val v = maskWidth(s.readReg(insn.rt), insn.is64)
        val take = if (insn.isNonZero) v != 0L else v == 0L
        if (take) nextPc = curPc + insn.offset
      }

      is Arm64Decoder.TestBranch -> {
        val v = s.readReg(insn.rt)
        val bitSet = ((v ushr insn.bitPos) and 1L) == 1L
        if (bitSet == insn.isNonZero) nextPc = curPc + insn.offset
      }

      is Arm64Decoder.BranchReg -> {
        val target = s.readReg(insn.rn)
        if (insn.op == 1) s.x[30] = nextPc // BLR
        if (insn.op == 2 && target == 0L) {
          // RET to LR=0 exits cleanly for top-level homebrew/test entry
          s.halted = true
          s.haltReason = "Guest returned to LR=0"
          s.exitCode = s.x[0].toInt()
          return
        }
        nextPc = target
      }

      is Arm64Decoder.LoadLiteral -> {
        val addr = curPc + insn.offset
        val v = when (insn.sizeBytes) {
          4 -> {
            val w = mem.read32(addr)
            if (insn.isSigned) w.toLong() else w.toLong() and 0xFFFF_FFFFL
          }
          else -> mem.read64(addr)
        }
        s.writeReg(insn.rt, v)
      }

      is Arm64Decoder.LoadStoreImm -> {
        val base = s.readReg(insn.rn, zeroIsSp = true)
        val effAddr = if (insn.indexMode == 1) base else base + insn.offset
        performLoadStore(s, mem, effAddr, insn.sizeBytes, insn.isLoad, insn.isSigned, insn.rt)
        if (insn.indexMode == 1 || insn.indexMode == 3) {
          s.writeReg(insn.rn, base + insn.offset, zeroIsSp = true)
        }
      }

      is Arm64Decoder.LoadStoreReg -> {
        val base = s.readReg(insn.rn, zeroIsSp = true)
        val rmVal = s.readReg(insn.rm)
        val extOffset = extendIndex(rmVal, insn.option) shl (
          if (insn.shiftScale) Integer.numberOfTrailingZeros(insn.sizeBytes) else 0
        )
        performLoadStore(s, mem, base + extOffset, insn.sizeBytes, insn.isLoad, insn.isSigned, insn.rt)
      }

      is Arm64Decoder.LoadStorePair -> {
        val base = s.readReg(insn.rn, zeroIsSp = true)
        val effAddr = if (insn.indexMode == 1) base else base + insn.offset
        val step = if (insn.is64) 8L else 4L
        if (insn.isLoad) {
          if (insn.is64) {
            s.writeReg(insn.rt1, mem.read64(effAddr))
            s.writeReg(insn.rt2, mem.read64(effAddr + step))
          } else {
            s.writeReg(insn.rt1, mem.read32(effAddr).toLong() and 0xFFFF_FFFFL)
            s.writeReg(insn.rt2, mem.read32(effAddr + step).toLong() and 0xFFFF_FFFFL)
          }
        } else {
          if (insn.is64) {
            mem.write64(effAddr, s.readReg(insn.rt1))
            mem.write64(effAddr + step, s.readReg(insn.rt2))
          } else {
            mem.write32(effAddr, s.readReg(insn.rt1).toInt())
            mem.write32(effAddr + step, s.readReg(insn.rt2).toInt())
          }
        }
        if (insn.indexMode == 1 || insn.indexMode == 3) {
          s.writeReg(insn.rn, base + insn.offset, zeroIsSp = true)
        }
      }

      is Arm64Decoder.LoadStoreExclusive -> {
        val addr = s.readReg(insn.rn, zeroIsSp = true)
        if (!insn.isStore) {
          mem.setExclusive(addr)
          val valRead = if (insn.is64) mem.read64(addr) else (mem.read32(addr).toLong() and 0xFFFF_FFFFL)
          s.writeReg(insn.rt, valRead)
        } else {
          val ok = mem.tryConsumeExclusive(addr)
          if (ok) {
            val v = s.readReg(insn.rt)
            if (insn.is64) mem.write64(addr, v) else mem.write32(addr, v.toInt())
            s.writeReg(insn.rs, 0L)
          } else {
            s.writeReg(insn.rs, 1L)
          }
        }
      }

      is Arm64Decoder.SysRegMove -> {
        if (insn.isRead) {
          val value = when (insn.sysRegId) {
            0xDE82 -> s.tpidrEl0 // TPIDR_EL0
            0xDE83 -> s.tpidrroEl0 // TPIDRRO_EL0
            0xDF00 -> s.cntfrqEl0 // CNTFRQ_EL0
            0xDF01, 0xDF02 -> { // CNTPCT_EL0 / CNTVCT_EL0 @ 19.2 MHz
              val elapsedNs = System.nanoTime() - startNanos
              (elapsedNs * 19_200_000L) / 1_000_000_000L
            }
            else -> 0L
          }
          s.writeReg(insn.rt, value)
        } else {
          if (insn.sysRegId == 0xDE82) {
            s.tpidrEl0 = s.readReg(insn.rt)
          }
        }
      }

      is Arm64Decoder.Undefined -> {
        s.halted = true
        s.haltReason = "Undefined AArch64 opcode 0x${insn.raw.toUInt().toString(16)} at 0x${curPc.toULong().toString(16)}"
        s.exitCode = -2
        return
      }
    }

    s.pc = nextPc
    s.instructionsExecuted++
    s.cyclesExecuted += 1
  }

  private fun performLoadStore(
    s: Arm64State,
    mem: GuestMemory,
    addr: Long,
    sizeBytes: Int,
    isLoad: Boolean,
    isSigned: Boolean,
    rt: Int,
  ) {
    if (isLoad) {
      val v = when (sizeBytes) {
        1 -> {
          val b = mem.read8(addr)
          if (isSigned) b.toByte().toLong() else b.toLong()
        }
        2 -> {
          val h = mem.read16(addr)
          if (isSigned) h.toShort().toLong() else h.toLong()
        }
        4 -> {
          val w = mem.read32(addr)
          if (isSigned) w.toLong() else w.toLong() and 0xFFFF_FFFFL
        }
        else -> mem.read64(addr)
      }
      s.writeReg(rt, v)
    } else {
      val v = s.readReg(rt)
      when (sizeBytes) {
        1 -> mem.write8(addr, v.toInt())
        2 -> mem.write16(addr, v.toInt())
        4 -> mem.write32(addr, v.toInt())
        else -> mem.write64(addr, v)
      }
    }
  }

  private fun addSub(
    s: Arm64State,
    is64: Boolean,
    isSub: Boolean,
    setFlags: Boolean,
    lhsRaw: Long,
    rhsRaw: Long,
  ): Long {
    if (is64) {
      val op2 = if (isSub) rhsRaw.inv() else rhsRaw
      val carryIn = if (isSub) 1L else 0L
      val sum = lhsRaw + op2 + carryIn
      if (setFlags) {
        s.flagN = sum < 0L
        s.flagZ = sum == 0L
        val uLhs = lhsRaw.toULong()
        val uOp2 = op2.toULong()
        val uSum = sum.toULong()
        s.flagC = if (isSub) uLhs >= rhsRaw.toULong() else (uSum < uLhs || (carryIn == 1L && uSum == uLhs))
        s.flagV = ((lhsRaw xor sum) and (op2 xor sum)) < 0L
      }
      return sum
    } else {
      val lhs = lhsRaw.toInt()
      val rhs = rhsRaw.toInt()
      val op2 = if (isSub) rhs.inv() else rhs
      val carryIn = if (isSub) 1L else 0L
      val full = (lhs.toLong() and 0xFFFF_FFFFL) + (op2.toLong() and 0xFFFF_FFFFL) + carryIn
      val sum32 = full.toInt()
      if (setFlags) {
        s.flagN = sum32 < 0
        s.flagZ = sum32 == 0
        s.flagC = (full ushr 32) != 0L
        s.flagV = ((lhs xor sum32) and (op2 xor sum32)) < 0
      }
      return sum32.toLong() and 0xFFFF_FFFFL
    }
  }

  private fun evalLogical(s: Arm64State, is64: Boolean, opc: Int, lhs: Long, rhs: Long): Long {
    val res = when (opc) {
      0, 3 -> lhs and rhs
      1 -> lhs or rhs
      2 -> lhs xor rhs
      else -> 0L
    }
    val masked = maskWidth(res, is64)
    if (opc == 3) {
      s.flagN = if (is64) masked < 0L else masked.toInt() < 0
      s.flagZ = masked == 0L
      s.flagC = false
      s.flagV = false
    }
    return masked
  }

  private fun evalBitfield(opc: Int, width: Int, src: Long, immr: Int, imms: Int, dstOrig: Long): Long {
    val mask = if (width == 64) -1L else 0xFFFF_FFFFL
    val uSrc = src and mask
    if (imms >= immr) {
      val len = imms - immr + 1
      val extractMask = if (len == 64) -1L else (1L shl len) - 1L
      val extracted = (uSrc ushr immr) and extractMask
      return when (opc) {
        0 -> { // SBFM
          val signBit = 1L shl (len - 1)
          if ((extracted and signBit) != 0L) extracted or extractMask.inv() else extracted
        }
        2 -> extracted // UBFM
        else -> (dstOrig and extractMask.inv()) or extracted
      }
    } else {
      val shift = width - immr
      val len = imms + 1
      val fieldMask = if (len == 64) -1L else ((1L shl len) - 1L) shl shift
      val shifted = (uSrc shl shift) and fieldMask
      return when (opc) {
        0 -> { // SBFM
          val topBit = 1L shl (shift + len - 1)
          if ((shifted and topBit) != 0L) shifted or ((1L shl (shift + len)) - 1L).inv() else shifted
        }
        2 -> shifted // UBFM (LSL alias)
        else -> (dstOrig and fieldMask.inv()) or shifted
      }
    }
  }

  private fun applyShift(value: Long, is64: Boolean, shiftType: Int, amount: Int): Long {
    if (amount == 0) return maskWidth(value, is64)
    if (is64) {
      return when (shiftType) {
        0 -> value shl amount
        1 -> value ushr amount
        2 -> value shr amount
        3 -> java.lang.Long.rotateRight(value, amount)
        else -> value
      }
    } else {
      val v = value.toInt()
      val r = when (shiftType) {
        0 -> v shl amount
        1 -> v ushr amount
        2 -> v shr amount
        3 -> Integer.rotateRight(v, amount)
        else -> v
      }
      return r.toLong() and 0xFFFF_FFFFL
    }
  }

  private fun extendIndex(value: Long, option: Int): Long {
    return when (option) {
      0b010 -> value and 0xFFFF_FFFFL // UXTW
      0b011 -> value // LSL
      0b110 -> value.toInt().toLong() // SXTW
      0b111 -> value // SXTX
      else -> value
    }
  }

  private fun maskWidth(value: Long, is64: Boolean): Long {
    return if (is64) value else value and 0xFFFF_FFFFL
  }
}
