package click.netzport.ntfyre

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The real SQLite behind [StateStorage], in a database of its own that the app does not use. */
class SqliteStorageTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "storage-test.db"

    @Before fun clean() { context.deleteDatabase(name) }
    @After fun remove() { context.deleteDatabase(name) }

    private val recent = System.currentTimeMillis() - 60_000
    private fun topic(n: String) = Topic("https://ntfy.sh", n, 1, 2, 3)
    private fun alert(key: String, status: Status = Status.OPEN) = Alert(key, "t", "title", "text", 3, recent, 1, status, 0, "id")

    private fun stored(storage: StateStorage): State {
        val rows = storage.read() ?: return State()
        return Codec.assemble(rows.topics, rows.alerts, rows.events, rows.settings)
    }

    @Test fun aNewDatabaseHasNoState() {
        assertNull(SqliteStorage(context, name).read())
    }

    @Test fun aStateWrittenIsReadBackAfterReopening() {
        val state = State(
            topics = listOf(topic("a"), topic("b")), alerts = listOf(alert("1"), alert("2")),
            history = listOf(Event(recent, 3, "t"), Event(recent + 1, 4, "t")), name = "Sam", dateFormat = 2,
        )
        SqliteStorage(context, name).apply(Changes.between(null, state) + Op.Setting(Changes.SCHEMA, "1"))
        assertEquals(state, stored(SqliteStorage(context, name)))
    }

    @Test fun changesAreAppliedRowByRow() {
        val storage = SqliteStorage(context, name)
        val first = State(
            topics = listOf(topic("a")), alerts = listOf(alert("1"), alert("2"), alert("3")),
            history = (1..5).map { Event(recent + it, 3, "t") },
        )
        storage.apply(Changes.between(null, first) + Op.Setting(Changes.SCHEMA, "1"))
        val second = first.copy(
            alerts = listOf(alert("2", Status.DONE), alert("3")),
            history = first.history.drop(2) + Event(recent + 9, 5, "t"),
            name = "Anna",
        )
        storage.apply(Changes.between(first, second))
        assertEquals(second, stored(SqliteStorage(context, name)))
    }

    @Test fun aFailingStepLeavesNothingHalfWritten() {
        val storage = SqliteStorage(context, name)
        storage.apply(Changes.between(null, State(alerts = listOf(alert("1")))) + Op.Setting(Changes.SCHEMA, "1"))
        runCatching { storage.apply(listOf(Op.Put(Changes.ALERTS, "2", 1, "{}"), Op.Put("nowhere", "x", 0, "{}"))) }
        assertEquals(listOf("1"), stored(SqliteStorage(context, name)).alerts.map { it.key })
    }

    @Test fun aWholeRewriteLeavesNoOldRowsAndNoDoubledEvents() {
        val storage = SqliteStorage(context, name)
        val old = State(
            topics = listOf(topic("old")), alerts = listOf(alert("gone"), alert("kept")),
            history = (1..3).map { Event(recent + it, 3, "t") }, name = "Old",
        )
        storage.apply(Changes.between(null, old))
        val now = State(
            topics = listOf(topic("new")), alerts = listOf(alert("kept", Status.DONE)),
            history = old.history, name = "New",
        )
        storage.apply(Changes.between(null, now))
        assertEquals(now, stored(SqliteStorage(context, name)))
    }
}
