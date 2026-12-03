package com.example.nexus.core.loader

import com.example.nexus.core.memory.GuestMemory
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Clean-room binary loaders & Switch container parsers:
 * - LZ4 raw block decompressor
 * - NRO0 (with ASET asset / NACP metadata)
 * - NSO0 (with LZ4 segment decompression)
 * - PFS0 (.nsp) & HFS0 (.xci) container parsers
 * - NCA3 header inspector
 */
object SwitchLoaders {

  data class NacpMetadata(
    val title: String,
    val publisher: String,
    val displayVersion: String,
    val titleIdHex: String,
  )

  data class NroInfo(
    val entryAddress: Long,
    val totalMappedSize: Long,
    val textSize: Int,
    val rodataSize: Int,
    val dataSize: Int,
    val bssSize: Int,
    val nacp: NacpMetadata?,
    val iconBytes: ByteArray?,
  )

  data class ContainerEntry(
    val name: String,
    val offset: Long,
    val size: Long,
  )

  data class NcaHeaderInfo(
    val isDecrypted: Boolean,
    val magic: String,
    val contentSize: Long,
    val titleIdHex: String,
    val contentType: String,
  )

  /**
   * Raw LZ4 block decompression for NSO0 compressed segments.
   */
  fun decompressLz4(src: ByteArray, uncompressedSize: Int): ByteArray {
    val dst = ByteArray(uncompressedSize)
    var sIdx = 0
    var dIdx = 0
    while (sIdx < src.size && dIdx < uncompressedSize) {
      val token = src[sIdx++].toInt() and 0xFF
      var litLen = token ushr 4
      if (litLen == 15) {
        while (sIdx < src.size) {
          val add = src[sIdx++].toInt() and 0xFF
          litLen += add
          if (add != 255) break
        }
      }
      if (litLen > 0) {
        val copyLen = minOf(litLen, src.size - sIdx, uncompressedSize - dIdx)
        System.arraycopy(src, sIdx, dst, dIdx, copyLen)
        sIdx += copyLen
        dIdx += copyLen
      }
      if (sIdx >= src.size || dIdx >= uncompressedSize) break

      val offset = (src[sIdx].toInt() and 0xFF) or ((src[sIdx + 1].toInt() and 0xFF) shl 8)
      sIdx += 2
      if (offset <= 0 || offset > dIdx) break

      var matchLen = (token and 0x0F) + 4
      if ((token and 0x0F) == 15) {
        while (sIdx < src.size) {
          val add = src[sIdx++].toInt() and 0xFF
          matchLen += add
          if (add != 255) break
        }
      }
      var matchPos = dIdx - offset
      val endPos = minOf(dIdx + matchLen, uncompressedSize)
      while (dIdx < endPos) {
        dst[dIdx++] = dst[matchPos++]
      }
    }
    return dst
  }

  /**
   * Parses and maps an NRO0 binary into GuestMemory at [loadBase].
   */
  fun loadNro(bytes: ByteArray, memory: GuestMemory, loadBase: Long = GuestMemory.CODE_BASE): NroInfo {
    require(bytes.size >= 0x80) { "NRO file too small (${bytes.size} bytes)" }
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    val magic = bb.getInt(0x10)
    require(magic == 0x304F524E) { "Invalid NRO0 magic: 0x${magic.toUInt().toString(16)}" }

    val totalFileSize = bb.getInt(0x18).toLong() and 0xFFFF_FFFFL
    val textOff = bb.getInt(0x20)
    val textSize = bb.getInt(0x24)
    val rodataOff = bb.getInt(0x28)
    val rodataSize = bb.getInt(0x2C)
    val dataOff = bb.getInt(0x30)
    val dataSize = bb.getInt(0x34)
    val bssSize = bb.getInt(0x38)

    val mappedSpan = alignUp4k(textOff.toLong() + textSize + rodataSize + dataSize + bssSize)
    memory.mapRegion(loadBase, mappedSpan, GuestMemory.PERM_RW, GuestMemory.MemoryType.CODE)

    if (textSize > 0 && textOff + textSize <= bytes.size) {
      memory.loadSegmentBytes(loadBase + textOff, bytes.copyOfRange(textOff, textOff + textSize))
      memory.protectRegion(loadBase + textOff, textSize.toLong(), GuestMemory.PERM_RX)
    }
    if (rodataSize > 0 && rodataOff + rodataSize <= bytes.size) {
      memory.loadSegmentBytes(loadBase + rodataOff, bytes.copyOfRange(rodataOff, rodataOff + rodataSize))
      memory.protectRegion(loadBase + rodataOff, rodataSize.toLong(), GuestMemory.PERM_READ)
    }
    if (dataSize > 0 && dataOff + dataSize <= bytes.size) {
      memory.loadSegmentBytes(loadBase + dataOff, bytes.copyOfRange(dataOff, dataOff + dataSize))
      memory.protectRegion(loadBase + dataOff, (dataSize + bssSize).toLong(), GuestMemory.PERM_RW)
    }

    // Check for ASET asset section appended after totalFileSize
    var nacp: NacpMetadata? = null
    var iconBytes: ByteArray? = null
    if (totalFileSize > 0 && totalFileSize + 0x38 <= bytes.size) {
      val asetOff = totalFileSize.toInt()
      if (bb.getInt(asetOff) == 0x54455341) { // "ASET"
        val iconRelOff = bb.getLong(asetOff + 0x08).toInt()
        val iconSize = bb.getLong(asetOff + 0x10).toInt()
        val nacpRelOff = bb.getLong(asetOff + 0x18).toInt()
        val nacpSize = bb.getLong(asetOff + 0x20).toInt()
        if (iconSize > 0 && asetOff + iconRelOff + iconSize <= bytes.size) {
          iconBytes = bytes.copyOfRange(asetOff + iconRelOff, asetOff + iconRelOff + iconSize)
        }
        if (nacpSize >= 0x3000 && asetOff + nacpRelOff + nacpSize <= bytes.size) {
          nacp = parseNacp(bytes.copyOfRange(asetOff + nacpRelOff, asetOff + nacpRelOff + nacpSize))
        }
      }
    }

    return NroInfo(
      entryAddress = loadBase,
      totalMappedSize = mappedSpan,
      textSize = textSize,
      rodataSize = rodataSize,
      dataSize = dataSize,
      bssSize = bssSize,
      nacp = nacp,
      iconBytes = iconBytes,
    )
  }

  /**
   * Parses and maps an NSO0 binary (decompressing LZ4 segments if flagged).
   */
  fun loadNso(bytes: ByteArray, memory: GuestMemory, loadBase: Long = GuestMemory.CODE_BASE): Long {
    require(bytes.size >= 0x100) { "NSO file too small" }
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val magic = bb.getInt(0x00)
    require(magic == 0x304F534E) { "Invalid NSO0 magic: 0x${magic.toUInt().toString(16)}" }

    val flags = bb.getInt(0x0C)
    val textFileOff = bb.getInt(0x10)
    val textMemOff = bb.getInt(0x14).toLong() and 0xFFFF_FFFFL
    val textSize = bb.getInt(0x18)

    val roFileOff = bb.getInt(0x20)
    val roMemOff = bb.getInt(0x24).toLong() and 0xFFFF_FFFFL
    val roSize = bb.getInt(0x28)

    val dataFileOff = bb.getInt(0x30)
    val dataMemOff = bb.getInt(0x34).toLong() and 0xFFFF_FFFFL
    val dataSize = bb.getInt(0x38)
    val bssSize = bb.getInt(0x3C)

    val textCompSize = bb.getInt(0x60)
    val roCompSize = bb.getInt(0x64)
    val dataCompSize = bb.getInt(0x68)

    val totalSpan = alignUp4k(dataMemOff + dataSize + bssSize)
    memory.mapRegion(loadBase, totalSpan, GuestMemory.PERM_RW, GuestMemory.MemoryType.CODE)

    fun extractSeg(fileOff: Int, compSize: Int, rawSize: Int, isComp: Boolean): ByteArray {
      if (rawSize <= 0) return ByteArray(0)
      return if (isComp) {
        decompressLz4(bytes.copyOfRange(fileOff, fileOff + compSize), rawSize)
      } else {
        bytes.copyOfRange(fileOff, fileOff + rawSize)
      }
    }

    val textBytes = extractSeg(textFileOff, textCompSize, textSize, (flags and 1) != 0)
    val roBytes = extractSeg(roFileOff, roCompSize, roSize, (flags and 2) != 0)
    val dataBytes = extractSeg(dataFileOff, dataCompSize, dataSize, (flags and 4) != 0)

    if (textBytes.isNotEmpty()) {
      memory.loadSegmentBytes(loadBase + textMemOff, textBytes)
      memory.protectRegion(loadBase + textMemOff, textBytes.size.toLong(), GuestMemory.PERM_RX)
    }
    if (roBytes.isNotEmpty()) {
      memory.loadSegmentBytes(loadBase + roMemOff, roBytes)
      memory.protectRegion(loadBase + roMemOff, roBytes.size.toLong(), GuestMemory.PERM_READ)
    }
    if (dataBytes.isNotEmpty()) {
      memory.loadSegmentBytes(loadBase + dataMemOff, dataBytes)
      memory.protectRegion(loadBase + dataMemOff, (dataBytes.size + bssSize).toLong(), GuestMemory.PERM_RW)
    }
    return totalSpan
  }

  fun parseNacp(nacpBytes: ByteArray): NacpMetadata {
    val title = readNullTermUtf8(nacpBytes, 0, 0x200).ifBlank { "Untitled Homebrew" }
    val publisher = readNullTermUtf8(nacpBytes, 0x200, 0x100).ifBlank { "Unknown Author" }
    val version = if (nacpBytes.size >= 0x3070) {
      readNullTermUtf8(nacpBytes, 0x3060, 0x10).ifBlank { "1.0.0" }
    } else "1.0.0"
    val titleIdHex = if (nacpBytes.size >= 0x3040) {
      val bb = ByteBuffer.wrap(nacpBytes).order(ByteOrder.LITTLE_ENDIAN)
      bb.getLong(0x3038).toULong().toString(16).padStart(16, '0').uppercase()
    } else "0100000000000000"
    return NacpMetadata(title, publisher, version, titleIdHex)
  }

  /**
   * Parses PFS0 (.nsp) container header table.
   */
  fun parsePfs0(bytes: ByteArray): List<ContainerEntry> {
    if (bytes.size < 16) return emptyList()
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    if (bb.getInt(0) != 0x30534650) return emptyList() // "PFS0"
    val fileCount = bb.getInt(4)
    val strTableSize = bb.getInt(8)
    val entryTableStart = 16
    val strTableStart = entryTableStart + fileCount * 24
    val dataStart = (strTableStart + strTableSize).toLong()
    if (strTableStart + strTableSize > bytes.size) return emptyList()

    val entries = ArrayList<ContainerEntry>(fileCount)
    for (i in 0 until fileCount) {
      val base = entryTableStart + i * 24
      val offset = bb.getLong(base)
      val size = bb.getLong(base + 8)
      val nameOff = bb.getInt(base + 16)
      val name = readNullTermUtf8(bytes, strTableStart + nameOff, strTableSize - nameOff)
      entries.add(ContainerEntry(name, dataStart + offset, size))
    }
    return entries
  }

  /**
   * Parses XCI cartridge header ("HEAD" at 0x100) and root HFS0 partition table.
   */
  fun parseXciHfs0(bytes: ByteArray): List<ContainerEntry> {
    if (bytes.size < 0x200) return emptyList()
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    if (bb.getInt(0x100) != 0x44414548) return emptyList() // "HEAD"
    val hfs0Offset = bb.getLong(0x130).toInt()
    if (hfs0Offset <= 0 || hfs0Offset + 16 > bytes.size) return emptyList()
    if (bb.getInt(hfs0Offset) != 0x30534648) return emptyList() // "HFS0"

    val fileCount = bb.getInt(hfs0Offset + 4)
    val strTableSize = bb.getInt(hfs0Offset + 8)
    val entryTableStart = hfs0Offset + 16
    val strTableStart = entryTableStart + fileCount * 64
    val dataStart = (strTableStart + strTableSize).toLong()
    if (strTableStart + strTableSize > bytes.size) return emptyList()

    val entries = ArrayList<ContainerEntry>(fileCount)
    for (i in 0 until fileCount) {
      val base = entryTableStart + i * 64
      val offset = bb.getLong(base)
      val size = bb.getLong(base + 8)
      val nameOff = bb.getInt(base + 16)
      val name = readNullTermUtf8(bytes, strTableStart + nameOff, strTableSize - nameOff)
      entries.add(ContainerEntry(name, dataStart + offset, size))
    }
    return entries
  }

  fun inspectNcaHeader(headerBytes: ByteArray, keyStore: KeyStore): NcaHeaderInfo {
    if (headerBytes.size < 0x400) {
      return NcaHeaderInfo(false, "TOO_SMALL", 0L, "0000000000000000", "Unknown")
    }
    val rawMagic = headerBytes.copyOfRange(0x200, 0x204).decodeToString()
    val working = if (rawMagic.startsWith("NCA")) {
      headerBytes
    } else {
      keyStore.decryptNcaHeaderXts(headerBytes.copyOfRange(0, minOf(headerBytes.size, 0xC00)))
        ?: return NcaHeaderInfo(false, "ENCRYPTED", 0L, "LOCKED_NO_KEYS", "Encrypted NCA (prod.keys required)")
    }
    val bb = ByteBuffer.wrap(working).order(ByteOrder.LITTLE_ENDIAN)
    val magic = working.copyOfRange(0x200, 0x204).decodeToString()
    val isDecrypted = magic.startsWith("NCA")
    val contentTypeCode = working[0x205].toInt() and 0xFF
    val contentType = when (contentTypeCode) {
      0 -> "Program"
      1 -> "Meta"
      2 -> "Control"
      3 -> "Manual"
      4 -> "Data"
      else -> "Type($contentTypeCode)"
    }
    val contentSize = if (isDecrypted) bb.getLong(0x208) else 0L
    val titleIdHex = if (isDecrypted) {
      bb.getLong(0x210).toULong().toString(16).padStart(16, '0').uppercase()
    } else "UNKNOWN"
    return NcaHeaderInfo(isDecrypted, magic, contentSize, titleIdHex, contentType)
  }

  private fun readNullTermUtf8(bytes: ByteArray, start: Int, maxLen: Int): String {
    if (start < 0 || start >= bytes.size) return ""
    val end = minOf(bytes.size, start + maxLen)
    var len = 0
    while (start + len < end && bytes[start + len] != 0.toByte()) len++
    return bytes.copyOfRange(start, start + len).decodeToString()
  }

  private fun alignUp4k(v: Long): Long = (v + 0xFFFL) and -0x1000L
}
