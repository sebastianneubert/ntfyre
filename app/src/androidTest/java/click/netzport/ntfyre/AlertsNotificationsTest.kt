package click.netzport.ntfyre

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** What [Alerts] and [Watch] ask to be notified, without a notification. */
class AlertsNotificationsTest : DeviceTest() {
    private val minute = 60_000L

    private class Recorder : Notifications {
        val asked = mutableListOf<String>()
        var beforeShow = {}

        override fun createChannels(context: Context) = Unit

        override fun show(context: Context, alert: Alert, silent: Boolean, alarm: Boolean) {
            beforeShow()
            asked += "show ${alert.key}"
        }

        override fun restore(context: Context, alerts: List<Alert>) {
            asked += "restore ${alerts.size}"
        }

        override fun cancel(context: Context, key: String) {
            asked += "cancel $key"
        }

        override fun cancelSummary(context: Context, topicId: String) {
            asked += "cancel summary $topicId"
        }
    }

    private val recorder = Recorder()

    @Before fun record() {
        Notifications.current = recorder
    }

    @After fun realNotifications() {
        Notifications.current = Notifier
    }

    @Test fun anAlertIsShownAndTakenAwayWhenDone() {
        val topic = topic()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        val key = alert().key

        Alerts.done(context, key)

        assertEquals(listOf("show $key", "cancel $key"), recorder.asked)
    }

    @Test fun switchingATopicOffTakesEverythingOfItAway() {
        val topic = topic()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        val key = alert().key
        recorder.asked.clear()

        Alerts.switch(context, topic.id, on = false)

        assertEquals(listOf("cancel $key", "cancel summary ${topic.id}"), recorder.asked)
    }

    @Test fun removingATopicTakesEverythingOfItAway() {
        val topic = topic()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        val key = alert().key
        recorder.asked.clear()

        Alerts.remove(context, topic.id)

        assertEquals(listOf("cancel $key", "cancel summary ${topic.id}"), recorder.asked)
        assertEquals(emptyList<Alert>(), Store.state.value.alerts)
    }

    @Test fun anAlertShownWhileItsTopicIsBeingRemovedDoesNotStay() {
        val topic = topic()
        use(topic)
        recorder.beforeShow = { Alerts.remove(context, topic.id) }

        Alerts.receive(context, topic, message("m1"))

        val key = "${topic.id}#Disk full"
        assertEquals(listOf("show $key", "cancel $key", "cancel summary ${topic.id}"), recorder.asked.takeLast(3))
    }

    @Test fun receivingNothingForLongIsShownAsAnAlert() {
        use(topic())
        val start = now
        Watch.evaluate(context, listeningSince = start)

        now = start + 11 * minute
        Watch.evaluate(context, listeningSince = start)

        assertEquals(listOf("show ${Alerts.CONNECTION}"), recorder.asked)
    }
}
