package click.netzport.ntfyre

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What ends up in the notification manager. */
class NotifierTest : DeviceTest() {
    private fun alert(topic: Topic, title: String, priority: Int = 3, status: Status = Status.OPEN, count: Int = 1) =
        Alert("${topic.id}#$title", topic.id, title, "92 %", priority, now, count, status, 0, title)

    private fun holding(topic: Topic, vararg alerts: Alert) {
        use(topic)
        Store.state.value = Store.state.value.copy(alerts = alerts.toList())
    }

    private fun shown(alert: Alert): Notification {
        await("${alert.title} shown") { posted(alert.key) != null }
        return posted(alert.key)!!.notification
    }

    private fun summary(topic: Topic) = notifications.activeNotifications.find { it.tag == topic.id && it.id == 2 }

    private fun Notification.actionNames() = actions.map { it.title.toString() }

    @Test fun everyPriorityHasItsChannel() {
        val topic = topic()
        val alerts = listOf(5 to "siren", 4 to "high", 3 to "normal", 2 to "quiet")
            .map { (priority, channel) -> alert(topic, "p$priority", priority) to channel }
        holding(topic, *alerts.map { it.first }.toTypedArray())

        alerts.forEach { (alert, channel) ->
            Notifier.show(context, alert, alarm = false)
            assertEquals(channel, shown(alert).channelId)
        }
    }

    @Test fun ackIsOfferedOnlyWhereSomebodyCanBeTold() {
        val alone = topic("alone")
        val shared = topic("shared", ackTopic = "back")
        val first = alert(alone, "first")
        val second = alert(shared, "second")
        use(alone, shared)
        Store.state.value = Store.state.value.copy(alerts = listOf(first, second))
        val ack = context.getString(R.string.ack)
        val rest = listOf(context.getString(R.string.action_mute_1h), context.getString(R.string.close))

        Notifier.show(context, first)
        Notifier.show(context, second)

        assertEquals(rest, shown(first).actionNames())
        assertEquals(listOf(ack) + rest, shown(second).actionNames())
    }

    @Test fun aRepeatedAlertShowsHowOften() {
        val topic = topic()
        val alert = alert(topic, "Disk full", count = 3)
        holding(topic, alert)

        Notifier.show(context, alert)

        assertEquals("Disk full (3×)", shown(alert).extras.getCharSequence(Notification.EXTRA_TITLE).toString())
    }

    @Test fun theSummaryCountsWhatIsOpenAndGoesWithTheLastAlert() {
        val topic = topic()
        val first = alert(topic, "first")
        val second = alert(topic, "second")
        holding(topic, first, second)
        Notifier.show(context, first)
        Notifier.show(context, second)
        val two = context.getString(R.string.summary_open, 2)
        await("summary of two") { summary(topic)?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString() == two }

        Store.state.value = Store.state.value.copy(alerts = listOf(first.copy(status = Status.DONE), second.copy(status = Status.DONE)))
        Notifier.cancel(context, first.key)
        Notifier.cancel(context, second.key)

        await("all gone") { posted(first.key) == null && posted(second.key) == null && summary(topic) == null }
    }

    @Test fun restoringShowsTheOpenOnesQuietlyAndWithoutSiren() {
        val topic = topic()
        val open = alert(topic, "open", priority = 5)
        val done = alert(topic, "done", status = Status.DONE)
        holding(topic, open, done)

        Notifier.restore(context)

        assertEquals(Notification.GROUP_ALERT_SUMMARY, shown(open).groupAlertBehavior)
        assertEquals(emptySet<String>(), Siren.ringing.value)
        assertNull(posted(done.key))
    }
}
