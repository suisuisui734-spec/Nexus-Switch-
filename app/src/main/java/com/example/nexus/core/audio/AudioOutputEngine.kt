package com.example.nexus.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.nexus.platform.DiagnosticLogger

/**
 * Nintendo Switch audout:u 48 kHz 16-bit Stereo PCM output backend via Android AudioTrack.
 */
class AudioOutputEngine {

  companion object {
    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 2
  }

  private var audioTrack: AudioTrack? = null
  @Volatile var enabled: Boolean = true
  @Volatile var samplesSubmitted: Long = 0L
    private set
  @Volatile var isPlaying: Boolean = false
    private set

  @Synchronized
  fun ensureStarted() {
    if (!enabled || isPlaying) return
    runCatching {
      val minBuf = AudioTrack.getMinBufferSize(
        SAMPLE_RATE,
        AudioFormat.CHANNEL_OUT_STEREO,
        AudioFormat.ENCODING_PCM_16BIT,
      ).coerceAtLeast(4096)

      val track = AudioTrack.Builder()
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build(),
        )
        .setAudioFormat(
          AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build(),
        )
        .setBufferSizeInBytes(minBuf * 2)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

      track.play()
      audioTrack = track
      isPlaying = true
      DiagnosticLogger.info("AUDIO", "AudioTrack started (${SAMPLE_RATE}Hz stereo, buf=${minBuf * 2}B)")
    }.onFailure { err ->
      DiagnosticLogger.warn("AUDIO", "AudioTrack unavailable in current environment: ${err.message}")
      isPlaying = false
    }
  }

  fun submitPcm16(samples: ShortArray) {
    if (!enabled || samples.isEmpty()) return
    samplesSubmitted += samples.size / CHANNELS
    val track = audioTrack ?: return
    runCatching {
      track.write(samples, 0, samples.size, AudioTrack.WRITE_NON_BLOCKING)
    }
  }

  @Synchronized
  fun stopAndRelease() {
    runCatching {
      audioTrack?.stop()
      audioTrack?.release()
    }
    audioTrack = null
    isPlaying = false
  }
}
