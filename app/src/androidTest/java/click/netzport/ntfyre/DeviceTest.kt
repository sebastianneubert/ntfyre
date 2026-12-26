package click.netzport.ntfyre

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.util.UUID

/**
 * For tests of what ties the rules to Android: a fresh state that is not stored, a clock the test
 * moves, and notifications that can be looked at. They ring, so they run on an emulator only.
 */
abstract class DeviceTest {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val context: Context = instrumentation.targetContext
    protected val notifications: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    protected var now = System.currentTimeMillis()

    /** Of its own for every test, as [Watch] remembers what it has heard from a topic. The server does not exist. */
    protected val server = "https://${UUID.randomUUID()}.invalid"

    private val nowhere = object : StateStorage {
        override fun read(): StoredRows? = null
        override fun apply(ops: List<Op>) = Unit
    }

    private val emulator = Build.HARDWARE == "ranchu"

    @Before fun freshPhone() {
        assumeTrue("only on an emulator", emulator)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        Clock.source = TimeSource { now }
        Store.storage = nowhere
        Store.load(context)
        context.getSharedPreferences("health", Context.MODE_PRIVATE).edit().clear().commit()
        Notifier.createChannels(context)
        notifications.cancelAll()
        await("no notification left") { notifications.activeNotifications.isEmpty() }
    }

    @After fun quiet() {
        // Also called after a skipped test: a real phone is left as it is.
        if (!emulator) return
        Siren.ringing.value.toList().forEach(Siren::stop)
        notifications.cancelAll()
        Store.state.value = State()
        Clock.source = TimeSource { System.currentTimeMillis() }
    }

    protected fun topic(name: String = "alerts", ackTopic: String = "") =
        Topic(server, name, 0, 0, since = 0, ackTopic = ackTopic)

    protected fun use(vararg topics: Topic) {
        Store.state.value = State(topics = topics.toList(), name = "Sam")
    }

    /** A message as the server sends it. */
    protected fun message(
        id: String, title: String = "Disk full", priority: Int = 3, event: String = "message", sequence: String = "",
    ) = JSONObject().put("event", event).put("id", id).put("time", now / 1000).put("title", title)
        .put("message", "92 %").put("priority", priority).put("sequence_id", sequence)

    protected fun alert(): Alert = Store.state.value.alerts.single()

    protected fun posted(tag: String): StatusBarNotification? = notifications.activeNotifications.find { it.tag == tag && it.id == 1 }

    /** Android posts and removes notifications a moment after it was asked to. */
    protected fun await(what: String, millis: Long = 5_000, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + millis
        while (!condition() && System.currentTimeMillis() < until) Thread.sleep(50)
        assertTrue(what, condition())
    }
}
