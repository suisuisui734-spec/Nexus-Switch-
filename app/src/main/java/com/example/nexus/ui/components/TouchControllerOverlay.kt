package com.example.nexus.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.nexus.core.input.SwitchButton
import com.example.nexus.core.input.SwitchInputManager
import com.example.ui.theme.NexusCrimson
import com.example.ui.theme.NexusCyan
import com.example.ui.theme.ObsidianSurfaceElevated
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
fun TouchControllerOverlay(
  inputManager: SwitchInputManager,
  opacity: Float,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .alpha(opacity.coerceIn(0.25f, 1.0f))
      .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Shoulder buttons row: ZL/L on left, - / + in center, R/ZR on right
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TouchPadButton("ZL", NexusCyan, Modifier.size(width = 56.dp, height = 40.dp)) {
          inputManager.setButton(SwitchButton.ZL, it, "Touch Overlay")
        }
        TouchPadButton("L", NexusCyan, Modifier.size(width = 52.dp, height = 40.dp)) {
          inputManager.setButton(SwitchButton.L, it, "Touch Overlay")
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TouchPadButton("-", Color.LightGray, Modifier.size(48.dp)) {
          inputManager.setButton(SwitchButton.MINUS, it, "Touch Overlay")
        }
        TouchPadButton("+", Color.LightGray, Modifier.size(48.dp)) {
          inputManager.setButton(SwitchButton.PLUS, it, "Touch Overlay")
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TouchPadButton("R", NexusCrimson, Modifier.size(width = 52.dp, height = 40.dp)) {
          inputManager.setButton(SwitchButton.R, it, "Touch Overlay")
        }
        TouchPadButton("ZR", NexusCrimson, Modifier.size(width = 56.dp, height = 40.dp)) {
          inputManager.setButton(SwitchButton.ZR, it, "Touch Overlay")
        }
      }
    }

    // Main control deck: Left Stick + D-Pad | ABXY + Right Stick
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // Left cluster
      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        VirtualAnalogStick(
          accent = NexusCyan,
          tag = "left_analog_stick",
          onMove = { x, y -> inputManager.setLeftStick(x, y) },
        )
        DpadCluster(inputManager)
      }

      // Right cluster
      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        AbxyCluster(inputManager)
        VirtualAnalogStick(
          accent = NexusCrimson,
          tag = "right_analog_stick",
          onMove = { x, y -> inputManager.setRightStick(x, y) },
        )
      }
    }
  }
}

@Composable
private fun DpadCluster(inputManager: SwitchInputManager) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    TouchPadButton("▲", NexusCyan, Modifier.size(48.dp)) {
      inputManager.setButton(SwitchButton.DPAD_UP, it, "Touch Overlay")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      TouchPadButton("◀", NexusCyan, Modifier.size(48.dp)) {
        inputManager.setButton(SwitchButton.DPAD_LEFT, it, "Touch Overlay")
      }
      Spacer(Modifier.size(18.dp))
      TouchPadButton("▶", NexusCyan, Modifier.size(48.dp)) {
        inputManager.setButton(SwitchButton.DPAD_RIGHT, it, "Touch Overlay")
      }
    }
    TouchPadButton("▼", NexusCyan, Modifier.size(48.dp)) {
      inputManager.setButton(SwitchButton.DPAD_DOWN, it, "Touch Overlay")
    }
  }
}

@Composable
private fun AbxyCluster(inputManager: SwitchInputManager) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    TouchPadButton("X", NexusCrimson, Modifier.size(48.dp)) {
      inputManager.setButton(SwitchButton.X, it, "Touch Overlay")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      TouchPadButton("Y", NexusCrimson, Modifier.size(48.dp)) {
        inputManager.setButton(SwitchButton.Y, it, "Touch Overlay")
      }
      Spacer(Modifier.size(18.dp))
      TouchPadButton("A", NexusCrimson, Modifier.size(48.dp)) {
        inputManager.setButton(SwitchButton.A, it, "Touch Overlay")
      }
    }
    TouchPadButton("B", NexusCrimson, Modifier.size(48.dp)) {
      inputManager.setButton(SwitchButton.B, it, "Touch Overlay")
    }
  }
}

@Composable
private fun TouchPadButton(
  label: String,
  accent: Color,
  modifier: Modifier = Modifier,
  onPressChange: (Boolean) -> Unit,
) {
  var pressed by remember { mutableStateOf(false) }
  val haptics = LocalHapticFeedback.current
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .testTag("touch_btn_${label.lowercase()}")
      .clip(RoundedCornerShape(12.dp))
      .background(if (pressed) accent.copy(alpha = 0.38f) else ObsidianSurfaceElevated.copy(alpha = 0.9f))
      .border(1.5.dp, if (pressed) accent else accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
      .pointerInput(label) {
        awaitEachGesture {
          awaitFirstDown(requireUnconsumed = false)
          pressed = true
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onPressChange(true)
          do {
            val event = awaitPointerEvent()
          } while (event.changes.any { it.pressed })
          pressed = false
          onPressChange(false)
        }
      },
  ) {
    Text(
      text = label,
      color = if (pressed) Color.White else accent,
      style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
    )
  }
}

@Composable
private fun VirtualAnalogStick(
  accent: Color,
  tag: String,
  onMove: (Float, Float) -> Unit,
) {
  var knobOffset by remember { mutableStateOf(Offset.Zero) }
  val maxRadiusPx = 42f
  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
      .size(92.dp)
      .testTag(tag)
      .clip(CircleShape)
      .background(ObsidianSurfaceElevated.copy(alpha = 0.85f))
      .border(1.5.dp, accent.copy(alpha = 0.45f), CircleShape)
      .pointerInput(tag) {
        detectDragGestures(
          onDragEnd = {
            knobOffset = Offset.Zero
            onMove(0f, 0f)
          },
          onDragCancel = {
            knobOffset = Offset.Zero
            onMove(0f, 0f)
          },
          onDrag = { change, dragAmount ->
            change.consume()
            val candidate = knobOffset + dragAmount
            val dist = sqrt(candidate.x * candidate.x + candidate.y * candidate.y)
            val clamped = if (dist > maxRadiusPx) {
              Offset(candidate.x * maxRadiusPx / dist, candidate.y * maxRadiusPx / dist)
            } else {
              candidate
            }
            knobOffset = clamped
            onMove(clamped.x / maxRadiusPx, -clamped.y / maxRadiusPx)
          },
        )
      },
  ) {
    Box(
      modifier = Modifier
        .offset { IntOffset(knobOffset.x.roundToInt(), knobOffset.y.roundToInt()) }
        .size(40.dp)
        .clip(CircleShape)
        .background(accent.copy(alpha = 0.35f))
        .border(2.dp, accent, CircleShape),
    )
  }
}
