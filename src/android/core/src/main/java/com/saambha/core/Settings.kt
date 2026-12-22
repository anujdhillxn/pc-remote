package com.saambha.core

/** Every tunable value for finding and talking to the saambha server, in one place. */
data class Settings(
    val port: Int = 8770,
    val scanThreads: Int = 48,
    val portTimeoutMs: Int = 400,
    val wifiTimeoutSeconds: Long = 8,
    val connectTimeoutMs: Int = 5_000,
    val readTimeoutMs: Int = 10_000,
    val discoverConnectTimeoutMs: Int = 2_000,
    val discoverReadTimeoutMs: Int = 3_000,
    val pairReadTimeoutMs: Int = 75_000,  // the desktop waits up to 60s for Allow
    val commandReadTimeoutMs: Int = 130_000,  // the server waits for Claude to finish (up to ~120s)
    // The air mouse.
    val airMouseSpeed: Float = 1500f,  // desktop pixels per radian it turns (before the desktop's acceleration)
    val airMouseDeadZone: Float = 0.02f,  // rad/s of turning taken for a steady hand's tremble
    val gyroPeriodUs: Int = 8_000,  // how often the gyroscope reports
    val scrollStepDp: Float = 24f,  // how far a finger slides on the phone's wheel per notch
    val crownNotchesPerTurn: Float = 1f,  // per unit of the crown's AXIS_SCROLL
    val mousePingSeconds: Long = 10,
)
