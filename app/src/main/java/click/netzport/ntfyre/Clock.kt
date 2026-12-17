package click.netzport.ntfyre

/** Where the app gets the time of day from; tests put a fixed one in place of the real one. */
fun interface TimeSource {
    fun now(): Long
}

object Clock {
    @Volatile
    var source = TimeSource { System.currentTimeMillis() }

    /** Milliseconds since 1970, as [System.currentTimeMillis] says. */
    fun now() = source.now()
}
