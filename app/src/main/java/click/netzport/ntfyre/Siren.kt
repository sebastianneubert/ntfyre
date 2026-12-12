package click.netzport.ntfyre

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * Rings for priority 5 until every such alert has been handled. It plays on the alarm
 * stream itself, because notification sounds are swallowed by Do Not Disturb and silent mode.
 */
object Siren {
    private val ringing = mutableSetOf<String>()
    private var player: MediaPlayer? = null
    // Android only lets the instance that started a vibration cancel it, so keep it.
    private var vibrator: Vibrator? = null

    @Synchronized
    fun start(context: Context, key: String, tone: Int) {
        ringing += key
        if (player != null) return
        val app = context.applicationContext
        vibrator = app.getSystemService(VibratorManager::class.java).defaultVibrator
        vibrator?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 600, 300, 600, 1000), 0),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
        )
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                setDataSource(app, uri(app, tone))
                setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.w("Ntfyre", "alarm sound failed: ${e.message}")
        }
    }

    private var preview: MediaPlayer? = null

    /** Plays a tone once, at the volume the alarm would have. */
    @Synchronized
    fun preview(context: Context, tone: Int) {
        stopPreview()
        preview = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            setDataSource(context.applicationContext, uri(context, tone))
            prepare()
            start()
        }
    }

    @Synchronized
    fun stopPreview() {
        preview?.release()
        preview = null
    }

    private fun uri(context: Context, tone: Int) =
        Uri.parse("android.resource://${context.packageName}/${tones.pick(tone).second}")

    @Synchronized
    fun stop(key: String) {
        ringing -= key
        if (ringing.isNotEmpty()) return
        player?.release()
        player = null
        vibrator?.cancel()
        vibrator = null
    }
}
