package click.netzport.ntfyre

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Keeps the rows the way the database does, to try everything but SQL itself. */
class MemoryStorage : StateStorage {
    val topics = linkedMapOf<String, Pair<Int, String>>()
    val alerts = linkedMapOf<String, Pair<Int, String>>()
    val events = mutableListOf<String>()
    val settings = linkedMapOf<String, String>()
    var applied = emptyList<Op>()

    override fun read(): StoredRows? {
        if (Changes.SCHEMA !in settings) return null
        return StoredRows(
            topics.values.sortedBy { it.first }.map { it.second }, alerts.values.sortedBy { it.first }.map { it.second },
            events.toList(), settings.toMap(),
        )
    }

    override fun apply(ops: List<Op>) {
        applied = ops
        ops.forEach { op ->
            when (op) {
                is Op.Put -> (if (op.table == Changes.TOPICS) topics else alerts)[op.key] = op.pos to op.json
                is Op.Clear -> { topics.clear(); alerts.clear(); events.clear(); settings.clear() }
                is Op.Delete -> (if (op.table == Changes.TOPICS) topics else alerts).remove(op.key)
                is Op.DropEvents -> repeat(op.count) { events.removeAt(0) }
                is Op.AddEvent -> events += op.json
                is Op.Setting -> settings[op.key] = op.value
            }
        }
    }
}

/** A fixed time of day, so that what depends on it does not wait for the clock. */
private const val NOW = 1_797_541_500_000L
private const val DAY = 86_400_000L

class StorageTest {
    private val before = Store.state.value
    private val beforeStorage = Store.storage
    private val beforeReport = Store.report
    private val beforeClock = Clock.source
    private val reports = mutableListOf<String>()

    @Before fun fresh() {
        Clock.source = TimeSource { NOW }
        Store.state.value = State()
        Store.report = { reports += it }
    }
    @After fun restore() {
        Clock.source = beforeClock
        Store.state.value = before
        Store.storage = beforeStorage
        Store.report = beforeReport
    }

    private val recent = NOW - 60_000

    private fun topic(name: String, tone: Int = 0) = Topic("https://ntfy.sh", name, 3, 4, 100, tone = tone)
    private fun alert(key: String, time: Long = 1_000, status: Status = Status.OPEN) =
        Alert(key, "t", "title $key", "message", 3, time, 1, status, 0, "id-$key")

    /** Everything set to something other than its default, so that a field left out shows. */
    private fun full() = State(
        topics = listOf(
            Topic(
                "https://ntfy.example", "disks", 7, 9, 123, tone = 5, ackTopic = "disks-ack", ackSince = 456, ackLast = "m9", ackSeen = "m8,m9", myName = "Sam", ackServer = "https://ack.example",
                beatEvery = 15, lastBeat = 777, prevBeat = 666, beats = 12, firstBeat = 555, seen = mapOf("a" to 1L, "b" to 2L), label = "Disks",
                invite = "https://ack.example/x", enabled = false,
            ),
            topic("plain"),
        ),
        alerts = listOf(
            Alert(
                "k1", topicId("https://ntfy.example", "disks"), "Disk full", "92 %", 5, 1_000, 3, Status.WORKING, 2_000, "m1", rangAt = 1_100, reopened = true, ackBy = "Anna", openedAt = 900,
                ackAt = 1_200, closedAt = 1_300, closedBy = "Ben", firstAckAt = 1_150, takenFrom = "Cleo", releasedAt = 1_250, releasedBy = "Dan",
                awaiting = true, mine = true, uncounted = true, about = "t2", markdown = true, titled = false, rings = true,
            ),
            alert("k2"),
        ),
        logins = mapOf("https://ntfy.example" to "Bearer secret"),
        history = listOf(Event(recent, 3, "t1"), Event(recent + 10, 5, "t1", silent = true, title = "Disk full")),
        name = "Sam",
        accounts = mapOf("https://ntfy.example" to "sam"),
        floodDismissedAt = 99,
        checkUpdates = true,
        newVersion = "1.2.3",
        updateDismissed = "1.2.2",
        updateCheckedAt = 4_242,
        outbox = listOf(Outgoing("https://ack.example", "disks-ack", "{\"x\":1}", "k1")),
        inbox = listOf(Incoming(topicId("https://ntfy.example", "disks"), "Disk full", "{\"ntfyre\":\"ack\"}")),
        homeWifi = mapOf("https://ntfy.example" to "Home"),
        defaultServer = "https://ntfy.example",
        dateFormat = 3,
    )

    private fun reopen(storage: MemoryStorage): State {
        Store.state.value = State()
        Store.open(storage, null)
        return Store.state.value
    }

    @Test fun everyFieldSurvivesBeingStoredAndRead() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { full() }
        assertEquals(full(), reopen(storage))
    }

    @Test fun theLoginsAreKeptEncryptedAndReadBack() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit(encrypt = { "enc:" + it.reversed() }) { full() }
        assertTrue("enc:" in storage.settings.getValue("logins"))
        assertTrue("the login must not be written in the clear", "Bearer secret" !in storage.settings.getValue("logins"))
        Store.state.value = State()
        Store.open(storage, null, decrypt = { it.removePrefix("enc:").reversed() })
        assertEquals(mapOf("https://ntfy.example" to "Bearer secret"), Store.state.value.logins)
    }

    @Test fun aChangeWritesOnlyTheRowsThatChanged() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { it.copy(topics = listOf(topic("a"), topic("b")), alerts = listOf(alert("1"), alert("2"), alert("3"))) }
        Store.commit { it.copy(alerts = it.alerts.map { a -> if (a.key == "2") a.copy(status = Status.DONE) else a }) }
        assertEquals(listOf<Op>(Op.Put(Changes.ALERTS, "2", 1, Codec.alert(alert("2", status = Status.DONE)).toString())), storage.applied)
    }

    @Test fun aRemovedRowIsDeletedAndTheOthersKeepTheirPlace() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { it.copy(alerts = listOf(alert("1"), alert("2"), alert("3"))) }
        Store.commit { it.copy(alerts = it.alerts.filter { a -> a.key != "1" }) }
        assertEquals(listOf("2", "3"), reopen(storage).alerts.map { it.key })
        assertTrue(Op.Delete(Changes.ALERTS, "1") in storage.applied)
    }

    @Test fun nothingChangedWritesNothing() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { full() }
        storage.applied = listOf(Op.DropEvents(99))
        Store.commit { it }
        assertEquals(listOf<Op>(Op.DropEvents(99)), storage.applied)
    }

    @Test fun theHistoryLosesItsOldestAndGainsNewEvents() {
        val now = Clock.now()
        val old = (1..5).map { Event(now - 1_000 + it, 3, "t") }
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { it.copy(history = old) }
        val next = old.drop(2) + Event(now, 4, "t")
        Store.commit { it.copy(history = next) }
        assertEquals(listOf(Op.DropEvents(2), Op.AddEvent(Codec.event(next.last()).toString())), storage.applied)
        assertEquals(next, reopen(storage).history)
    }

    @Test fun aResetHistoryEmptiesTheTable() {
        val now = Clock.now()
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { it.copy(history = listOf(Event(now, 3, "t"), Event(now + 1, 3, "t"))) }
        Store.commit { it.copy(history = emptyList()) }
        assertEquals(emptyList<Event>(), reopen(storage).history)
    }

    @Test fun aSettingIsWrittenOnlyWhenItChanged() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { it.copy(name = "Sam", dateFormat = 2) }
        Store.commit { it.copy(dateFormat = 4) }
        assertEquals(listOf<Op>(Op.Setting("dateFormat", "4")), storage.applied)
    }

    @Test fun aRowThatCannotBeReadIsLeftOutAndTheRestStays() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { it.copy(topics = listOf(topic("a"), topic("b")), alerts = listOf(alert("1"), alert("2"))) }
        storage.alerts["1"] = 0 to "{not json"
        storage.topics[topicId("https://ntfy.sh", "b")] = 1 to "{\"server\":\"x\"}"
        val read = reopen(storage)
        assertEquals(listOf("2"), read.alerts.map { it.key })
        assertEquals(listOf("a"), read.topics.map { it.name })
        assertEquals(2, reports.size)
    }

    // What the version before the database kept as one text.
    private val oldText = """
        {"logins":{"https://ntfy.sh":"Basic abc"},"name":"Sam","plainLooks":true,"homeWifi":{"https://ntfy.sh":"Home"},
         "floodDismissedAt":5,"defaultServer":"https://ntfy.sh","dateFormat":2,
         "outbox":[{"server":"https://ntfy.sh","topic":"t-ack","body":"{}","key":"k"}],
         "accounts":{"https://ntfy.sh":"sam"},
         "history":[{"time":10,"priority":3,"topicId":"https://ntfy.sh/t","silent":true,"title":"x"}],
         "topics":[{"server":"https://ntfy.sh","name":"t","color":3,"symbol":4,"since":100,"tone":2,"ackTopic":"t-ack","label":"T","enabled":false}],
         "alerts":[{"key":"k","topicId":"https://ntfy.sh/t","title":"a","message":"b","priority":4,"time":50,"count":1,"status":"WORKING","mutedUntil":0,"lastId":"i","ackBy":"Anna","ackAt":60}]}
    """.trimIndent()

    @Test fun theOldTextMovesIntoTheDatabase() {
        val storage = MemoryStorage()
        Store.open(storage, oldText)
        val state = Store.state.value
        assertEquals("Sam", state.name)
        assertEquals(2, state.dateFormat)
        assertEquals(mapOf("https://ntfy.sh" to "Basic abc"), state.logins)
        assertEquals(listOf("t"), state.topics.map { it.name })
        assertEquals("T", state.topics.single().label)
        assertEquals(false, state.topics.single().enabled)
        assertEquals("k", state.alerts.single().key)
        assertEquals(60L, state.alerts.single().firstAckAt)
        assertEquals(Event(10, 3, "https://ntfy.sh/t", true, "x"), state.history.single())
        // And it is in the storage: the next start reads it from there, not from the text.
        assertEquals(state, reopen(storage))
    }

    @Test fun anUnreadableOldTextIsReportedAndTheStateStartsEmpty() {
        val storage = MemoryStorage()
        var reported: String? = null
        Store.open(storage, "{broken", unreadable = { reported = it })
        assertEquals("{broken", reported)
        assertEquals(1, reports.size)
        assertEquals(State(), Store.state.value)
        assertEquals(State(), reopen(storage))
    }

    @Test fun theOldTextIsNotReadAgainOnceTheDatabaseHoldsAState() {
        val storage = MemoryStorage()
        Store.open(storage, oldText)
        Store.commit { it.copy(name = "Changed") }
        Store.state.value = State()
        Store.open(storage, oldText)
        assertEquals("Changed", Store.state.value.name)
    }

    @Test fun aFailingStorageDoesNotBreakTheChange() {
        val failing = object : StateStorage {
            override fun read(): StoredRows? = null
            override fun apply(ops: List<Op>) = error("disk full")
        }
        Store.open(failing, null)
        Store.commit { it.copy(name = "Sam") }
        assertEquals("Sam", Store.state.value.name)
        assertTrue(reports.any { "disk full" in it })
    }

    @Test fun aForcedRewriteLeavesNoDuplicatesAndNoStaleRows() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        Store.commit { full() }
        Store.commit { it.copy(alerts = listOf(alert("only"))) }
        storage.alerts["stale"] = 5 to Codec.alert(alert("stale")).toString()
        Store.commit(force = true) { it }
        val read = reopen(storage)
        assertEquals(listOf("only"), read.alerts.map { it.key })
        assertEquals(full().history, read.history)
    }

    private class Flaky(val inner: MemoryStorage) : StateStorage {
        var failing = false
        override fun read() = inner.read()
        override fun apply(ops: List<Op>) { if (failing) error("disk full") else inner.apply(ops) }
    }

    @Test fun whatCouldNotBeWrittenIsWrittenWithTheNextChange() {
        val storage = Flaky(MemoryStorage())
        Store.open(storage, null)
        Store.commit { it.copy(name = "first", alerts = listOf(alert("1"))) }
        storage.failing = true
        Store.commit { it.copy(alerts = it.alerts + alert("2")) }
        storage.failing = false
        Store.commit { it.copy(name = "third") }
        val read = reopen(storage.inner)
        assertEquals(listOf("1", "2"), read.alerts.map { it.key })
        assertEquals("third", read.name)
    }

    @Test fun withoutADatabaseTheAppRunsInMemory() {
        Store.open(null, oldText)
        Store.commit { it.copy(name = "Changed") }
        assertEquals("Changed", Store.state.value.name)
        assertEquals(listOf("t"), Store.state.value.topics.map { it.name })
    }

    @Test fun theOldTextIsOnlyLetGoOnceTheDatabaseHoldsTheState() {
        val storage = Flaky(MemoryStorage())
        storage.failing = true
        assertEquals("a failed write must keep the old text", false, Store.open(storage, oldText))
        // In memory the state is there, and the next change writes it all.
        assertEquals("Sam", Store.state.value.name)
        storage.failing = false
        Store.commit { it.copy(name = "Later") }
        Store.state.value = State()
        assertEquals("the stored state is now complete", true, Store.open(storage, oldText))
        assertEquals("Later", Store.state.value.name)
        assertEquals(listOf("t"), Store.state.value.topics.map { it.name })
    }

    @Test fun theOldTextIsLetGoWhenTheImportWorked() {
        assertEquals(true, Store.open(MemoryStorage(), oldText))
        assertEquals(false, Store.open(null, oldText))
    }

    @Test fun theHistoryKeepsThirtyDaysAndNoMore() {
        val storage = MemoryStorage()
        Store.open(storage, null)
        val old = Event(NOW - 30 * DAY - 1, 3, "t")
        val edge = Event(NOW - 30 * DAY + 1, 3, "t")
        Store.commit { it.copy(history = listOf(old, edge, Event(NOW, 4, "t"))) }
        assertEquals(listOf(edge, Event(NOW, 4, "t")), reopen(storage).history)
        // A day later the edge falls out as well.
        Clock.source = TimeSource { NOW + DAY }
        Store.commit(force = true) { it }
        assertEquals(listOf(Event(NOW, 4, "t")), reopen(storage).history)
    }
}
