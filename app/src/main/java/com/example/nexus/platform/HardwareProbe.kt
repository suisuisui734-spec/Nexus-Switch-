package com.example.nexus.platform

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

data class DeviceHardwareReport(
  val deviceModel: String,
  val socChipset: String,
  val cpuAbis: List<String>,
  val isArm64Host: Boolean,
  val cpuCoreCount: Int,
  val totalRamMb: Long,
  val availableRamMb: Long,
  val vulkanSupported: Boolean,
  val vulkanHardwareLevel: Int,
  val vulkanVersionLabel: String,
  val gpuVendorProfile: String,
  val recommendedProfile: String,
)

/**
 * Probes actual Android host SoC, CPU ABI, RAM, and Vulkan hardware capabilities.
 * Prioritizes MediaTek / Mali and Qualcomm / Adreno profiles without fabricating telemetry.
 */
object HardwareProbe {

  fun inspect(context: Context): DeviceHardwareReport {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)

    val totalRamMb = memInfo.totalMem / (1024L * 1024L)
    val availRamMb = memInfo.availMem / (1024L * 1024L)

    val pm = context.packageManager
    val vulkanSupported = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
    val vulkanLevel = pm.systemAvailableFeatures
      .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }?.version ?: 0
    val vulkanRawVer = pm.systemAvailableFeatures
      .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }?.version ?: 0

    val vulkanVerStr = if (vulkanRawVer > 0) {
      val major = (vulkanRawVer ushr 22) and 0x3FF
      val minor = (vulkanRawVer ushr 12) and 0x3FF
      val patch = vulkanRawVer and 0xFFF
      "Vulkan $major.$minor.$patch"
    } else if (vulkanSupported) {
      "Vulkan Supported (Level $vulkanLevel)"
    } else {
      "No Vulkan Feature Reported"
    }

    val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim()
    } else {
      Build.HARDWARE
    }

    val hwLower = "${Build.HARDWARE} ${Build.BOARD} $socModel".lowercase()
    val gpuProfile = when {
      hwLower.contains("mt") || hwLower.contains("mediatek") || hwLower.contains("dimensity") || hwLower.contains("helio") ->
        "MediaTek / ARM Mali Profile (Async Shader + Pipeline Cache + 0.75x Adaptive)"
      hwLower.contains("qcom") || hwLower.contains("qualcomm") || hwLower.contains("snapdragon") || hwLower.contains("adreno") ->
        "Qualcomm / Adreno Profile (Vulkan Descriptor Indexing + 0.75x-1.0x)"
      hwLower.contains("exynos") || hwLower.contains("tensor") ->
        "ARM Mali / Xclipse Profile (Async Shader + Conservative Memory)"
      else ->
        "Generic Android Profile (${Build.HARDWARE})"
    }

    val abis = Build.SUPPORTED_ABIS.toList()
    val isArm64 = abis.any { it.contains("arm64") }

    val recommended = when {
      totalRamMb in 1..4200 -> "Entry-Level Preset: 0.5x-0.75x Scale, Async Shader, 30 FPS Cap"
      !isArm64 -> "Non-ARM64 Host (${abis.firstOrNull() ?: "unknown"}): Interpreter Mode Only"
      else -> "Balanced Preset: 0.75x Scale, Pipeline Cache, Thermal-Aware VSync"
    }

    return DeviceHardwareReport(
      deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
      socChipset = socModel.ifBlank { Build.HARDWARE },
      cpuAbis = abis,
      isArm64Host = isArm64,
      cpuCoreCount = Runtime.getRuntime().availableProcessors(),
      totalRamMb = totalRamMb,
      availableRamMb = availRamMb,
      vulkanSupported = vulkanSupported,
      vulkanHardwareLevel = vulkanLevel,
      vulkanVersionLabel = vulkanVerStr,
      gpuVendorProfile = gpuProfile,
      recommendedProfile = recommended,
    )
  }

  fun readCpuMaxFrequenciesKhz(): List<Int> {
    val cores = Runtime.getRuntime().availableProcessors()
    return (0 until cores).map { cpu ->
      runCatching {
        File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq")
          .takeIf { it.exists() && it.canRead() }
          ?.readText()?.trim()?.toIntOrNull() ?: 0
      }.getOrDefault(0)
    }
  }
}
