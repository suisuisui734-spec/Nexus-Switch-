package com.example.nexus.core.cpu

/**
 * Clean-room ARMv8-A (AArch64) 32-bit instruction decoder.
 * Decodes raw little-endian instruction words into typed decoded IR nodes
 * suitable for basic-block caching and fast interpreter dispatch.
 */
object Arm64Decoder {

  sealed interface Insn {
    val raw: Int
    val isTerminator: Boolean get() = false
  }

  data class Nop(override val raw: Int) : Insn
  data class Barrier(override val raw: Int) : Insn
  data class Svc(override val raw: Int, val imm16: Int) : Insn {
    override val isTerminator: Boolean = true
  }
  data class Brk(override val raw: Int, val imm16: Int) : Insn {
    override val isTerminator: Boolean = true
  }

  data class MoveWide(
    override val raw: Int,
    val is64: Boolean,
    val opc: Int, // 0=MOVN, 2=MOVZ, 3=MOVK
    val rd: Int,
    val imm16: Long,
    val shift: Int,
  ) : Insn

  data class Adr(
    override val raw: Int,
    val isPage: Boolean,
    val rd: Int,
    val offset: Long,
  ) : Insn

  data class AddSubImm(
    override val raw: Int,
    val is64: Boolean,
    val isSub: Boolean,
    val setFlags: Boolean,
    val rd: Int,
    val rn: Int,
    val imm: Long,
  ) : Insn

  data class AddSubReg(
    override val raw: Int,
    val is64: Boolean,
    val isSub: Boolean,
    val setFlags: Boolean,
    val shiftType: Int,
    val shiftAmt: Int,
    val rd: Int,
    val rn: Int,
    val rm: Int,
  ) : Insn

  data class LogicalImm(
    override val raw: Int,
    val is64: Boolean,
    val opc: Int, // 0=AND, 1=ORR, 2=EOR, 3=ANDS
    val rd: Int,
    val rn: Int,
    val imm: Long,
  ) : Insn

  data class LogicalReg(
    override val raw: Int,
    val is64: Boolean,
    val opc: Int,
    val invert: Boolean,
    val shiftType: Int,
    val shiftAmt: Int,
    val rd: Int,
    val rn: Int,
    val rm: Int,
  ) : Insn

  data class Bitfield(
    override val raw: Int,
    val is64: Boolean,
    val opc: Int, // 0=SBFM, 1=BFM, 2=UBFM
    val rd: Int,
    val rn: Int,
    val immr: Int,
    val imms: Int,
  ) : Insn

  data class MaddSub(
    override val raw: Int,
    val is64: Boolean,
    val isSub: Boolean,
    val rd: Int,
    val rn: Int,
    val rm: Int,
    val ra: Int,
  ) : Insn

  data class DataProc2Src(
    override val raw: Int,
    val is64: Boolean,
    val opcode: Int, // 2=UDIV, 3=SDIV, 8=LSLV, 9=LSRV, 10=ASRV, 11=RORV
    val rd: Int,
    val rn: Int,
    val rm: Int,
  ) : Insn

  data class BranchImm(
    override val raw: Int,
    val isLink: Boolean,
    val offset: Long,
  ) : Insn {
    override val isTerminator: Boolean = true
  }

  data class BranchCond(
    override val raw: Int,
    val cond: Int,
    val offset: Long,
  ) : Insn {
    override val isTerminator: Boolean = true
  }

  data class CompareBranch(
    override val raw: Int,
    val is64: Boolean,
    val isNonZero: Boolean,
    val rt: Int,
    val offset: Long,
  ) : Insn {
    override val isTerminator: Boolean = true
  }

  data class TestBranch(
    override val raw: Int,
    val isNonZero: Boolean,
    val bitPos: Int,
    val rt: Int,
    val offset: Long,
  ) : Insn {
    override val isTerminator: Boolean = true
  }

  data class BranchReg(
    override val raw: Int,
    val op: Int, // 0=BR, 1=BLR, 2=RET
    val rn: Int,
  ) : Insn {
    override val isTerminator: Boolean = true
  }

  data class LoadLiteral(
    override val raw: Int,
    val sizeBytes: Int,
    val isSigned: Boolean,
    val rt: Int,
    val offset: Long,
  ) : Insn

  data class LoadStoreImm(
    override val raw: Int,
    val sizeBytes: Int, // 1, 2, 4, 8
    val isLoad: Boolean,
    val isSigned: Boolean,
    val indexMode: Int, // 0=unsigned/unscaled, 1=post, 3=pre
    val rt: Int,
    val rn: Int,
    val offset: Long,
  ) : Insn

  data class LoadStoreReg(
    override val raw: Int,
    val sizeBytes: Int,
    val isLoad: Boolean,
    val isSigned: Boolean,
    val option: Int,
    val shiftScale: Boolean,
    val rt: Int,
    val rn: Int,
    val rm: Int,
  ) : Insn

  data class LoadStorePair(
    override val raw: Int,
    val is64: Boolean,
    val isLoad: Boolean,
    val indexMode: Int, // 1=post, 2=signed-offset, 3=pre
    val rt1: Int,
    val rt2: Int,
    val rn: Int,
    val offset: Long,
  ) : Insn

  data class LoadStoreExclusive(
    override val raw: Int,
    val is64: Boolean,
    val isStore: Boolean,
    val rs: Int,
    val rt: Int,
    val rn: Int,
  ) : Insn

  data class SysRegMove(
    override val raw: Int,
    val isRead: Boolean, // true=MRS, false=MSR
    val sysRegId: Int,
    val rt: Int,
  ) : Insn

  data class Undefined(override val raw: Int) : Insn {
    override val isTerminator: Boolean = true
  }

  fun decode(insn: Int): Insn {
    // Fast exact system checks
    if (insn == 0xD503201F.toInt() || insn == 0xD503203F.toInt() || insn == 0xD503205F.toInt()) {
      return Nop(insn)
    }
    if ((insn and 0xFFFFF01F.toInt()) == 0xD503301F.toInt()) {
      return Barrier(insn)
    }
    if ((insn and 0xFFE0001F.toInt()) == 0xD4000001.toInt()) {
      return Svc(insn, (insn ushr 5) and 0xFFFF)
    }
    if ((insn and 0xFFE0001F.toInt()) == 0xD4200000.toInt()) {
      return Brk(insn, (insn ushr 5) and 0xFFFF)
    }
    if ((insn and 0xFFC00000.toInt()) == 0xD5000000.toInt()) {
      val l = (insn ushr 21) and 1
      val sysReg = (insn ushr 5) and 0xFFFF
      val rt = insn and 0x1F
      // Check MRS/MSR op0 >= 2
      if (((insn ushr 19) and 0x3) >= 2) {
        return SysRegMove(insn, isRead = l == 1, sysRegId = sysReg, rt = rt)
      }
      return Nop(insn)
    }

    // Branches
    val op26 = (insn ushr 26) and 0x3F
    if (op26 == 0b000101 || op26 == 0b100101) {
      val imm26 = signExtend(insn and 0x03FF_FFFF, 26) shl 2
      return BranchImm(insn, isLink = (op26 == 0b100101), offset = imm26)
    }
    if ((insn and 0xFF000010.toInt()) == 0x54000000) {
      val imm19 = signExtend((insn ushr 5) and 0x7FFFF, 19) shl 2
      return BranchCond(insn, cond = insn and 0xF, offset = imm19)
    }
    if ((insn and 0x7E000000) == 0x34000000) {
      val is64 = ((insn ushr 31) and 1) == 1
      val isNz = ((insn ushr 24) and 1) == 1
      val imm19 = signExtend((insn ushr 5) and 0x7FFFF, 19) shl 2
      return CompareBranch(insn, is64, isNz, rt = insn and 0x1F, offset = imm19)
    }
    if ((insn and 0x7E000000) == 0x36000000) {
      val b5 = (insn ushr 31) and 1
      val isNz = ((insn ushr 24) and 1) == 1
      val b40 = (insn ushr 19) and 0x1F
      val imm14 = signExtend((insn ushr 5) and 0x3FFF, 14) shl 2
      return TestBranch(insn, isNz, bitPos = (b5 shl 5) or b40, rt = insn and 0x1F, offset = imm14)
    }
    if ((insn and 0xFE1FFC1F.toInt()) == 0xD61F0000.toInt()) {
      val op = (insn ushr 21) and 0x3
      if (op in 0..2) {
        return BranchReg(insn, op = op, rn = (insn ushr 5) and 0x1F)
      }
    }

    // Data Processing - Immediate
    val op28_23 = (insn ushr 23) and 0x3F
    if (((insn ushr 24) and 0x1F) == 0b10000) {
      val isPage = ((insn ushr 31) and 1) == 1
      val immlo = (insn ushr 29) and 0x3
      val immhi = (insn ushr 5) and 0x7FFFF
      val imm21 = signExtend((immhi shl 2) or immlo, 21)
      return Adr(insn, isPage, rd = insn and 0x1F, offset = if (isPage) imm21 shl 12 else imm21)
    }
    if (op28_23 == 0b100010) {
      val is64 = ((insn ushr 31) and 1) == 1
      val isSub = ((insn ushr 30) and 1) == 1
      val setFlags = ((insn ushr 29) and 1) == 1
      val sh = (insn ushr 22) and 1
      val imm12 = ((insn ushr 10) and 0xFFF).toLong()
      return AddSubImm(
        raw = insn,
        is64 = is64,
        isSub = isSub,
        setFlags = setFlags,
        rd = insn and 0x1F,
        rn = (insn ushr 5) and 0x1F,
        imm = if (sh == 1) imm12 shl 12 else imm12,
      )
    }
    if (op28_23 == 0b100101) {
      val is64 = ((insn ushr 31) and 1) == 1
      val opc = (insn ushr 29) and 0x3
      val hw = (insn ushr 21) and 0x3
      val imm16 = ((insn ushr 5) and 0xFFFF).toLong()
      if (opc == 0 || opc == 2 || opc == 3) {
        return MoveWide(insn, is64, opc, rd = insn and 0x1F, imm16 = imm16, shift = hw * 16)
      }
    }
    if (op28_23 == 0b100100) {
      val is64 = ((insn ushr 31) and 1) == 1
      val opc = (insn ushr 29) and 0x3
      val n = (insn ushr 22) and 1
      val immr = (insn ushr 16) and 0x3F
      val imms = (insn ushr 10) and 0x3F
      val imm = decodeBitMasks(is64, n, imms, immr)
      if (imm != null) {
        return LogicalImm(insn, is64, opc, rd = insn and 0x1F, rn = (insn ushr 5) and 0x1F, imm = imm)
      }
    }
    if (op28_23 == 0b100110) {
      val is64 = ((insn ushr 31) and 1) == 1
      val opc = (insn ushr 29) and 0x3
      val immr = (insn ushr 16) and 0x3F
      val imms = (insn ushr 10) and 0x3F
      if (opc in 0..2) {
        return Bitfield(insn, is64, opc, rd = insn and 0x1F, rn = (insn ushr 5) and 0x1F, immr = immr, imms = imms)
      }
    }

    // Data Processing - Register
    if (((insn ushr 24) and 0x1F) == 0b01010) {
      val is64 = ((insn ushr 31) and 1) == 1
      val opc = (insn ushr 29) and 0x3
      val shiftType = (insn ushr 22) and 0x3
      val invert = ((insn ushr 21) and 1) == 1
      val shiftAmt = (insn ushr 10) and 0x3F
      return LogicalReg(
        raw = insn,
        is64 = is64,
        opc = opc,
        invert = invert,
        shiftType = shiftType,
        shiftAmt = shiftAmt,
        rd = insn and 0x1F,
        rn = (insn ushr 5) and 0x1F,
        rm = (insn ushr 16) and 0x1F,
      )
    }
    if (((insn ushr 24) and 0x1F) == 0b01011 && ((insn ushr 21) and 1) == 0) {
      val is64 = ((insn ushr 31) and 1) == 1
      val isSub = ((insn ushr 30) and 1) == 1
      val setFlags = ((insn ushr 29) and 1) == 1
      val shiftType = (insn ushr 22) and 0x3
      val shiftAmt = (insn ushr 10) and 0x3F
      return AddSubReg(
        raw = insn,
        is64 = is64,
        isSub = isSub,
        setFlags = setFlags,
        shiftType = shiftType,
        shiftAmt = shiftAmt,
        rd = insn and 0x1F,
        rn = (insn ushr 5) and 0x1F,
        rm = (insn ushr 16) and 0x1F,
      )
    }
    if ((insn and 0x7FE00000) == 0x1B000000) {
      val is64 = ((insn ushr 31) and 1) == 1
      val isSub = ((insn ushr 15) and 1) == 1
      return MaddSub(
        raw = insn,
        is64 = is64,
        isSub = isSub,
        rd = insn and 0x1F,
        rn = (insn ushr 5) and 0x1F,
        rm = (insn ushr 16) and 0x1F,
        ra = (insn ushr 10) and 0x1F,
      )
    }
    if ((insn and 0x7FE00000) == 0x1AC00000) {
      val is64 = ((insn ushr 31) and 1) == 1
      val opcode = (insn ushr 10) and 0x3F
      return DataProc2Src(
        raw = insn,
        is64 = is64,
        opcode = opcode,
        rd = insn and 0x1F,
        rn = (insn ushr 5) and 0x1F,
        rm = (insn ushr 16) and 0x1F,
      )
    }

    // Load Literal (PC-relative)
    if ((insn and 0x3B000000) == 0x18000000) {
      val opc = (insn ushr 30) and 0x3
      val v = (insn ushr 26) and 1
      if (v == 0 && (opc == 0 || opc == 1 || opc == 2)) {
        val imm19 = signExtend((insn ushr 5) and 0x7FFFF, 19) shl 2
        return LoadLiteral(
          raw = insn,
          sizeBytes = if (opc == 0) 4 else 8,
          isSigned = opc == 2,
          rt = insn and 0x1F,
          offset = imm19,
        )
      }
    }

    // Load/Store Exclusive (LDXR / STXR)
    if ((insn and 0xBFA00000.toInt()) == 0x88000000.toInt()) {
      val size = (insn ushr 30) and 0x3
      val l = (insn ushr 22) and 1
      if (size >= 2) {
        return LoadStoreExclusive(
          raw = insn,
          is64 = size == 3,
          isStore = l == 0,
          rs = (insn ushr 16) and 0x1F,
          rt = insn and 0x1F,
          rn = (insn ushr 5) and 0x1F,
        )
      }
    }

    // Load/Store Pair (LDP / STP)
    if ((insn and 0x3A000000) == 0x28000000 && ((insn ushr 26) and 1) == 0) {
      val opc = (insn ushr 30) and 0x3
      val modeBits = (insn ushr 23) and 0x3
      val isLoad = ((insn ushr 22) and 1) == 1
      if ((opc == 0 || opc == 2) && modeBits in 1..3) {
        val is64 = opc == 2
        val scale = if (is64) 8 else 4
        val imm7 = signExtend((insn ushr 15) and 0x7F, 7) * scale
        return LoadStorePair(
          raw = insn,
          is64 = is64,
          isLoad = isLoad,
          indexMode = modeBits,
          rt1 = insn and 0x1F,
          rt2 = (insn ushr 10) and 0x1F,
          rn = (insn ushr 5) and 0x1F,
          offset = imm7,
        )
      }
    }

    // Load/Store Unsigned Immediate
    if ((insn and 0x3B000000) == 0x39000000) {
      val size = (insn ushr 30) and 0x3
      val v = (insn ushr 26) and 1
      val opc = (insn ushr 22) and 0x3
      if (v == 0) {
        val sizeBytes = 1 shl size
        val imm12 = ((insn ushr 10) and 0xFFF).toLong() * sizeBytes
        val isLoad = opc != 0
        val isSigned = opc >= 2
        return LoadStoreImm(
          raw = insn,
          sizeBytes = sizeBytes,
          isLoad = isLoad,
          isSigned = isSigned,
          indexMode = 0,
          rt = insn and 0x1F,
          rn = (insn ushr 5) and 0x1F,
          offset = imm12,
        )
      }
    }

    // Load/Store Pre/Post/Unscaled Immediate
    if ((insn and 0x3B200000) == 0x38000000) {
      val size = (insn ushr 30) and 0x3
      val v = (insn ushr 26) and 1
      val opc = (insn ushr 22) and 0x3
      val idxBits = (insn ushr 10) and 0x3
      if (v == 0 && (idxBits == 0 || idxBits == 1 || idxBits == 3)) {
        val imm9 = signExtend((insn ushr 12) and 0x1FF, 9)
        return LoadStoreImm(
          raw = insn,
          sizeBytes = 1 shl size,
          isLoad = opc != 0,
          isSigned = opc >= 2,
          indexMode = idxBits,
          rt = insn and 0x1F,
          rn = (insn ushr 5) and 0x1F,
          offset = imm9,
        )
      }
    }

    // Load/Store Register Offset
    if ((insn and 0x3B200C00) == 0x38200800) {
      val size = (insn ushr 30) and 0x3
      val v = (insn ushr 26) and 1
      val opc = (insn ushr 22) and 0x3
      if (v == 0) {
        return LoadStoreReg(
          raw = insn,
          sizeBytes = 1 shl size,
          isLoad = opc != 0,
          isSigned = opc >= 2,
          option = (insn ushr 13) and 0x7,
          shiftScale = ((insn ushr 12) and 1) == 1,
          rt = insn and 0x1F,
          rn = (insn ushr 5) and 0x1F,
          rm = (insn ushr 16) and 0x1F,
        )
      }
    }

    return Undefined(insn)
  }

  private fun signExtend(value: Int, bits: Int): Long {
    val shift = 64 - bits
    return (value.toLong() shl shift) shr shift
  }

  private fun decodeBitMasks(is64: Boolean, n: Int, imms: Int, immr: Int): Long? {
    val combined = (n shl 6) or (imms.inv() and 0x3F)
    val len = 31 - Integer.numberOfLeadingZeros(combined)
    if (len < 1) return null
    val levels = (1 shl len) - 1
    val s = imms and levels
    val r = immr and levels
    val esize = 1 shl len
    if (s == esize - 1) return null
    var welem = if (s + 1 == 64) -1L else (1L shl (s + 1)) - 1L
    if (r > 0) {
      val mask = if (esize == 64) -1L else (1L shl esize) - 1L
      welem = ((welem ushr r) or (welem shl (esize - r))) and mask
    }
    var result = 0L
    var bit = 0
    val targetWidth = if (is64) 64 else 32
    while (bit < targetWidth) {
      result = result or (welem shl bit)
      bit += esize
    }
    return if (is64) result else result and 0xFFFF_FFFFL
  }
}
