package com.example.nexus.core.cpu

import com.example.nexus.core.memory.GuestMemory

/**
 * Decoded basic-block cache analogous to a JIT IR block cache.
 * Eliminates redundant instruction fetches and decoding inside hot loops,
 * automatically invalidating when guest executable pages change generation.
 */
class Arm64BasicBlockCache(private val maxBlocks: Int = 2048) {

  data class DecodedBlock(
    val startPc: Long,
    val generation: Long,
    val instructions: List<Arm64Decoder.Insn>,
  )

  private val cache = object : LinkedHashMap<Long, DecodedBlock>(256, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, DecodedBlock>?): Boolean {
      return size > maxBlocks
    }
  }

  var cacheHits: Long = 0L
    private set
  var cacheMisses: Long = 0L
    private set

  @Synchronized
  fun getOrCompileBlock(pc: Long, memory: GuestMemory, maxBlockInsns: Int = 64): DecodedBlock {
    val gen = memory.currentCodeGeneration
    val existing = cache[pc]
    if (existing != null && existing.generation == gen) {
      cacheHits++
      return existing
    }

    cacheMisses++
    val insns = ArrayList<Arm64Decoder.Insn>(16)
    var curPc = pc
    for (i in 0 until maxBlockInsns) {
      val word = memory.fetchInstruction32(curPc)
      val decoded = Arm64Decoder.decode(word)
      insns.add(decoded)
      if (decoded.isTerminator) break
      curPc += 4L
    }
    val block = DecodedBlock(pc, gen, insns)
    cache[pc] = block
    return block
  }

  @Synchronized
  fun clear() {
    cache.clear()
    cacheHits = 0L
    cacheMisses = 0L
  }
}
