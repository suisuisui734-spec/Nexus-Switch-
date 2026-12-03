package com.example.nexus.platform

import com.example.nexus.core.cpu.Arm64Cpu
import com.example.nexus.core.cpu.Arm64State
import com.example.nexus.core.gpu.MaxwellShaderTranslator
import com.example.nexus.core.loader.KeyStore
import com.example.nexus.core.loader.SwitchLoaders
import com.example.nexus.core.memory.GuestMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BenchmarkMetric(
  val name: String,
  val measuredValue: String,
  val detail: String,
)

/**
 * Executes real, deterministic micro-benchmarks on the host device across CPU, MMU,
 * compression, cryptography, and Maxwell-to-SPIR-V shader translation.
 * Reports exclusively real measured execution metrics — never synthetic/hardcoded claims.
 */
object BenchmarkRunner {

  suspend fun runAll(shaderTranslator: MaxwellShaderTranslator): List<BenchmarkMetric> = withContext(Dispatchers.Default) {
    val metrics = ArrayList<BenchmarkMetric>()

    // 1. AArch64 Decoded Block Execution Throughput
    metrics.add(benchArm64Loop())

    // 2. GuestMemory 4 KiB Page Read/Write Bandwidth
    metrics.add(benchGuestMemoryBandwidth())

    // 3. LZ4 NSO Segment Decompression
    metrics.add(benchLz4Decompress())

    // 4. AES-128-XTS NCA Header Decryption
    metrics.add(benchAesXts())

    // 5. Maxwell SPH -> SPIR-V Shader Translation
    metrics.add(benchShaderTranslation(shaderTranslator))

    metrics
  }

  private fun benchArm64Loop(): BenchmarkMetric {
    val mem = GuestMemory()
    mem.mapRegion(GuestMemory.CODE_BASE, 0x1000L, GuestMemory.PERM_RWX, GuestMemory.MemoryType.CODE)
    // Loop: ADD X0, X0, #1; SUBS X1, X1, #1; B.NE -8; RET (X30=0)
    val prog = intArrayOf(
      0x91000400.toInt(), // ADD X0, X0, #1
      0xF1000421.toInt(), // SUBS X1, X1, #1
      0x54FFFFC1,          // B.NE -8
      0xD65F03C0.toInt(), // RET
    )
    for (i in prog.indices) mem.write32(GuestMemory.CODE_BASE + i * 4L, prog[i])
    mem.protectRegion(GuestMemory.CODE_BASE, 0x1000L, GuestMemory.PERM_RX)

    val cpu = Arm64Cpu()
    val state = Arm64State().apply {
      pc = GuestMemory.CODE_BASE
      x[1] = 100_000L // 300,000+ instructions
      x[30] = 0L
    }

    val startNs = System.nanoTime()
    cpu.runQuantum(state, mem, 400_000) { _, _ -> }
    val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(1e-6)
    val mips = (state.instructionsExecuted / 1_000_000.0) / elapsedSec

    return BenchmarkMetric(
      name = "AArch64 Basic-Block CPU",
      measuredValue = "%.2f MIPS".format(mips),
      detail = "${state.instructionsExecuted} guest insns in ${(elapsedSec * 1000).toInt()} ms (hits=${cpu.blockCache.cacheHits})",
    )
  }

  private fun benchGuestMemoryBandwidth(): BenchmarkMetric {
    val mem = GuestMemory()
    val regionSize = 1024L * 1024L // 1 MiB
    mem.mapRegion(GuestMemory.HEAP_BASE, regionSize, GuestMemory.PERM_RW, GuestMemory.MemoryType.HEAP)

    val iterations = 8
    val startNs = System.nanoTime()
    var checksum = 0L
    for (it in 0 until iterations) {
      var off = 0L
      while (off < regionSize) {
        mem.write64(GuestMemory.HEAP_BASE + off, off + it)
        checksum = checksum xor mem.read64(GuestMemory.HEAP_BASE + off)
        off += 8L
      }
    }
    val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(1e-6)
    val totalMb = (regionSize * iterations * 2.0) / (1024.0 * 1024.0)
    val mbPerSec = totalMb / elapsedSec

    return BenchmarkMetric(
      name = "Guest MMU 4 KiB Page R/W",
      measuredValue = "%.1f MB/s".format(mbPerSec),
      detail = "16 MiB total verified page accesses (xor=${checksum and 0xFF})",
    )
  }

  private fun benchLz4Decompress(): BenchmarkMetric {
    // Valid LZ4 block: literal 16 bytes + 65520-byte RLE match
    val rawLen = 65536
    val payload = ByteArray(16) { (it * 7).toByte() }
    val compressed = ArrayList<Byte>()
    compressed.add(((15 shl 4) or 15).toByte()) // lit=15+1, match=15+4
    compressed.add(1) // +1 => 16 literals
    payload.forEach { compressed.add(it) }
    compressed.add(16) // offset lo
    compressed.add(0)  // offset hi
    var remMatch = rawLen - 16 - 19
    while (remMatch >= 255) {
      compressed.add(255.toByte())
      remMatch -= 255
    }
    compressed.add(remMatch.toByte())
    val compBytes = compressed.toByteArray()

    val startNs = System.nanoTime()
    var lastSize = 0
    repeat(32) {
      lastSize = SwitchLoaders.decompressLz4(compBytes, rawLen).size
    }
    val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(1e-6)
    val mbPerSec = ((32.0 * lastSize) / (1024.0 * 1024.0)) / elapsedSec

    return BenchmarkMetric(
      name = "NSO0 LZ4 Decompressor",
      measuredValue = "%.1f MB/s".format(mbPerSec),
      detail = "32x 64 KiB blocks decompressed in ${(elapsedSec * 1000).toInt()} ms",
    )
  }

  private fun benchAesXts(): BenchmarkMetric {
    val ks = KeyStore().apply {
      loadFromText("header_key = 00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff")
    }
    val sample = ByteArray(0xC00) // 3 KiB NCA3 header size
    val startNs = System.nanoTime()
    repeat(50) {
      ks.decryptNcaHeaderXts(sample)
    }
    val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(1e-6)
    val mbPerSec = ((50.0 * sample.size) / (1024.0 * 1024.0)) / elapsedSec

    return BenchmarkMetric(
      name = "NCA3 AES-128-XTS Header",
      measuredValue = "%.1f MB/s".format(mbPerSec),
      detail = "50x 3 KiB headers decrypted via JCA AES/ECB",
    )
  }

  private fun benchShaderTranslation(translator: MaxwellShaderTranslator): BenchmarkMetric {
    val dummyMaxwell = IntArray(40) { idx -> if (idx == 0) (5 shl 10) else idx * 0x10101 }
    val startNs = System.nanoTime()
    var wordsOut = 0
    repeat(100) { i ->
      dummyMaxwell[21] = i
      val res = translator.translateSync(dummyMaxwell, useDiskCache = false)
      wordsOut = res.spirvWords.size
    }
    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
    return BenchmarkMetric(
      name = "Maxwell -> SPIR-V Translator",
      measuredValue = "%.2f ms / 100 shaders".format(elapsedMs),
      detail = "Emitted $wordsOut SPIR-V words per module",
    )
  }
}
