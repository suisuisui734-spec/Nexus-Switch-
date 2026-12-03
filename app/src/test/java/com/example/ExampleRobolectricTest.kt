package com.example

import com.example.nexus.core.input.SwitchButton
import com.example.nexus.core.input.SwitchInputManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExampleRobolectricTest {

  @Test
  fun stringsResourceDeclaresNexusSwitchName() {
    val candidates = listOf(
      File("app/src/main/res/values/strings.xml"),
      File("src/main/res/values/strings.xml"),
    )
    val stringsFile = candidates.firstOrNull { it.exists() }
    assertTrue("Expected strings.xml to exist", stringsFile != null)
    val xml = stringsFile!!.readText()
    assertTrue(xml.contains("<string name=\"app_name\">Nexus Switch</string>"))
  }

  @Test
  fun controllerBindingSwapUpdatesState() {
    val manager = SwitchInputManager()
    manager.setButton(SwitchButton.PLUS, true)
    assertTrue((manager.currentState.buttonsMask and (1L shl SwitchButton.PLUS.bit)) != 0L)
    manager.setButton(SwitchButton.PLUS, false)
    assertEquals(0L, manager.currentState.buttonsMask)
  }
}
