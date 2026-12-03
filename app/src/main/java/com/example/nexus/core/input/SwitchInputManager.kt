package com.example.nexus.core.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Nintendo Switch HID controller state & Android KeyEvent / MotionEvent / Touch mapper.
 */
enum class SwitchButton(val bit: Int, val label: String) {
  A(0, "A"),
  B(1, "B"),
  X(2, "X"),
  Y(3, "Y"),
  L_STICK(4, "L3"),
  R_STICK(5, "R3"),
  L(6, "L"),
  R(7, "R"),
  ZL(8, "ZL"),
  ZR(9, "ZR"),
  PLUS(10, "+"),
  MINUS(11, "-"),
  DPAD_LEFT(12, "Left"),
  DPAD_UP(13, "Up"),
  DPAD_RIGHT(14, "Right"),
  DPAD_DOWN(15, "Down"),
}

data class HidInputState(
  val buttonsMask: Long = 0L,
  val leftStickX: Float = 0f,
  val leftStickY: Float = 0f,
  val rightStickX: Float = 0f,
  val rightStickY: Float = 0f,
  val activeDeviceName: String = "Virtual Touch Controller",
)

class SwitchInputManager {

  private val _state = MutableStateFlow(HidInputState())
  val state: StateFlow<HidInputState> = _state.asStateFlow()

  val currentState: HidInputState
    get() = _state.value

  // Customizable Android KeyCode -> SwitchButton mapping
  private val keyBindings = LinkedHashMap<Int, SwitchButton>().apply {
    put(KeyEvent.KEYCODE_BUTTON_B, SwitchButton.A) // Standard Xbox-style physical mapping -> Switch A
    put(KeyEvent.KEYCODE_BUTTON_A, SwitchButton.B)
    put(KeyEvent.KEYCODE_BUTTON_Y, SwitchButton.X)
    put(KeyEvent.KEYCODE_BUTTON_X, SwitchButton.Y)
    put(KeyEvent.KEYCODE_BUTTON_L1, SwitchButton.L)
    put(KeyEvent.KEYCODE_BUTTON_R1, SwitchButton.R)
    put(KeyEvent.KEYCODE_BUTTON_L2, SwitchButton.ZL)
    put(KeyEvent.KEYCODE_BUTTON_R2, SwitchButton.ZR)
    put(KeyEvent.KEYCODE_BUTTON_THUMBL, SwitchButton.L_STICK)
    put(KeyEvent.KEYCODE_BUTTON_THUMBR, SwitchButton.R_STICK)
    put(KeyEvent.KEYCODE_BUTTON_START, SwitchButton.PLUS)
    put(KeyEvent.KEYCODE_BUTTON_SELECT, SwitchButton.MINUS)
    put(KeyEvent.KEYCODE_DPAD_LEFT, SwitchButton.DPAD_LEFT)
    put(KeyEvent.KEYCODE_DPAD_UP, SwitchButton.DPAD_UP)
    put(KeyEvent.KEYCODE_DPAD_RIGHT, SwitchButton.DPAD_RIGHT)
    put(KeyEvent.KEYCODE_DPAD_DOWN, SwitchButton.DPAD_DOWN)
  }

  fun setButton(button: SwitchButton, pressed: Boolean, sourceName: String? = null) {
    val cur = _state.value
    val bitMask = 1L shl button.bit
    val nextMask = if (pressed) cur.buttonsMask or bitMask else cur.buttonsMask and bitMask.inv()
    _state.value = cur.copy(
      buttonsMask = nextMask,
      activeDeviceName = sourceName ?: cur.activeDeviceName,
    )
  }

  fun setLeftStick(x: Float, y: Float) {
    _state.value = _state.value.copy(
      leftStickX = x.coerceIn(-1f, 1f),
      leftStickY = y.coerceIn(-1f, 1f),
    )
  }

  fun setRightStick(x: Float, y: Float) {
    _state.value = _state.value.copy(
      rightStickX = x.coerceIn(-1f, 1f),
      rightStickY = y.coerceIn(-1f, 1f),
    )
  }

  fun rebindKey(androidKeyCode: Int, switchButton: SwitchButton) {
    keyBindings[androidKeyCode] = switchButton
  }

  fun getBindings(): Map<Int, SwitchButton> = keyBindings.toMap()

  fun handleKeyEvent(event: KeyEvent): Boolean {
    val mapped = keyBindings[event.keyCode] ?: return false
    val isDown = event.action == KeyEvent.ACTION_DOWN
    val devName = event.device?.name ?: "Physical Controller"
    setButton(mapped, isDown, devName)
    return true
  }

  fun handleMotionEvent(event: MotionEvent): Boolean {
    if ((event.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) return false
    val lx = deadzone(event.getAxisValue(MotionEvent.AXIS_X))
    val ly = deadzone(event.getAxisValue(MotionEvent.AXIS_Y))
    val rx = deadzone(event.getAxisValue(MotionEvent.AXIS_Z))
    val ry = deadzone(event.getAxisValue(MotionEvent.AXIS_RZ))
    val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
    val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
    val lt = event.getAxisValue(MotionEvent.AXIS_LTRIGGER)
    val rt = event.getAxisValue(MotionEvent.AXIS_RTRIGGER)

    val cur = _state.value
    var mask = cur.buttonsMask
    fun applyBit(btn: SwitchButton, on: Boolean) {
      val b = 1L shl btn.bit
      mask = if (on) mask or b else mask and b.inv()
    }
    applyBit(SwitchButton.DPAD_LEFT, hatX < -0.5f)
    applyBit(SwitchButton.DPAD_RIGHT, hatX > 0.5f)
    applyBit(SwitchButton.DPAD_UP, hatY < -0.5f)
    applyBit(SwitchButton.DPAD_DOWN, hatY > 0.5f)
    applyBit(SwitchButton.ZL, lt > 0.35f)
    applyBit(SwitchButton.ZR, rt > 0.35f)

    _state.value = cur.copy(
      buttonsMask = mask,
      leftStickX = lx,
      leftStickY = ly,
      rightStickX = rx,
      rightStickY = ry,
      activeDeviceName = event.device?.name ?: "Physical Controller",
    )
    return true
  }

  private fun deadzone(v: Float, threshold: Float = 0.08f): Float {
    return if (kotlin.math.abs(v) < threshold) 0f else v.coerceIn(-1f, 1f)
  }

  fun reset() {
    _state.value = HidInputState()
  }
}
