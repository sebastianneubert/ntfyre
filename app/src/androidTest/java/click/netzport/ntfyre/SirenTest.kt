package click.netzport.ntfyre

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Test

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

        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)

        // The siren stops a moment after the alert is marked as muted.
        await("muted and silent") { alert().status == Status.MUTED && Siren.ringing.value.isEmpty() }
        assertEquals(now + 5 * 60_000, alert().mutedUntil)
        Thread.sleep(1_000)
        assertEquals("volume put back", before, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }
}
