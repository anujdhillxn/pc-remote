package com.igbot.mobile

import org.junit.Assert.*
import org.junit.Test

class ReminderPolicyTest {
    @Test fun thresholdAndBackoff() {
        val hour = ReminderPolicy.HOUR
        var now = 100 * hour
        var state = ReminderPolicy.State()
        assertFalse(ReminderPolicy.due(9, 10, now, state))
        assertTrue(ReminderPolicy.due(10, 10, now, state))
        for (hours in listOf(1, 2, 4, 8, 8, 8)) {
            state = ReminderPolicy.afterNotification(now, state)
            assertEquals(now + hours * hour, state.nextAt)
            assertFalse(ReminderPolicy.due(100, 10, state.nextAt - 1, state))
            now = state.nextAt
            assertTrue(ReminderPolicy.due(10, 10, now, state))
        }
        assertFalse(ReminderPolicy.due(0, 10, now, state))
        state = ReminderPolicy.State() // worker resets only after a successful below-threshold read
        assertTrue(ReminderPolicy.due(10, 10, now, state))
        assertEquals(now + hour, ReminderPolicy.afterNotification(now, state).nextAt)
    }
    @Test fun persistedDeadlineDoesNotRestartOnEveryCheck() {
        val state = ReminderPolicy.afterNotification(1000, ReminderPolicy.State())
        val restored = ReminderPolicy.State(state.nextAt, state.step)
        for (minute in 1..59) assertFalse(ReminderPolicy.due(20, 10, 1000 + minute * 60000L, restored))
        assertTrue(ReminderPolicy.due(20, 10, restored.nextAt, restored))
    }
    @Test fun clockAndCorruptStepAreBounded() {
        assertTrue(ReminderPolicy.due(10, 10, 0, ReminderPolicy.State(100 * ReminderPolicy.HOUR, 3)))
        assertEquals(8 * ReminderPolicy.HOUR, ReminderPolicy.afterNotification(0, ReminderPolicy.State(0, 999)).nextAt)
        assertEquals(ReminderPolicy.HOUR, ReminderPolicy.afterNotification(0, ReminderPolicy.State(0, -9)).nextAt)
    }
    @Test fun addressValidation() {
        assertEquals("https://192.168.1.2:8770", Api.normalize(" 192.168.1.2:8770/ "))
        assertEquals("https://igbot.local", Api.normalize("https://igbot.local"))
        for (bad in listOf("file:///etc/passwd", "http://user:pass@192.168.1.2", "http://192.168.1.2/path", "http://192.168.1.2?x=1", "http://192.168.1.2:0", "http://192.168.1.2:99999")) {
            assertTrue("Reject $bad", runCatching { Api.normalize(bad) }.isFailure)
        }
    }
}
