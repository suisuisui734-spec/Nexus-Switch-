package com.example.nexus.core.gpu

/**
 * Tegra X1 (Maxwell GM20B) GPFIFO / Pushbuffer command stream parser & Block-Linear de-swizzler.
 */
class GpfifoProcessor {

  companion object {
    const val ENGINE_MAXWELL_3D = 0xB197
    const val ENGINE_MAXWELL_2D = 0x902D
    const val ENGINE_MAXWELL_DMA = 0xB0B5
    const val ENGINE_KEPLER_COMPUTE = 0xB1C0
  }

  data class MethodWrite(
    val subchannel: Int,
    val method: Int,
    val data: Int,
  )

  private val maxwell3dRegs = IntArray(0x1000)
  @Volatile var commandsProcessed: Long = 0L
    private set
  @Volatile var drawCallsProcessed: Long = 0L
    private set

  /**
   * Parses a Tegra pushbuffer word stream using standard NV GPU method header encodings:
   * - 0b001: Increasing method
   * - 0b011: Non-increasing method
   * - 0b100: Inline immediate data
   * - 0b101: One-incrementing method
   */
  fun processPushbuffer(words: IntArray): List<MethodWrite> {
    val writes = ArrayList<MethodWrite>()
    var i = 0
    while (i < words.size) {
      val header = words[i++]
      val mode = (header ushr 29) and 0x7
      val subchannel = (header ushr 13) and 0x7
      val method = header and 0xFFF

      when (mode) {
        0b100 -> { // IMM_DATA
          val imm = (header ushr 16) and 0x1FFF
          recordWrite(subchannel, method, imm, writes)
        }
        0b001, 0b011, 0b101 -> {
          val count = (header ushr 16) and 0x1FFF
          var curMethod = method
          for (c in 0 until count) {
            if (i >= words.size) break
            val arg = words[i++]
            recordWrite(subchannel, curMethod, arg, writes)
            if (mode == 0b001 || (mode == 0b101 && c == 0)) {
              curMethod++
            }
          }
        }
        else -> Unit
      }
    }
    return writes
  }

  private fun recordWrite(subchannel: Int, method: Int, data: Int, out: MutableList<MethodWrite>) {
    commandsProcessed++
    if (method < maxwell3dRegs.size) {
      maxwell3dRegs[method] = data
    }
    // Maxwell 3D DrawVertexArray / DrawIndexBuffer trigger registers (0x035E / 0x0586)
    if (subchannel == 0 && (method == 0x035E || method == 0x0586)) {
      drawCallsProcessed++
    }
    out.add(MethodWrite(subchannel, method, data))
  }

  fun readRegister(method: Int): Int {
    return if (method in maxwell3dRegs.indices) maxwell3dRegs[method] else 0
  }

  /**
   * Converts Tegra X1 Block-Linear (16B x 8-row GOB) tiled surface offsets into linear Pitch offsets.
   */
  fun swizzleOffsetBlockLinear(xBytes: Int, y: Int, widthBytes: Int, gobHeight: Int = 8, blockHeightLog2: Int = 4): Int {
    val gobWidth = 64
    val gobsInY = 1 shl blockHeightLog2
    val blockHeight = gobHeight * gobsInY
    val widthInGobs = (widthBytes + gobWidth - 1) / gobWidth

    val blockY = y / blockHeight
    val blockX = xBytes / gobWidth
    val gobInBlockY = (y % blockHeight) / gobHeight
    val rowInGob = y % gobHeight
    val colInGob = xBytes % gobWidth

    val gobIndex = (blockY * widthInGobs + blockX) * gobsInY + gobInBlockY
    // Intra-GOB Tegra X1 swizzle mapping
    val intra = ((colInGob and 0x20) shl 3) or
      ((rowInGob and 0x6) shl 6) or
      ((colInGob and 0x10) shl 2) or
      ((rowInGob and 0x1) shl 5) or
      (colInGob and 0xF) or
      ((rowInGob and 0x8) shl 6)
    return gobIndex * 512 + (intra and 0x1FF)
  }

  fun reset() {
    maxwell3dRegs.fill(0)
    commandsProcessed = 0L
    drawCallsProcessed = 0L
  }
}
