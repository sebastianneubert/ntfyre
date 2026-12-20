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
        val topic = topic()
        use(topic)
        Alerts.receive(context, topic, message("m1", priority = 5))
        assertEquals(setOf(alert().key), Siren.ringing.value)
        val audio = context.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2, 0)
        Thread.sleep(500)
        // Setting it up counted as a key too.
        Alerts.reopen(context, alert().key)
        Siren.start(context, alert().key, 0)
        Thread.sleep(500)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)

        // The siren stops a moment after the alert is marked as muted.
        await("muted and silent") { alert().status == Status.MUTED && Siren.ringing.value.isEmpty() }
        assertEquals(now + 5 * 60_000, alert().mutedUntil)
        await("volume put back") { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == before }
    }
}
