package com.example.nexus.core.loader

import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Clean-room user-supplied Switch key store (prod.keys / title.keys).
 * Zero proprietary keys are bundled; all cryptographic keys must be imported by the user.
 * Includes standard IEEE P1619 AES-128-XTS decryption using JCA AES/ECB/NoPadding.
 */
class KeyStore {

  private val keys = LinkedHashMap<String, ByteArray>()

  val keyCount: Int
    get() = keys.size

  val hasHeaderKey: Boolean
    get() = keys["header_key"]?.size == 32

  fun loadFromText(content: String): Int {
    var parsed = 0
    content.lineSequence().forEach { rawLine ->
      val line = rawLine.substringBefore('#').trim()
      if (line.isEmpty()) return@forEach
      val eq = line.indexOf('=')
      if (eq <= 0) return@forEach
      val name = line.substring(0, eq).trim().lowercase()
      val hex = line.substring(eq + 1).trim().replace(" ", "")
      if (hex.length % 2 == 0 && hex.isNotEmpty() && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        val bytes = hexToBytes(hex)
        if (bytes.size == 16 || bytes.size == 32) {
          keys[name] = bytes
          parsed++
        }
      }
    }
    return parsed
  }

  fun loadFromFile(file: File): Int {
    if (!file.exists()) return 0
    return loadFromText(file.readText())
  }

  fun getKey(name: String): ByteArray? = keys[name.lowercase()]

  fun summary(): KeyStoreSummary {
    val keyAreaCount = keys.keys.count { it.startsWith("key_area_key_application_") }
    val titleKekCount = keys.keys.count { it.startsWith("titlekek_") }
    return KeyStoreSummary(
      totalKeys = keys.size,
      hasHeaderKey = hasHeaderKey,
      keyAreaKeysPresent = keyAreaCount,
      titleKeksPresent = titleKekCount,
    )
  }

  /**
   * Standard AES-128-XTS decryption (IEEE 1619) with Nintendo Switch big-endian sector tweak.
   */
  fun decryptNcaHeaderXts(encryptedHeader: ByteArray, sectorSize: Int = 0x200): ByteArray? {
    val headerKey = getKey("header_key") ?: return null
    if (headerKey.size != 32) return null

    val key1 = headerKey.copyOfRange(0, 16)
    val key2 = headerKey.copyOfRange(16, 32)
    val cipher1 = Cipher.getInstance("AES/ECB/NoPadding").apply {
      init(Cipher.DECRYPT_MODE, SecretKeySpec(key1, "AES"))
    }
    val cipher2 = Cipher.getInstance("AES/ECB/NoPadding").apply {
      init(Cipher.ENCRYPT_MODE, SecretKeySpec(key2, "AES"))
    }

    val out = ByteArray(encryptedHeader.size)
    val sectorCount = encryptedHeader.size / sectorSize
    val tweak = ByteArray(16)
    val block = ByteArray(16)

    for (sector in 0 until sectorCount) {
      // Nintendo XTS uses big-endian 64-bit sector index in lower bytes [8..15]
      tweak.fill(0)
      var s = sector.toLong()
      for (i in 15 downTo 8) {
        tweak[i] = (s and 0xFF).toByte()
        s = s ushr 8
      }
      var xtsTweak = cipher2.doFinal(tweak)

      val sectorStart = sector * sectorSize
      for (off in 0 until sectorSize step 16) {
        val pos = sectorStart + off
        for (i in 0 until 16) {
          block[i] = (encryptedHeader[pos + i].toInt() xor xtsTweak[i].toInt()).toByte()
        }
        val dec = cipher1.doFinal(block)
        for (i in 0 until 16) {
          out[pos + i] = (dec[i].toInt() xor xtsTweak[i].toInt()).toByte()
        }
        xtsTweak = multiplyTweakByAlpha(xtsTweak)
      }
    }
    return out
  }

  private fun multiplyTweakByAlpha(tweak: ByteArray): ByteArray {
    val next = ByteArray(16)
    var carry = 0
    for (i in 0 until 16) {
      val b = tweak[i].toInt() and 0xFF
      next[i] = (((b shl 1) or carry) and 0xFF).toByte()
      carry = (b ushr 7) and 1
    }
    if (carry != 0) {
      next[0] = (next[0].toInt() xor 0x87).toByte()
    }
    return next
  }

  private fun hexToBytes(hex: String): ByteArray {
    val out = ByteArray(hex.length / 2)
    for (i in out.indices) {
      val hi = Character.digit(hex[i * 2], 16)
      val lo = Character.digit(hex[i * 2 + 1], 16)
      out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
  }

  data class KeyStoreSummary(
    val totalKeys: Int,
    val hasHeaderKey: Boolean,
    val keyAreaKeysPresent: Int,
    val titleKeksPresent: Int,
  )
}
