package com.davort.airbuzz.service

import com.davort.airbuzz.rules.Settings

/** Google Clock 9.3 uses the same channel and category for timers and alarms, but different IDs. */
class TimerRings(private val note: (String) -> Unit = {}) {
    private val firing = HashSet<String>()
    /** Other Google Clock notifications already logged as ignored, so their updates don't log again. */
    private val noted = HashSet<String>()

    /** QUIET is a new expiry while AirBuzz is on and Home says timers stay quiet, so Activity can show it. */
    enum class Post { START, QUIET, STOP, IGNORE, OTHER }

    fun posted(key: String, pkg: String, id: Int, channel: String?, settings: Settings): Post {
        if (pkg != CLOCK) return Post.OTHER
        if (id == FIRING_TIMER && channel == "Firing") {
            // Even when disabled, remember the post until removal. An update isn't another expiry.
            if (!firing.add(key)) return Post.IGNORE
            if (settings.enabled && settings.timerRing) return Post.START
            note("Google Clock timer ignored: ${if (settings.enabled) "Home says timers stay quiet" else "AirBuzz is off"}")
            return if (settings.enabled) Post.QUIET else Post.IGNORE
        }
        if (firing.remove(key)) return Post.STOP
        // After +1 minute the countdown has no category and would otherwise pass the message filter.
        if (channel != "Timers" && channel != "Firing" && id != FIRING_TIMER) return Post.OTHER
        if (noted.add(key)) note("Google Clock notification ignored: ID $id, channel $channel")
        return Post.IGNORE
    }

    fun removed(key: String): Boolean {
        noted.remove(key)
        return firing.remove(key)
    }

    fun clear() {
        firing.clear()
        noted.clear()
    }

    companion object {
        const val CLOCK = "com.google.android.deskclock"
        private const val FIRING_TIMER = 2147483640
    }
}
