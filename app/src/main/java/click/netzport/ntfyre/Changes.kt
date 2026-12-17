package click.netzport.ntfyre

/*
 * What has to be written when the state changes from one value to the next: only the rows that
 * differ. Free of Android code, so that tests can try it.
 */

/** One step of writing; [Changes.between] makes them, a [StateStorage] carries them out in one go. */
sealed interface Op {
    /** Empties everything: a whole rewrite starts with this, so that no old row is left. */
    data object Clear : Op

    /** Writes or replaces the row of [key] in a table of topics or alerts, which keep their order in [pos]. */
    data class Put(val table: String, val key: String, val pos: Int, val json: String) : Op
    data class Delete(val table: String, val key: String) : Op

    /** The history is a queue: the oldest [count] events are dropped, new ones are added at the end. */
    data class DropEvents(val count: Int) : Op
    data class AddEvent(val json: String) : Op
    data class Setting(val key: String, val value: String) : Op
}

object Changes {
    /** Set once a state has been written; before that, the storage is new. */
    const val SCHEMA = "schema"
    const val TOPICS = "topics"
    const val ALERTS = "alerts"

    /** The steps from [before] to [after]; without a [before], everything is written anew. */
    fun between(before: State?, after: State, encrypt: (String) -> String = { it }): List<Op> {
        val was = before ?: State()
        val ops = mutableListOf<Op>()
        if (before == null) {
            ops += Op.Clear
            ops += Op.Setting(SCHEMA, "1")
        }
        ops += rows(TOPICS, if (before == null) emptyList() else was.topics, after.topics, { it.id }) { Codec.topic(it).toString() }
        ops += rows(ALERTS, if (before == null) emptyList() else was.alerts, after.alerts, { it.key }) { Codec.alert(it).toString() }
        ops += events(if (before == null) emptyList() else was.history, after.history)
        // Compared as they are kept, except the logins, which are compared in the clear: the same text
        // encrypted twice may read differently.
        val oldSettings = if (before == null) emptyMap() else Codec.settings(was)
        val newSettings = Codec.settings(after)
        newSettings.filter { (key, value) -> oldSettings[key] != value }.forEach { (key, value) ->
            ops += Op.Setting(key, if (key == "logins") Codec.settings(after, encrypt).getValue(key) else value)
        }
        return ops
    }

    private fun <T> rows(table: String, before: List<T>, after: List<T>, key: (T) -> String, json: (T) -> String): List<Op> {
        val was = before.withIndex().associateBy { key(it.value) }
        val ops = mutableListOf<Op>()
        after.forEachIndexed { index, item ->
            val old = was[key(item)]
            if (old == null || old.index != index || old.value != item) ops += Op.Put(table, key(item), index, json(item))
        }
        val kept = after.map(key).toSet()
        before.map(key).distinct().filter { it !in kept }.forEach { ops += Op.Delete(table, it) }
        return ops
    }

    /** The history only loses its oldest events and gains new ones: find how many were lost. */
    private fun events(before: List<Event>, after: List<Event>): List<Op> {
        var dropped = 0
        while (dropped < before.size && !startsWith(before, dropped, after)) dropped++
        val kept = before.size - dropped
        val ops = mutableListOf<Op>()
        if (dropped > 0) ops += Op.DropEvents(dropped)
        after.drop(kept).forEach { ops += Op.AddEvent(Codec.event(it).toString()) }
        return ops
    }

    /** Whether [before] from [from] on is the beginning of [after]. */
    private fun startsWith(before: List<Event>, from: Int, after: List<Event>): Boolean {
        if (before.size - from > after.size) return false
        for (i in 0 until before.size - from) if (before[from + i] != after[i]) return false
        return true
    }
}
