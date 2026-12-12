package click.netzport.ntfyre

/*
 * Would an alert reach this phone and be noticed? Kept free of Android code so that it
 * can be tested; Watch gathers the facts and reports the result.
 */

/** From best to worst. */
enum class Level { OK, DEGRADED, SILENT, BLIND }

enum class Cause(val level: Level) {
    FULL_SCREEN(Level.DEGRADED),
    BATTERY(Level.DEGRADED),
    BACKGROUND(Level.DEGRADED),
    BACK_CHANNEL(Level.DEGRADED),
    NOTIFICATIONS_OFF(Level.SILENT),
    CHANNEL_BLOCKED(Level.SILENT),
    ALARM_VOLUME(Level.SILENT),
    TOTAL_SILENCE(Level.SILENT),
    REFUSED(Level.BLIND),
    OFFLINE(Level.BLIND),
}

/** One connection: the alerts of a topic, or its back channel. */
data class Stream(val topic: String, val back: Boolean, val lastSeen: Long, val refused: Boolean = false)

/** What the phone allows. */
data class Device(
    val notifications: Boolean = true,
    val channels: Boolean = true,
    val alarmVolume: Boolean = true,
    val totalSilence: Boolean = false,
    val fullScreen: Boolean = true,
    val batteryExempt: Boolean = true,
    val backgroundFree: Boolean = true,
)

data class Reason(val cause: Cause, val topics: List<String> = emptyList())

/** [fresh] is false as long as a stream has been quiet for a while, even if that is no problem yet. */
data class Health(val reasons: List<Reason> = emptyList(), val fresh: Boolean = true, val pending: Boolean = false) {
    val level: Level get() = reasons.maxOfOrNull { it.cause.level } ?: Level.OK

    /** Safe to say that all is quiet. */
    val clear: Boolean get() = level == Level.OK && fresh

    companion object {
        /** The server sends something every 45 s. */
        const val STALE = 120_000L
        /** Shorter gaps happen whenever the network changes. */
        const val GONE = 5 * 60_000L
        /** Time to connect before a freshly started service is judged. */
        const val GRACE = 60_000L

        fun assess(streams: List<Stream>, device: Device, now: Long, listeningSince: Long): Health {
            val starting = now - listeningSince < GRACE
            val gone = streams.filter { !it.refused && now - it.lastSeen > GONE }
            val judged = if (starting) emptyList() else gone
            fun topics(list: List<Stream>) = list.map { it.topic }.distinct()
            fun reason(cause: Cause, list: List<Stream>) = Reason(cause, topics(list)).takeIf { list.isNotEmpty() }
            fun reason(cause: Cause, applies: Boolean) = Reason(cause).takeIf { applies }

            return Health(
                reasons = listOfNotNull(
                    reason(Cause.REFUSED, streams.filter { it.refused && !it.back }),
                    reason(Cause.OFFLINE, judged.filter { !it.back }),
                    reason(Cause.NOTIFICATIONS_OFF, !device.notifications),
                    reason(Cause.CHANNEL_BLOCKED, !device.channels),
                    reason(Cause.ALARM_VOLUME, !device.alarmVolume),
                    reason(Cause.TOTAL_SILENCE, device.totalSilence),
                    reason(Cause.BACK_CHANNEL, judged.filter { it.back }),
                    reason(Cause.FULL_SCREEN, !device.fullScreen),
                    reason(Cause.BATTERY, !device.batteryExempt),
                    reason(Cause.BACKGROUND, !device.backgroundFree),
                ),
                fresh = streams.none { now - it.lastSeen > STALE },
                pending = starting && gone.isNotEmpty(),
            )
        }
    }
}

/** The alarm the app raises about itself, one level up every ten minutes while it receives nothing. */
data class Escalation(
    /** Priority reached so far; 0 before the first notification. */
    val stage: Int,
    /** Since when the next step is being counted. */
    val since: Long,
) {
    /**
     * What the escalation is now, judged by what the user did with its alert: an acknowledged or
     * muted one waits, a closed one starts over. A higher [stage] than before is to be announced.
     */
    fun next(status: Status?, closedAt: Long, rangAt: Long, now: Long): Escalation = when {
        status == Status.DONE && closedAt > since -> Escalation(0, closedAt)
        status == Status.WORKING || status == Status.MUTED -> this
        else -> {
            // Back from a mute or handed back: it has just rung, so count from there.
            val from = if (status == Status.OPEN) maxOf(since, rangAt) else since
            if (stage < TOP && now - from >= STEP) Escalation(stage + 1, now) else Escalation(stage, from)
        }
    }

    companion object {
        const val STEP = 10 * 60_000L
        /** Priority 5: siren and full screen. */
        const val TOP = 5
    }
}
