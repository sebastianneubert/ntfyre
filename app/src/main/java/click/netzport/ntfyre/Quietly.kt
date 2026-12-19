package click.netzport.ntfyre

/** For a step whose failure changes nothing: what it throws is dropped, like the result of runCatching. */
internal inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (ignored: Throwable) {
    }
}
