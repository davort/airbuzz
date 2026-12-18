package com.davort.airbuzz.service

import com.davort.airbuzz.rules.Settings

/** Google Clock 9.3 uses the same channel and category for timers and alarms, but different IDs. */
class TimerRings {
    private val firing = HashSet<String>()

    enum class Post { START, STOP, IGNORE, OTHER }

    fun posted(key: String, pkg: String, id: Int, channel: String?, settings: Settings): Post {
        if (pkg != CLOCK) return Post.OTHER
        if (id == FIRING_TIMER && channel == "Firing") {
            // Even when disabled, remember the post until removal. An update isn't another expiry.
            return if (firing.add(key) && settings.enabled && settings.timerRing) Post.START else Post.IGNORE
        }
        if (firing.remove(key)) return Post.STOP
        // After +1 minute the countdown has no category and would otherwise pass the message filter.
        return if (channel == "Timers" || channel == "Firing" || id == FIRING_TIMER) Post.IGNORE else Post.OTHER
    }

    fun removed(key: String) = firing.remove(key)

    fun clear() = firing.clear()

    companion object {
        const val CLOCK = "com.google.android.deskclock"
        private const val FIRING_TIMER = 2147483640
    }
}
