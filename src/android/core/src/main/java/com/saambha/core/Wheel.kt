package com.saambha.core

/** The mouse's wheel: a finger sliding on the phone's strip, or the watch's crown turning. */
class Wheel(private val mouse: Mouse, private val settings: Settings) {

    private var rest = 0f  // what hasn't added up to a notch yet

    /** A finger slid [dy] dp. The page follows it: sliding up scrolls down. */
    fun slide(dy: Float, timeMs: Long) = add(dy / settings.scrollStepDp, timeMs)

    /** The crown turned by [amount] (MotionEvent.AXIS_SCROLL): positive is towards the top. */
    fun turn(amount: Float, timeMs: Long) = add(amount * settings.crownNotchesPerTurn, timeMs)

    /** The finger lifted: the next slide starts afresh. */
    fun stop() {
        rest = 0f
    }

    private fun add(notches: Float, timeMs: Long) {
        rest += notches
        val whole = rest.toInt()
        if (whole != 0) {
            mouse.scroll(whole, timeMs)
            rest -= whole
        }
    }
}
