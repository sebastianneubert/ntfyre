package click.netzport.ntfyre

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import org.junit.Assert.assertEquals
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
}
