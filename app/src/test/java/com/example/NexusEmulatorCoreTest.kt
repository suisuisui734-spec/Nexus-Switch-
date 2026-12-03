package com.example

import com.example.nexus.core.audio.AudioOutputEngine
import com.example.nexus.core.cpu.Arm64Cpu
import com.example.nexus.core.cpu.Arm64State
import com.example.nexus.core.gpu.DisplayPresenter
import com.example.nexus.core.gpu.GpfifoProcessor
import com.example.nexus.core.gpu.MaxwellShaderTranslator
import com.example.nexus.core.hle.IpcMessage
import com.example.nexus.core.hle.ServiceManager
import com.example.nexus.core.input.SwitchButton
import com.example.nexus.core.input.SwitchInputManager
import com.example.nexus.core.kernel.HandleTable
import com.example.nexus.core.kernel.KernelScheduler
import com.example.nexus.core.kernel.SvcDispatcher
import com.example.nexus.core.loader.CleanRoomHomebrewBuilder
import com.example.nexus.core.loader.KeyStore
import com.example.nexus.core.loader.SwitchLoaders
import com.example.nexus.core.memory.GuestMemory
import com.example.nexus.platform.BenchmarkRunner
import com.example.nexus.platform.DiagnosticLogger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.io.path.createTempDirectory

class NexusEmulatorCoreTest {

  @Test
  fun guestMemoryEnforcesPermissionsAndExclusiveMonitor() {
    val mem = GuestMemory()
    mem.mapRegion(0x10000L, 0x1000L, GuestMemory.PERM_RW, GuestMemory.MemoryType.HEAP)
    mem.write64(0x10000L, 0x1122334455667788L)
    assertEquals(0x1122334455667788L, mem.read64(0x10000L))

    mem.setExclusive(0x10000L)
    assertTrue(mem.tryConsumeExclusive(0x10000L))
    mem.setExclusive(0x10000L)
    mem.write64(0x10000L, 99L)
    assertTrue(!mem.tryConsumeExclusive(0x10000L))

    mem.protectRegion(0x10000L, 0x1000L, GuestMemory.PERM_RX)
    try {
      mem.write32(0x10000L, 123)
      fail("Expected MemoryFaultException on write to RX page")
    } catch (_: GuestMemory.MemoryFaultException) {
      // Expected
    }
  }

  @Test
  fun arm64CpuExecutesArithmeticBranchesStackAndBlockCache() {
    val mem = GuestMemory()
    mem.mapRegion(GuestMemory.CODE_BASE, 0x1000L, GuestMemory.PERM_RWX, GuestMemory.MemoryType.CODE)
    mem.mapRegion(GuestMemory.STACK_TOP - 0x1000L, 0x1000L, GuestMemory.PERM_RW, GuestMemory.MemoryType.STACK)

    val insns = intArrayOf(
      0xD2800000.toInt(), // MOVZ X0, #0
      0xD28000A1.toInt(), // MOVZ X1, #5
      0x8B010000.toInt(), // ADD X0, X0, X1
      0xF1000421.toInt(), // SUBS X1, X1, #1
      0x54FFFFC1,         // B.NE -8
      0xA9BF07E0.toInt(), // STP X0, X1, [SP, #-16]!
      0xA8C10FE2.toInt(), // LDP X2, X3, [SP], #16
      0xD65F03C0.toInt(), // RET
    )
    for (i in insns.indices) mem.write32(GuestMemory.CODE_BASE + i * 4L, insns[i])

    val cpu = Arm64Cpu()
    val state = Arm64State().apply {
      pc = GuestMemory.CODE_BASE
      sp = GuestMemory.STACK_TOP - 32L
      x[30] = 0L
    }
    cpu.runQuantum(state, mem, 1000) { _, _ -> }

    assertTrue(state.halted)
    assertEquals(15L, state.x[0])
    assertEquals(15L, state.x[2])
    assertEquals(0L, state.x[3])
    assertTrue(cpu.blockCache.cacheHits > 0)
  }

  @Test
  fun cleanRoomNroBootsExecutesAArch64AndWritesFramebufferPixels() {
    DiagnosticLogger.clear()
    val mem = GuestMemory()
    val cpu = Arm64Cpu()
    val handleTable = HandleTable()
    val scheduler = KernelScheduler()
    val input = SwitchInputManager()
    val audio = AudioOutputEngine()
    val serviceManager = ServiceManager(handleTable, audio, input)
    val presenter = DisplayPresenter()

    val nroBytes = CleanRoomHomebrewBuilder.buildAArch64DemoNro()
    val info = SwitchLoaders.loadNro(nroBytes, mem, GuestMemory.CODE_BASE)
    assertEquals("Nexus AArch64 Probe", info.nacp?.title)
    assertEquals("1.0.0", info.nacp?.displayVersion)

    mem.mapRegion(GuestMemory.STACK_TOP - GuestMemory.STACK_SIZE, GuestMemory.STACK_SIZE, GuestMemory.PERM_RW, GuestMemory.MemoryType.STACK)
    mem.mapRegion(GuestMemory.TLS_BASE, GuestMemory.PAGE_SIZE.toLong(), GuestMemory.PERM_RW, GuestMemory.MemoryType.THREAD_LOCAL)
    mem.mapRegion(GuestMemory.FRAMEBUFFER_BASE, 4L * 1024L * 1024L, GuestMemory.PERM_RW, GuestMemory.MemoryType.SHARED_MEMORY)

    val thread = scheduler.createThread(GuestMemory.CODE_BASE, 0L, GuestMemory.STACK_TOP - 16L, 44, 0, GuestMemory.TLS_BASE)
    var presentedWidth = 0
    var presentedHeight = 0
    var nonBlackPixels = 0
    val svc = SvcDispatcher(mem, handleTable, scheduler, serviceManager) { fbAddr, w, h ->
      presentedWidth = w
      presentedHeight = h
      val pixels = presenter.decodeRgba8888Pixels(mem, fbAddr, w, h)
      nonBlackPixels = pixels.count { (it and 0x00FFFFFF) != 0 }
    }

    cpu.runQuantum(thread.cpuState, mem, 450_000) { st, id -> svc.dispatch(st, thread, id) }

    assertEquals(CleanRoomHomebrewBuilder.DEMO_FB_WIDTH, presentedWidth)
    assertEquals(CleanRoomHomebrewBuilder.DEMO_FB_HEIGHT, presentedHeight)
    assertTrue("Expected AArch64 loop to render visible non-black pixels", nonBlackPixels > 10_000)
    assertTrue("Expected SVC 0x01 heap allocation + SVC 0x27 log", svc.svcCallCount >= 3L)
    assertTrue(DiagnosticLogger.dumpAsText().contains("Nexus AArch64 Kernel Probe Booted OK"))
  }

  @Test
  fun containerParsersLz4AndAesXtsWorkCorrectly() {
    val fileContent = "HELLO_NCA".encodeToByteArray()
    val nameBytes = "program.nca\u0000".encodeToByteArray()
    val totalSize = 16 + 24 + nameBytes.size + fileContent.size
    val pfs0 = ByteArray(totalSize)
    val bb = ByteBuffer.wrap(pfs0).order(ByteOrder.LITTLE_ENDIAN)
    bb.putInt(0, 0x30534650)
    bb.putInt(4, 1)
    bb.putInt(8, nameBytes.size)
    bb.putLong(16, 0L)
    bb.putLong(24, fileContent.size.toLong())
    bb.putInt(32, 0)
    nameBytes.copyInto(pfs0, 40)
    fileContent.copyInto(pfs0, 40 + nameBytes.size)

    val entries = SwitchLoaders.parsePfs0(pfs0)
    assertEquals(1, entries.size)
    assertEquals("program.nca", entries[0].name)
    assertEquals(fileContent.size.toLong(), entries[0].size)

    val srcLiteral = "SWITCH_NSO_TEST!".encodeToByteArray()
    val lz4 = ByteArray(2 + srcLiteral.size)
    lz4[0] = (15 shl 4).toByte()
    lz4[1] = 1
    srcLiteral.copyInto(lz4, 2)
    val decompressed = SwitchLoaders.decompressLz4(lz4, srcLiteral.size)
    assertArrayEquals(srcLiteral, decompressed)

    val keyHex = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
    val ks = KeyStore()
    assertEquals(1, ks.loadFromText("header_key = $keyHex"))
    assertTrue(ks.hasHeaderKey)

    val key1 = ks.getKey("header_key")!!.copyOfRange(0, 16)
    val key2 = ks.getKey("header_key")!!.copyOfRange(16, 32)
    val encK2 = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key2, "AES")) }
    val encK1 = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key1, "AES")) }
    val tweak0 = encK2.doFinal(ByteArray(16))
    val plainBlock = ByteArray(16) { (it + 1).toByte() }
    val xored = ByteArray(16) { i -> (plainBlock[i].toInt() xor tweak0[i].toInt()).toByte() }
    val encBlock = encK1.doFinal(xored)
    val sectorCipher = ByteArray(0x200)
    for (i in 0 until 16) {
      sectorCipher[i] = (encBlock[i].toInt() xor tweak0[i].toInt()).toByte()
    }
    val decrypted = ks.decryptNcaHeaderXts(sectorCipher, 0x200)!!
    assertArrayEquals(plainBlock, decrypted.copyOfRange(0, 16))
  }

  @Test
  fun gpfifoMaxwellShaderTranslatorIpcInputAndBenchmarksWork() = runBlocking {
    val gpfifo = GpfifoProcessor()
    val header = (0b001 shl 29) or (2 shl 16) or 0x035D
    val writes = gpfifo.processPushbuffer(intArrayOf(header, 0xAA, 0xBB))
    assertEquals(2, writes.size)
    assertEquals(1L, gpfifo.drawCallsProcessed)
    assertEquals(0xBB, gpfifo.readRegister(0x035E))
    assertTrue(gpfifo.swizzleOffsetBlockLinear(64, 8, 256) > 0)

    val tmpCache = createTempDirectory("spv_cache").toFile()
    val translator = MaxwellShaderTranslator(tmpCache)
    val maxwellWords = IntArray(24) { idx -> if (idx == 0) (5 shl 10) else idx }
    val first = translator.translateSync(maxwellWords)
    assertEquals(0x07230203, first.spirvWords[0])
    assertEquals(MaxwellShaderTranslator.ShaderStage.FRAGMENT, first.stage)
    assertTrue(!first.fromDiskCache)

    val second = translator.translateSync(maxwellWords)
    assertTrue(second.fromDiskCache)
    assertEquals(1, translator.cachedDiskShaderCount())

    val metrics = BenchmarkRunner.runAll(translator)
    assertEquals(5, metrics.size)
    tmpCache.deleteRecursively()

    val input = SwitchInputManager()
    input.setButton(SwitchButton.A, true, "UnitTest")
    input.setLeftStick(0.5f, -0.75f)
    assertEquals(1L, input.currentState.buttonsMask)
    assertEquals(0.5f, input.currentState.leftStickX, 0.001f)

    val mem = GuestMemory()
    mem.mapRegion(GuestMemory.TLS_BASE, 0x1000L, GuestMemory.PERM_RW, GuestMemory.MemoryType.THREAD_LOCAL)
    val ht = HandleTable()
    val sm = ServiceManager(ht, AudioOutputEngine(), input)
    val smHandle = sm.connectToPort("sm:")

    mem.write32(GuestMemory.TLS_BASE, IpcMessage.TYPE_REQUEST)
    mem.write32(GuestMemory.TLS_BASE + 4L, 6)
    mem.write32(GuestMemory.TLS_BASE + 16L, IpcMessage.CMIF_IN_MAGIC)
    mem.write32(GuestMemory.TLS_BASE + 20L, 0)
    mem.write32(GuestMemory.TLS_BASE + 24L, 1)
    mem.write32(GuestMemory.TLS_BASE + 28L, 0)
    mem.writeBytes(GuestMemory.TLS_BASE + 32L, "vi:u\u0000\u0000\u0000\u0000".encodeToByteArray())

    assertEquals(0, sm.handleSyncRequest(smHandle, mem, GuestMemory.TLS_BASE))
    val respW1 = mem.read32(GuestMemory.TLS_BASE + 4L)
    assertTrue((respW1 and (1 shl 31)) != 0)
    val movedHandle = mem.read32(GuestMemory.TLS_BASE + 12L)
    assertNotNull(ht.get(movedHandle))
  }
}
