package click.netzport.ntfyre

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

/** [AlertActions] with a state of its own: nothing is stored, sent or scheduled. */
class AlertActionsTest : DeviceTest() {
    private var own = State()
    private val wakes = mutableListOf<Long>()
    private val sent = mutableListOf<String>()
    private val back = ResponseChannel(
        network = { _, _, body, _ -> sent += body; Reply(200) },
        state = { own },
        change = { _, edit -> own = edit(own) },
        scope = CoroutineScope(Dispatchers.Unconfined),
    )
    private val actions = AlertActions(
        state = { own },
        update = { _, edit -> own = edit(own) },
        load = {},
        backChannel = { back },
        now = { now },
        lookAgain = {},
        resubscribe = {},
        wakeAt = { _, at -> wakes += at },
    )

    private fun open(): Alert {
        val topic = topic(ackTopic = "back")
        own = State(topics = listOf(topic), name = "Sam")
        actions.receive(context, topic, message("m1"))
        return own.alerts.single()
    }

    @Test fun mutingAsksToBeWokenWhenItEnds() {
        val key = open().key

        actions.mute(context, key, now + 60_000)

        assertEquals(listOf(now + 60_000), wakes)
    }

    @Test fun releasingIsSentOverTheBackChannelItWasGiven() {
        val key = open().key
        own = own.copy(alerts = own.alerts.map { it.copy(status = Status.WORKING, ackBy = "Sam") })

        actions.release(context, key)

        assertEquals(1, sent.size)
        assertEquals(Status.OPEN, own.alerts.single().status)
    }
}
