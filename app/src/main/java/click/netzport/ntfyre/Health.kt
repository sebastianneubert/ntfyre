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
    /** The app may not read the name of the Wi-Fi, or not in the background. */
    WIFI_NAME(Level.DEGRADED),
    /** It may only know roughly where the phone is, which is not enough for the name. */
    WIFI_APPROXIMATE(Level.DEGRADED),
    /** Location is off for the whole device, so that nobody gets the name. */
    LOCATION_OFF(Level.DEGRADED),
    /** Nothing is in the way, and there is still no name. */
    WIFI_UNREADABLE(Level.DEGRADED),
    /** "Only reachable at home" is on, but not where that is. */
    WIFI_UNSET(Level.DEGRADED),
    PING(Level.DEGRADED),
    NOTIFICATIONS_OFF(Level.SILENT),
    CHANNEL_BLOCKED(Level.SILENT),
    ALARM_VOLUME(Level.SILENT),
    TOTAL_SILENCE(Level.SILENT),
    SENDER_QUIET(Level.BLIND),
    REFUSED(Level.BLIND),
    OFFLINE(Level.BLIND),
}

/** How long things take; tests shrink them. */
data class Timing(
    /** The server sends something every 45 s. */
    val stale: Long = 120_000,
    /** Shorter gaps happen whenever the network changes. */
    val gone: Long = 5 * 60_000,
    /** Time to connect before a freshly started service is judged. */
    val grace: Long = 60_000,
    /** From one step of the escalation to the next. */
    val step: Long = 10 * 60_000,
    /** What a last, silent attempt to connect gets before the first alert of an outage. */
    val lastTry: Long = 30_000,
    /** How often a test message goes over a back channel; ntfy.sh allows 250 messages a day. */
    val pingEvery: Long = 60 * 60_000,
    /** How long it may take to come back. */
    val pingTimeout: Long = 30_000,
    /** What a minute of the sender's heartbeat period lasts. */
    val minute: Long = 60_000,
    /** How often the running service looks. */
    val check: Long = 30_000,
    /** How often the watchdog looks, even if nothing else does. */
    val watchdog: Long = 15 * 60_000,
) {
    companion object {
        /**
         * For device tests. [stale] and [gone] stay above the 45 s between two keepalives of a
         * server, or every healthy stream would count as lost.
         */
        val FAST = Timing(
            stale = 50_000, gone = 60_000, grace = 10_000, step = 20_000, lastTry = 10_000, pingEvery = 120_000,
            pingTimeout = 10_000, minute = 3_000, check = 5_000, watchdog = 60_000,
        )

        /** What the app runs with. */
        @Volatile
        var current = Timing()
    }
}

/** One connection: the alerts of a topic, or its back channel. */
data class Stream(
    val topic: String,
    val back: Boolean,
    val lastSeen: Long,
    val refused: Boolean = false,
    /** Its server is only reachable on a Wi-Fi the phone is not on, so silence is expected. */
    val away: Boolean = false,
    /** The last test message over this back channel did not come back. */
    val echoLost: Boolean = false,
    /** The sender promised a sign of life on this topic and has not given one. */
    val senderQuiet: Boolean = false,
    /** Just opened anew after a silence: not judged until its time to connect is over. */
    val reconnecting: Boolean = false,
)

/** [ssid] is null if the name of the current Wi-Fi cannot be read; then assume the worst: at home. */
fun isAway(home: String, onWifi: Boolean, ssid: String?) = home.isNotBlank() && (!onWifi || (ssid != null && ssid != home))

/** What Android wants before it tells the name of the Wi-Fi. */
data class WifiAccess(
    val precise: Boolean = true,
    val approximate: Boolean = true,
    /** Also in the background, which is when it matters. */
    val always: Boolean = true,
    /** The switch for the whole device. */
    val locationOn: Boolean = true,
) {
    fun problem(): Cause? = when {
        !precise && approximate -> Cause.WIFI_APPROXIMATE
        !precise || !always -> Cause.WIFI_NAME
        !locationOn -> Cause.LOCATION_OFF
        else -> null
    }
}

/**
 * What keeps "only reachable at home" from working, given the names of the home Wi-Fis in use. Without
 * a name [isAway] assumes that the phone is at home, so nothing else would tell.
 */
fun wifiProblem(homes: Collection<String>, access: WifiAccess, onWifi: Boolean, ssid: String?): Cause? = when {
    homes.isEmpty() -> null
    access.problem() != null -> access.problem()
    homes.any { it.isBlank() } -> Cause.WIFI_UNSET
    onWifi && ssid == null -> Cause.WIFI_UNREADABLE
    else -> null
}

/**
 * The connections of [jobs] that have been silent for longer than a living one ever is. A job is
 * named by its topic, followed by "alerts" or "ack:" for the back channel.
 */
fun silentJobs(jobs: Collection<String>, lastSeen: (topic: String, back: Boolean) -> Long, now: Long, timing: Timing = Timing.current) =
    jobs.filter { now - lastSeen(it.substringBefore(' '), " ack:" in it) > timing.stale }

/** What the phone allows. */
data class Device(
    val notifications: Boolean = true,
    val channels: Boolean = true,
    val alarmVolume: Boolean = true,
    val totalSilence: Boolean = false,
    val fullScreen: Boolean = true,
    val batteryExempt: Boolean = true,
    val backgroundFree: Boolean = true,
    /** What keeps the app from telling whether it is at home, see [wifiProblem]. */
    val wifi: Reason? = null,
)

data class Reason(val cause: Cause, val topics: List<String> = emptyList())

/** [fresh] is false as long as a stream has been quiet for a while, even if that is no problem yet. */
data class Health(
    val reasons: List<Reason> = emptyList(),
    val fresh: Boolean = true,
    val pending: Boolean = false,
    /** Topics that are out of reach on purpose. */
    val away: List<String> = emptyList(),
) {
    val level: Level get() = reasons.maxOfOrNull { it.cause.level } ?: Level.OK

    /** Safe to say that all is quiet. */
    val clear: Boolean get() = level == Level.OK && fresh && away.isEmpty()

    companion object {
        fun assess(streams: List<Stream>, device: Device, now: Long, listeningSince: Long, timing: Timing = Timing.current): Health {
            val starting = now - listeningSince < timing.grace
            val here = streams.filter { !it.away }
            val gone = here.filter { !it.refused && now - it.lastSeen > timing.gone }
            val judged = if (starting) emptyList() else gone.filter { !it.reconnecting }
            val quiet = here.filter { !it.back && it.senderQuiet && !it.refused && it !in gone }
            fun topics(list: List<Stream>) = list.map { it.topic }.distinct()
            fun reason(cause: Cause, list: List<Stream>) = Reason(cause, topics(list)).takeIf { list.isNotEmpty() }
            fun reason(cause: Cause, applies: Boolean) = Reason(cause).takeIf { applies }

            return Health(
                reasons = listOfNotNull(
                    reason(Cause.REFUSED, here.filter { it.refused && !it.back }),
                    reason(Cause.OFFLINE, judged.filter { !it.back }),
                    reason(Cause.SENDER_QUIET, if (starting) emptyList() else quiet.filter { !it.reconnecting }),
                    reason(Cause.NOTIFICATIONS_OFF, !device.notifications),
                    reason(Cause.CHANNEL_BLOCKED, !device.channels),
                    reason(Cause.ALARM_VOLUME, !device.alarmVolume),
                    reason(Cause.TOTAL_SILENCE, device.totalSilence),
                    reason(Cause.BACK_CHANNEL, judged.filter { it.back }),
                    reason(Cause.PING, here.filter { it.back && it.echoLost && it !in judged }),
                    device.wifi,
                    reason(Cause.FULL_SCREEN, !device.fullScreen),
                    reason(Cause.BATTERY, !device.batteryExempt),
                    reason(Cause.BACKGROUND, !device.backgroundFree),
                ),
                fresh = here.none { now - it.lastSeen > timing.stale },
                pending = (gone + quiet).any { starting || it.reconnecting },
                away = topics(streams.filter { it.away }),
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
    fun next(status: Status?, closedAt: Long, rangAt: Long, now: Long, step: Long = Timing.current.step): Escalation = when {
        status == Status.DONE && closedAt > since -> Escalation(0, closedAt)
        status == Status.WORKING || status == Status.MUTED -> this
        else -> {
            // Back from a mute or handed back: it has just rung, so count from there.
            val from = if (status == Status.OPEN) maxOf(since, rangAt) else since
            if (stage < TOP && now - from >= step) Escalation(stage + 1, now) else Escalation(stage, from)
        }
    }

    companion object {
        /** Priority 5: siren and full screen. */
        const val TOP = 5
    }
}

/** An outage in progress, as it is remembered between two looks. */
data class Outage(
    val start: Long,
    val escalation: Escalation,
    /** Every failure seen during this outage, as "cause:topic". */
    val covers: Set<String> = emptySet(),
    /** Since when the last attempt before the first alert is under way; 0 if there is none. */
    val trying: Long = 0,
) {
    /**
     * What to do after looking again: keep [outage], announce [raise], [settle] the alert, look again at
     * [wakeAt], open the connections of the topics in [retry] anew.
     */
    data class Next(
        val outage: Outage?, val raise: Int? = null, val settle: Boolean = false, val wakeAt: Long? = null,
        val retry: Set<String> = emptySet(),
    )

    companion object {
        /** The end of the last attempt is noticed by the running service; the alarm is only there in case that is gone. */
        private const val LATE_LOOK_MILLIS = 15_000L

        /**
         * With [canRetry], an outage that is about to be announced for the first time gets one more
         * attempt to connect, as the connection may just be coming back. Only a missing connection does:
         * a refused login or a quiet sender does not change by trying again.
         */
        fun next(
            current: Outage?, health: Health, streams: List<Stream>, alert: Alert?, now: Long, timing: Timing = Timing.current,
            canRetry: Boolean = false,
        ): Next {
            val failures = health.reasons.filter { it.cause.level == Level.BLIND }
            val blind = failures.flatMap { it.topics }.toSet()
            val covers = failures.flatMap { reason -> reason.topics.map { "${reason.cause}:$it" } }.toSet()
            if (blind.isEmpty()) {
                // While a restarted service is still connecting, nothing has recovered yet.
                return if (health.pending || current == null) Next(current) else Next(null, settle = true)
            }
            // An ack or mute was for what failed then. Something else failing is news of its own.
            val silenced = alert?.status == Status.WORKING || alert?.status == Status.MUTED
            if (current != null && silenced && !current.covers.containsAll(covers)) {
                val renewed = Outage(now, Escalation(0, now), current.covers + covers)
                return Next(renewed, settle = true, wakeAt = now + timing.step)
            }
            val start = current?.start ?: streams.filter { !it.back && it.topic in blind }.minOf { it.lastSeen }
            val before = current?.escalation ?: Escalation(0, start)
            val after = before.next(alert?.status, alert?.closedAt ?: 0, alert?.rangAt ?: 0, now, timing.step)
            if (canRetry && before.stage == 0 && after.stage > 0 && failures.all { it.cause == Cause.OFFLINE }) {
                val trying = current?.trying ?: 0
                val begins = trying == 0L
                // A clock that was set back must not hold up the alert.
                if (begins || now - trying in 0 until timing.lastTry) {
                    val since = if (begins) now else trying
                    return Next(
                        Outage(start, before, current?.covers.orEmpty() + covers, since),
                        wakeAt = since + timing.lastTry + LATE_LOOK_MILLIS, retry = if (begins) blind else emptySet(),
                    )
                }
            }
            // Only for a step still to come: a time in the past would fire at once, over and over.
            val wakeAt = (after.since + timing.step).takeIf { after.stage < Escalation.TOP && it > now }
            return Next(Outage(start, after, current?.covers.orEmpty() + covers), after.stage.takeIf { it > before.stage }, wakeAt = wakeAt)
        }
    }
}

/**
 * The silent test message of one back channel: it goes out and has to come back, with a
 * second try. [clock] runs while the phone sleeps and spaces the rounds; [awake] does not,
 * so a sleeping phone does not count as a lost message.
 */
data class Ping(
    val nonce: String = "",
    /** 0 while no round is running. */
    val attempt: Int = 0,
    val sentAwake: Long = 0,
    val startedAt: Long? = null,
    val lost: Boolean = false,
    /** How long the last message that came back took. */
    val roundTrip: Long? = null,
) {
    val waiting: Boolean get() = attempt > 0

    /** A new round, right now. */
    fun start(clock: Long, awake: Long, fresh: String) = copy(nonce = fresh, attempt = 1, sentAwake = awake, startedAt = clock)

    /** Without a working connection there is nothing to test: give up the round without a verdict. */
    fun abandon() = if (waiting) copy(attempt = 0, startedAt = null) else this

    /** What is due now. Whenever [attempt] rises or a new round starts, [nonce] is to be sent. */
    fun tick(clock: Long, awake: Long, fresh: () -> String, timing: Timing = Timing.current): Ping = when {
        waiting && awake - sentAwake < timing.pingTimeout -> this
        waiting && attempt == 1 -> copy(attempt = 2, sentAwake = awake)
        waiting -> copy(attempt = 0, lost = true)
        startedAt == null || clock - startedAt >= timing.pingEvery -> start(clock, awake, fresh())
        else -> this
    }

    /** A test message arrived. Those of other phones are none of our business. */
    fun returned(arrived: String, awake: Long): Ping =
        if (nonce.isEmpty() || arrived != nonce) this
        else copy(nonce = "", attempt = 0, lost = false, roundTrip = awake - sentAwake)
}

/**
 * From when on a sender has to be heard. While the topic is out of reach or has no connection,
 * nothing can arrive, so the sender gets its full time again afterwards.
 */
fun beatBase(before: Long?, away: Boolean, lastSeen: Long, now: Long, timing: Timing = Timing.current): Long =
    if (before == null || away || now - lastSeen > timing.gone) now else before

/**
 * How long a sender that signs in every [period] may stay away: twice that and two minutes on
 * top, so that the second sign of life is not overtaken by the alert just because it is a bit late.
 */
fun quietAfter(period: Long, timing: Timing = Timing.current) = 2 * period + 2 * timing.minute

fun senderQuiet(period: Long, lastBeat: Long, base: Long, now: Long, timing: Timing = Timing.current) =
    period > 0 && now - maxOf(lastBeat, base) > quietAfter(period, timing)

/** The time until the next sign of life in a few words, rounded up to minutes or hours. */
fun beatDue(period: Long, lastBeat: Long, now: Long): BeatDue {
    val minutes = (lastBeat + period - now + 59_999) / 60_000
    return when {
        now >= lastBeat + period -> BeatDue(BeatDue.Kind.OVERDUE, 0)
        minutes < 60 -> BeatDue(BeatDue.Kind.MINUTES, minutes)
        else -> BeatDue(BeatDue.Kind.HOURS, (minutes + 59) / 60)
    }
}

/** How [beatDue] says it: a kind and the number of minutes or hours that goes with it. */
data class BeatDue(val kind: Kind, val amount: Long) {
    enum class Kind { OVERDUE, MINUTES, HOURS }

    fun text(resources: android.content.res.Resources): String = when (kind) {
        Kind.OVERDUE -> resources.getString(R.string.due_overdue)
        Kind.MINUTES -> resources.getString(R.string.due_next_min, amount.toInt())
        Kind.HOURS -> resources.getString(R.string.due_next_h, amount.toInt())
    }
}

/** Where a sender stands: on time, late, or gone long enough for the alert. */
enum class Beat(@param:androidx.annotation.StringRes val label: Int) {
    WAITING(R.string.beat_waiting), ON_TIME(R.string.beat_on_time), OVERDUE(R.string.beat_overdue), MISSED_TWICE(R.string.beat_missed_twice), MISSING(R.string.beat_missing),
}

/** [base] is from when on the sender has to be heard, see [beatBase]. */
fun beatState(period: Long, lastBeat: Long, base: Long, now: Long): Beat = when {
    senderQuiet(period, lastBeat, base, now) -> Beat.MISSING
    lastBeat > 0 && alertNear(period, lastBeat, base, now) -> Beat.MISSED_TWICE
    lastBeat == 0L -> Beat.WAITING
    now < lastBeat + period -> Beat.ON_TIME
    else -> Beat.OVERDUE
}

/** Whether only the two minutes on top are left before the alert, see [quietAfter]. */
fun alertNear(period: Long, lastBeat: Long, base: Long, now: Long, timing: Timing = Timing.current) =
    maxOf(lastBeat, base) + quietAfter(period, timing) - now <= 2 * timing.minute
