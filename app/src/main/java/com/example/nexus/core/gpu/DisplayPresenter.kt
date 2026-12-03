package com.example.nexus.core.gpu

import android.graphics.Bitmap
import com.example.nexus.core.memory.GuestMemory

/**
 * Converts guest Switch RGBA8888 framebuffer memory into scaled Android Bitmaps
 * supporting adaptive resolution scaling (0.5x, 0.75x, 1.0x) for entry-level Mali GPUs.
 */
class DisplayPresenter {

  @Volatile var framesPresented: Long = 0L
    private set
  @Volatile var lastFrameTimeMs: Double = 0.0
    private set
  @Volatile var measuredFps: Double = 0.0
    private set

  private var lastPresentNanos: Long = 0L
  private var pixelScratch = IntArray(0)

  fun decodeRgba8888Pixels(
    memory: GuestMemory,
    fbAddress: Long,
    width: Int,
    height: Int,
  ): IntArray {
    val rawBytes = memory.readBytes(fbAddress, width * height * 4)
    val needed = width * height
    if (pixelScratch.size != needed) {
      pixelScratch = IntArray(needed)
    }

    var p = 0
    var b = 0
    while (p < needed) {
      val r = rawBytes[b].toInt() and 0xFF
      val g = rawBytes[b + 1].toInt() and 0xFF
      val bl = rawBytes[b + 2].toInt() and 0xFF
      val a = rawBytes[b + 3].toInt() and 0xFF
      pixelScratch[p] = (a shl 24) or (r shl 16) or (g shl 8) or bl
      p++
      b += 4
    }
    return pixelScratch
  }

  fun presentRgba8888(
    memory: GuestMemory,
    fbAddress: Long,
    width: Int,
    height: Int,
    resolutionScale: Float = 1.0f,
  ): Bitmap {
    val now = System.nanoTime()
    if (lastPresentNanos != 0L) {
      val dtMs = (now - lastPresentNanos) / 1_000_000.0
      lastFrameTimeMs = dtMs
      if (dtMs > 0.0) {
        measuredFps = (measuredFps * 0.8) + ((1000.0 / dtMs) * 0.2)
      }
    }
    lastPresentNanos = now
    framesPresented++

    val pixels = decodeRgba8888Pixels(memory, fbAddress, width, height)
    val baseBitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    if (resolutionScale in 0.25f..0.95f) {
      val scaledW = (width * resolutionScale).toInt().coerceAtLeast(32)
      val scaledH = (height * resolutionScale).toInt().coerceAtLeast(32)
      val scaled = Bitmap.createScaledBitmap(baseBitmap, scaledW, scaledH, true)
      baseBitmap.recycle()
      return scaled
    }
    return baseBitmap
  }

  fun resetStats() {
    framesPresented = 0L
    lastFrameTimeMs = 0.0
    measuredFps = 0.0
    lastPresentNanos = 0L
  }
}
