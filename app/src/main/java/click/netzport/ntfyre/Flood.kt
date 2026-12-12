package click.netzport.ntfyre

/**
 * Flood protection: keeps alerts in the list but takes away the sound.
 * Priority 5 is never silenced.
 */
object Flood {
    /** An open alert that repeats makes a sound at most this often. */
    const val REPEAT_MILLIS = 5 * 60_000L
    /** At most this many alerts of one topic make a sound within [BURST_MILLIS]. */
    const val BURST_LIMIT = 5
    const val BURST_MILLIS = 60_000L

    fun silences(priority: Int, lastRang: Long, rangInTopic: List<Long>, now: Long): Boolean =
        priority < 5 && (now - lastRang < REPEAT_MILLIS || rangInTopic.count { now - it < BURST_MILLIS } >= BURST_LIMIT)

    /** Messages silenced recently; any at all means protection is active. */
    fun silenced(history: List<Event>, now: Long, after: Long = 0): List<Event> =
        history.filter { it.silent && now - it.time < REPEAT_MILLIS && it.time > after }
}
