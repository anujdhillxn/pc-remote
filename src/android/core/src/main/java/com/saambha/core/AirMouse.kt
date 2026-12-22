package com.saambha.core

import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Moves the [mouse] as the device turns, like a laser pointer: turning it left or right moves the
 * pointer sideways, and tilting where it [points] up or down moves it up or down, however it's held.
 * [points] is that direction along the device's axes: out of the top edge for a phone, along the
 * forearm for a watch.
 */
class AirMouse(private val mouse: Mouse, private val settings: Settings, private val points: Vector) {

    private var up = Vector(0f, 0f, 1f)
    private var lastNs = -1L
    private var restX = 0f  // what hasn't added up to a whole pixel yet
    private var restY = 0f

    /** Where gravity pulls (Sensor.TYPE_GRAVITY, which reads it as up), in m/s² along the device's axes. */
    fun gravity(x: Float, y: Float, z: Float) {
        Vector(x, y, z).unit()?.let { up = it }
    }

    /** The device turning at [x], [y], [z] rad/s about its axes (Sensor.TYPE_GYROSCOPE), at [timeNs] (uptime). */
    fun turn(x: Float, y: Float, z: Float, timeNs: Long) {
        val last = lastNs
        lastNs = timeNs
        if (last < 0) return
        val seconds = (timeNs - last) / 1e9f
        val rate = Vector(x, y, z)
        val leftward = rate dot up  // turning about the vertical
        // Turning about the level axis across where it points lifts that up.
        val upward = (points cross up).unit()?.let { rate dot it } ?: 0f
        restX -= steady(leftward) * seconds * settings.airMouseSpeed
        restY -= steady(upward) * seconds * settings.airMouseSpeed
        val dx = restX.toInt()
        val dy = restY.toInt()
        if (dx != 0 || dy != 0) {
            mouse.move(dx, dy, timeNs / 1_000_000)
            restX -= dx
            restY -= dy
        }
    }

    /** [rate] without the hand's tremble, so the pointer holds still in a steady hand. */
    private fun steady(rate: Float) = sign(rate) * maxOf(0f, abs(rate) - settings.airMouseDeadZone)
}

data class Vector(val x: Float, val y: Float, val z: Float) {
    infix fun dot(o: Vector) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vector) = Vector(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)

    /** This, one long; null if it has no direction. */
    fun unit(): Vector? {
        val length = sqrt(this dot this)
        return if (length > 0f) Vector(x / length, y / length, z / length) else null
    }
}
