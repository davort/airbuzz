package com.davort.airbuzz

import com.davort.airbuzz.rules.Settings
import com.davort.airbuzz.service.TimerRings
import com.davort.airbuzz.service.TimerRings.Post
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerRingsTest {
    private val notes = ArrayList<String>()
    private val timers = TimerRings { notes += it }
    private val clock = "com.google.android.deskclock"
    private val on = Settings(enabled = true, timerRing = true, apps = setOf(clock))

    private fun fire(settings: Settings = on) = timers.posted("timer", clock, 2147483640, "Firing", settings)

    @Test fun onlyTheRingingGoogleClockTimerStartsARing() {
        assertEquals(Post.OTHER, timers.posted("other", "other.clock", 2147483640, "Firing", on))
        assertEquals(Post.IGNORE, timers.posted("alarm", clock, 2147483645, "Firing", on))
        assertEquals(Post.IGNORE, timers.posted("timer", clock, 2147483640, null, on))
        assertEquals(Post.START, fire())
        assertFalse(timers.removed("alarm"))
        assertEquals(Post.IGNORE, fire())
        assertTrue(timers.removed("timer"))
        assertFalse(timers.removed("timer"))
    }

    @Test fun addingAMinuteStopsTheRingAndTheNextExpiryStartsAnother() {
        assertEquals(Post.START, fire())
        assertTrue(timers.removed("timer"))
        assertEquals(Post.IGNORE, timers.posted("countdown", clock, 2147483641, "Timers", on))
        assertEquals(Post.START, fire())
        assertFalse(timers.removed("countdown"))
        assertEquals(Post.STOP, timers.posted("timer", clock, 2147483640, "Timers", on))
    }

    @Test fun anUpdateAfterEnablingDoesNotReplayAnOldExpiry() {
        assertEquals(Post.QUIET, fire(Settings(enabled = true)))
        assertEquals(Post.IGNORE, fire(Settings(enabled = true)))
        assertEquals(Post.IGNORE, fire())
        timers.removed("timer")
        assertEquals(Post.IGNORE, fire(on.copy(enabled = false)))
        assertEquals(Post.IGNORE, fire())
    }

    @Test fun eachIgnoredGoogleClockNotificationLogsOnceWithItsReason() {
        fire(Settings(enabled = true))
        fire(Settings(enabled = true))
        timers.removed("timer")
        fire(on.copy(enabled = false))
        timers.removed("timer")
        timers.posted("alarm", clock, 2147483645, "Firing", on)
        timers.posted("alarm", clock, 2147483645, "Firing", on)
        timers.removed("alarm")
        timers.posted("alarm", clock, 2147483645, "Firing", on)
        assertEquals(Post.START, fire())
        assertEquals(listOf(
            "Google Clock timer ignored: Home says timers stay quiet",
            "Google Clock timer ignored: AirBuzz is off",
            "Google Clock notification ignored: ID 2147483645, channel Firing",
            "Google Clock notification ignored: ID 2147483645, channel Firing",
        ), notes)
    }

    @Test fun temporaryPauseAndQuietSettingsDoNotSilenceTimers() {
        val paused = on.copy(pausedUntil = Long.MAX_VALUE, quietInUse = true, quietHours = true, quietDnd = true, apps = emptySet())
        assertEquals(Post.START, fire(paused))
        timers.clear()
        assertFalse(timers.removed("timer"))
        assertEquals(Post.START, fire(paused))
    }
}
