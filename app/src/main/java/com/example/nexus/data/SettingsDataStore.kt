package com.example.nexus.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nexusDataStore by preferencesDataStore(name = "nexus_settings")

data class GlobalSettings(
  val defaultResolutionScale: Float = 0.75f,
  val asyncShaderCompile: Boolean = true,
  val pipelineCacheEnabled: Boolean = true,
  val thermalAdaptiveThrottle: Boolean = true,
  val targetFpsLimit: Int = 60,
  val audioEnabled: Boolean = true,
  val touchOverlayOpacity: Float = 0.72f,
  val showTouchOverlay: Boolean = true,
  val gpuDriverMode: String = "Vulkan (Mali/Adreno Priority)",
)

class SettingsRepository(private val context: Context) {

  private object Keys {
    val RES_SCALE = floatPreferencesKey("res_scale")
    val ASYNC_SHADER = booleanPreferencesKey("async_shader")
    val PIPELINE_CACHE = booleanPreferencesKey("pipeline_cache")
    val THERMAL_THROTTLE = booleanPreferencesKey("thermal_throttle")
    val TARGET_FPS = intPreferencesKey("target_fps")
    val AUDIO_ENABLED = booleanPreferencesKey("audio_enabled")
    val TOUCH_OPACITY = floatPreferencesKey("touch_opacity")
    val SHOW_TOUCH = booleanPreferencesKey("show_touch")
    val GPU_DRIVER = stringPreferencesKey("gpu_driver")
  }

  val settings: Flow<GlobalSettings> = context.nexusDataStore.data.map { prefs ->
    GlobalSettings(
      defaultResolutionScale = prefs[Keys.RES_SCALE] ?: 0.75f,
      asyncShaderCompile = prefs[Keys.ASYNC_SHADER] ?: true,
      pipelineCacheEnabled = prefs[Keys.PIPELINE_CACHE] ?: true,
      thermalAdaptiveThrottle = prefs[Keys.THERMAL_THROTTLE] ?: true,
      targetFpsLimit = prefs[Keys.TARGET_FPS] ?: 60,
      audioEnabled = prefs[Keys.AUDIO_ENABLED] ?: true,
      touchOverlayOpacity = prefs[Keys.TOUCH_OPACITY] ?: 0.72f,
      showTouchOverlay = prefs[Keys.SHOW_TOUCH] ?: true,
      gpuDriverMode = prefs[Keys.GPU_DRIVER] ?: "Vulkan (Mali/Adreno Priority)",
    )
  }

  suspend fun updateSettings(transform: (GlobalSettings) -> GlobalSettings) {
    context.nexusDataStore.edit { prefs ->
      val current = GlobalSettings(
        defaultResolutionScale = prefs[Keys.RES_SCALE] ?: 0.75f,
        asyncShaderCompile = prefs[Keys.ASYNC_SHADER] ?: true,
        pipelineCacheEnabled = prefs[Keys.PIPELINE_CACHE] ?: true,
        thermalAdaptiveThrottle = prefs[Keys.THERMAL_THROTTLE] ?: true,
        targetFpsLimit = prefs[Keys.TARGET_FPS] ?: 60,
        audioEnabled = prefs[Keys.AUDIO_ENABLED] ?: true,
        touchOverlayOpacity = prefs[Keys.TOUCH_OPACITY] ?: 0.72f,
        showTouchOverlay = prefs[Keys.SHOW_TOUCH] ?: true,
        gpuDriverMode = prefs[Keys.GPU_DRIVER] ?: "Vulkan (Mali/Adreno Priority)",
      )
      val next = transform(current)
      prefs[Keys.RES_SCALE] = next.defaultResolutionScale
      prefs[Keys.ASYNC_SHADER] = next.asyncShaderCompile
      prefs[Keys.PIPELINE_CACHE] = next.pipelineCacheEnabled
      prefs[Keys.THERMAL_THROTTLE] = next.thermalAdaptiveThrottle
      prefs[Keys.TARGET_FPS] = next.targetFpsLimit
      prefs[Keys.AUDIO_ENABLED] = next.audioEnabled
      prefs[Keys.TOUCH_OPACITY] = next.touchOverlayOpacity
      prefs[Keys.SHOW_TOUCH] = next.showTouchOverlay
      prefs[Keys.GPU_DRIVER] = next.gpuDriverMode
    }
  }
}
