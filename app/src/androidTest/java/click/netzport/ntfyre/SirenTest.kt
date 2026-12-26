package click.netzport.ntfyre

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** What rings, and what a volume key does about it. */
class SirenTest : DeviceTest() {
    @Test fun itRingsUntilTheLastAlertIsStopped() {
        Siren.start(context, "a", 0)
        Siren.start(context, "b", 0)
        assertEquals(setOf("a", "b"), Siren.ringing.value)

        Siren.stop("a")
        assertEquals(setOf("b"), Siren.ringing.value)

        Siren.stop("b")
        assertEquals(emptySet<String>(), Siren.ringing.value)
    }

    @Test fun aVolumeKeyMutesForFiveMinutesAndLeavesTheVolumeAsItWas() {
        // In the middle before anything rings: changing it later would count as a key.
        val audio = context.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2, 0)
        Thread.sleep(1_000)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val topic = topic()
        use(topic)
        Alerts.receive(context, topic, message("m1", priority = 5))
        assertEquals(setOf(alert().key), Siren.ringing.value)
        Thread.sleep(1_000)
        assertEquals("muted before any key", Status.OPEN, alert().status)

        // What Android reports, to tell from a failure what happened.
        val reported = CopyOnWriteArrayList<String>()
        val recorder = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                fun extra(name: String) = intent.getIntExtra("android.media.$name", -1)
                reported += "stream ${extra("EXTRA_VOLUME_STREAM_TYPE")}: ${extra("EXTRA_PREV_VOLUME_STREAM_VALUE")}>${extra("EXTRA_VOLUME_STREAM_VALUE")}"
            }
        }
        ContextCompat.registerReceiver(context, recorder, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_NOT_EXPORTED)

        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)

        // The siren stops a moment after the alert is marked as muted.
        await("muted and silent") { alert().status == Status.MUTED && Siren.ringing.value.isEmpty() }
        assertEquals(now + 5 * 60_000, alert().mutedUntil)
        Thread.sleep(1_000)
        context.unregisterReceiver(recorder)
        assertEquals("volume put back, reported: $reported", before, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    @Test fun turningDownAVolumeThatIsAtZeroMutesToo() {
        val audio = context.getSystemService(AudioManager::class.java)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            await("volume at zero") { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }
            Thread.sleep(1_000)
            use(topic())
            Alerts.receive(context, Store.state.value.topics.single(), message("m1", priority = 5))
            Thread.sleep(1_000)
            assertEquals("muted before any key", Status.OPEN, alert().status)

            shell("input keyevent KEYCODE_VOLUME_DOWN")

            await("muted and silent") { alert().status == Status.MUTED && Siren.ringing.value.isEmpty() }
            assertEquals(0, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        } finally {
            Siren.ringing.value.toList().forEach(Siren::stop)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0)
        }
    }

    /** All that is on the screen. Compose does not answer Android's own search for a text. */
    private fun onScreen(): List<AccessibilityNodeInfo> {
        fun below(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
            listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::below)
        return instrumentation.uiAutomation.rootInActiveWindow?.let(::below).orEmpty()
    }

    private fun List<AccessibilityNodeInfo>.saying(text: String) = filter { it.text?.contains(text) == true }

    /** As without the permission for notifications: it rings, and Android shows nothing. */
    @Test fun theAppSaysWhatRingsAndStopsIt() {
        val key = Alerts.CONNECTION
        val alert = Alert(key, OWN_TOPIC, "Not receiving alerts", "No heartbeat from: backup", 5, now, 1, Status.OPEN, 0, "own", rings = true)
        Store.state.value = State(alerts = listOf(alert), name = "Sam")
        Siren.start(context, key, 0)
        val stop = context.getString(R.string.stop_siren)
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val activity = instrumentation.waitForMonitorWithTimeout(monitor, 10_000)
        try {
            val wanted = listOf(context.getString(R.string.ringing_own), alert.title, alert.message, stop)
            try {
                await("who and why", 10_000) { onScreen().let { screen -> wanted.all { screen.saying(it).isNotEmpty() } } }
            } catch (e: AssertionError) {
                throw AssertionError("${e.message}, on the screen: ${onScreen().mapNotNull { it.text }}", e)
            }

            // The text lies inside the button, which is what takes the click.
            var node = onScreen().saying(stop).firstOrNull()
            while (node != null && !node.isClickable) node = node.parent
            assertTrue("clicked", node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)

            await("silent") { Siren.ringing.value.isEmpty() }
            await("banner gone") { onScreen().let { it.any { node -> node.text != null } && it.saying(stop).isEmpty() } }
            assertEquals(Status.OPEN, alert().status)
        } finally {
            instrumentation.removeMonitor(monitor)
            instrumentation.runOnMainSync { activity?.finish() }
        }
    }
}
