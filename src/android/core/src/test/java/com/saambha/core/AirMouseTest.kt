package com.saambha.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AirMouseTest {

    private val mouse = RecordingMouse()
    private val settings = Settings(airMouseSpeed = 1000f, airMouseDeadZone = 0.02f)
    private var air = AirMouse(mouse, settings, points = Vector(0f, 1f, 0f))  // a phone

    private val ms = 1_000_000L

    /** Turns at [x], [y], [z] rad/s for [steps] readings 10ms apart, from [startMs]. */
    private fun turning(x: Float, y: Float, z: Float, steps: Int = 2, startMs: Long = 0) {
        repeat(steps + 1) { air.turn(x, y, z, (startMs + it * 10) * ms) }
    }

    @Test
    fun `lying flat, turning left moves the pointer left`() {
        air.gravity(0f, 0f, 9.81f)

        turning(0f, 0f, 1.02f)  // 1 rad/s past the dead zone: 10 pixels each 10ms

        assertEquals(listOf("move -10 0", "move -10 0"), mouse.done)
    }

    @Test
    fun `tilting the top up moves the pointer up`() {
        air.gravity(0f, 0f, 9.81f)

        turning(1.02f, 0f, 0f)

        assertEquals(listOf("move 0 -10", "move 0 -10"), mouse.done)
    }

    @Test
    fun `held upright, turning left is about the phone's long side`() {
        air.gravity(0f, 9.81f, 0f)

        turning(0f, 1.02f, 0f)

        assertEquals(listOf("move -10 0", "move -10 0"), mouse.done)
    }

    private fun onTheWrist() {
        air = AirMouse(mouse, settings, points = Vector(-1f, 0f, 0f))  // along the forearm, away from the crown
        air.gravity(0f, 0f, 9.81f)  // the arm level, the screen facing up
    }

    @Test
    fun `on the wrist, raising the arm moves the pointer up`() {
        onTheWrist()

        turning(0f, 1.02f, 0f)  // about the axis across the forearm (the watch's y), the hand's end rising

        assertEquals(listOf("move 0 -10", "move 0 -10"), mouse.done)
    }

    @Test
    fun `on the wrist, swinging the arm left moves the pointer left`() {
        onTheWrist()

        turning(0f, 0f, 1.02f)

        assertEquals(listOf("move -10 0", "move -10 0"), mouse.done)
    }

    @Test
    fun `turning about where it points (rolling the wrist) doesn't move it`() {
        onTheWrist()

        turning(1.5f, 0f, 0f)

        assertEquals(emptyList<String>(), mouse.done)
    }

    @Test
    fun `a steady hand's tremble doesn't move it`() {
        air.gravity(0f, 0f, 9.81f)

        turning(0.015f, -0.01f, 0.019f, steps = 100)

        assertEquals(emptyList<String>(), mouse.done)
    }

    @Test
    fun `slow turns add up to whole pixels`() {
        air.gravity(0f, 0f, 9.81f)

        turning(0f, 0f, -0.045f, steps = 4)  // 0.25 pixels right each 10ms

        assertEquals(listOf("move 1 0"), mouse.done)
    }

    @Test
    fun `says when each move happened, in ms`() {
        air.gravity(0f, 0f, 9.81f)

        turning(0f, 0f, 1.02f, startMs = 5000)

        assertEquals(listOf(5010L, 5020L), mouse.times)
    }
}
