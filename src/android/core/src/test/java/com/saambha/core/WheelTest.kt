package com.saambha.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WheelTest {

    private val mouse = RecordingMouse()
    private val wheel = Wheel(mouse, Settings(scrollStepDp = 20f, crownNotchesPerTurn = 1f))

    @Test
    fun `sliding up scrolls down, a notch per step`() {
        wheel.slide(-15f, 0)
        wheel.slide(-30f, 16)

        assertEquals(listOf("scroll -2"), mouse.done)
        assertEquals(listOf(16L), mouse.times)
    }

    @Test
    fun `each slide starts afresh`() {
        wheel.slide(15f, 0)
        wheel.stop()
        wheel.slide(15f, 100)

        assertEquals(emptyList<String>(), mouse.done)
    }

    @Test
    fun `turning the crown scrolls, adding up small turns`() {
        wheel.turn(-0.6f, 0)
        wheel.turn(-0.6f, 10)
        wheel.turn(2f, 20)

        assertEquals(listOf("scroll -1", "scroll 1"), mouse.done)
    }
}
