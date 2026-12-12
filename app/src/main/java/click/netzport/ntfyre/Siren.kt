package click.netzport.ntfyre

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
        watchKeys(context.applicationContext)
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

    private const val KEY_MUTE_MILLIS = 5 * 60_000L
    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var screen: Pair<Context, BroadcastReceiver>? = null

    /**
     * Android gives apps in the background no key events. Volume keys reach a media session
     * with its own volume; the power button only shows as the screen turning on or off.
     */
    private fun watchKeys(context: Context) {
        val started = SystemClock.elapsedRealtime()
        val wasOn = context.getSystemService(PowerManager::class.java).isInteractive
        // Only the change the button would cause, so that a screen timing out is not a key press.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                // The notification itself may light up the screen right at the start.
                if (SystemClock.elapsedRealtime() - started > 2_000) keyPressed(context)
            }
        }
        context.registerReceiver(receiver, IntentFilter(if (wasOn) Intent.ACTION_SCREEN_OFF else Intent.ACTION_SCREEN_ON))
        screen = context to receiver

        session = MediaSession(context, "Ntfyre").apply {
            setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
            setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 2, 1) {
                override fun onAdjustVolume(direction: Int) {
                    if (direction != 0) main.post { keyPressed(context) }
                }
            })
            isActive = true
        }
    }

    private fun unwatchKeys() {
        screen?.let { (context, receiver) -> context.unregisterReceiver(receiver) }
        screen = null
        session?.release()
        session = null
    }

    private fun keyPressed(context: Context) {
        val keys = synchronized(this) { ringing.toList() }
        val until = System.currentTimeMillis() + KEY_MUTE_MILLIS
        keys.forEach { Alerts.mute(context, it, until) }
    }

    private fun uri(context: Context, tone: Int) =
        Uri.parse("android.resource://${context.packageName}/${tones.pick(tone).second}")

    @Synchronized
    fun stop(key: String) {
        ringing -= key
        if (ringing.isNotEmpty()) return
        player?.release()
        player = null
        unwatchKeys()
        vibrator?.cancel()
        vibrator = null
    }
}
