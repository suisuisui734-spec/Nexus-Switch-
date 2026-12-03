package com.example.nexus.platform

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThermalAdvisory(val label: String, val scaleMultiplier: Float, val maxFps: Int) {
  NOMINAL("Nominal", 1.0f, 60),
  LIGHT("Light Load", 1.0f, 60),
  MODERATE("Moderate — Scaling 0.75x", 0.75f, 45),
  SEVERE("Severe — Throttling 0.5x / 30 FPS", 0.5f, 30),
  CRITICAL("Critical — Minimum Load", 0.5f, 20),
}

data class ThermalSnapshot(
  val statusCode: Int = 0,
  val advisory: ThermalAdvisory = ThermalAdvisory.NOMINAL,
  val batteryTempCelsius: Float? = null,
)

/**
 * Monitors real Android PowerManager thermal status (API 29+) and battery temperature
 * to dynamically adjust adaptive resolution and frame pacing on entry-level devices.
 */
class ThermalPerformanceManager(private val context: Context) {

  private val _snapshot = MutableStateFlow(ThermalSnapshot())
  val snapshot: StateFlow<ThermalSnapshot> = _snapshot.asStateFlow()

  private var listenerRegistered = false
  private var thermalListener: Any? = null

  fun refreshAndRegister() {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val batteryTemp = readBatteryTempCelsius()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
      val code = runCatching { pm.currentThermalStatus }.getOrDefault(0)
      updateStatus(code, batteryTemp)
      if (!listenerRegistered) {
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
          updateStatus(status, readBatteryTempCelsius())
        }
        runCatching {
          pm.addThermalStatusListener(listener)
          thermalListener = listener
          listenerRegistered = true
        }
      }
    } else {
      _snapshot.value = ThermalSnapshot(0, ThermalAdvisory.NOMINAL, batteryTemp)
    }
  }

  private fun updateStatus(status: Int, tempC: Float?) {
    val advisory = when (status) {
      0 -> ThermalAdvisory.NOMINAL
      1 -> ThermalAdvisory.LIGHT
      2 -> ThermalAdvisory.MODERATE
      3 -> ThermalAdvisory.SEVERE
      else -> if (status >= 4) ThermalAdvisory.CRITICAL else ThermalAdvisory.NOMINAL
    }
    _snapshot.value = ThermalSnapshot(status, advisory, tempC)
  }

  private fun readBatteryTempCelsius(): Float? {
    return runCatching {
      val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
      val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
      if (tenths > 0) tenths / 10f else null
    }.getOrNull()
  }

  fun unregister() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && listenerRegistered) {
      val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
      val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener
      if (pm != null && listener != null) {
        runCatching { pm.removeThermalStatusListener(listener) }
      }
      listenerRegistered = false
    }
  }
}
