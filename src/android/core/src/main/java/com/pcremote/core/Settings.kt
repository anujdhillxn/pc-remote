package com.pcremote.core

/** Every tunable value for finding and talking to the PC Remote server, in one place. */
data class Settings(
    val port: Int = 8770,
    val scanThreads: Int = 48,
    val portTimeoutMs: Int = 400,
    val wifiTimeoutSeconds: Long = 8,
    val connectTimeoutMs: Int = 5_000,
    val readTimeoutMs: Int = 10_000,
    val discoverConnectTimeoutMs: Int = 2_000,
    val discoverReadTimeoutMs: Int = 3_000,
    val pairReadTimeoutMs: Int = 135_000,  // desktop confirmation followed by administrator authentication
    val pingSeconds: Long = 10,
)
