package click.netzport.ntfyre

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Rings for priority 5 until every such alert has been handled. It plays on the alarm
 * stream itself, because notification sounds are swallowed by Do Not Disturb and silent mode.
 */
@SuppressLint("StaticFieldLeak") // What is kept is the context of the application, which lives as long as this does.
object Siren {
    /** Keys of the alerts that are ringing right now. */
    val ringing = MutableStateFlow(emptySet<String>())
    /** While the alarm screen keeps the display on, only the power button can turn it off. */
    @Volatile
    var screenHeldUntil = 0L
    private var player: MediaPlayer? = null
    // Android only lets the instance that started a vibration cancel it, so keep it.
    private var vibrator: Vibrator? = null

    @Synchronized
    fun start(context: Context, key: String, tone: Int) {
        ringing.value += key
        // Set together with everything else, even if the sound fails.
        if (vibrator != null) return
        watchKeys(context.applicationContext, tone)
        val app = context.applicationContext
        vibrator = app.getSystemService(VibratorManager::class.java).defaultVibrator
        val pattern = VibrationEffect.createWaveform(longArrayOf(0, 600, 300, 600, 1000), 0)
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator?.vibrate(pattern, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            // Android 12 takes the usage from audio attributes only.
            @Suppress("DEPRECATION")
            vibrator?.vibrate(pattern, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
        val sound = MediaPlayer()
        try {
            sound.apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                setDataSource(app, uri(app, tone))
                setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
                isLooping = true
                prepare()
                start()
            }
            player = sound
        } catch (e: Exception) {
            sound.release()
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
    private val volumeStreams = listOf(
        AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION,
        AudioManager.STREAM_SYSTEM, AudioManager.STREAM_ALARM, AudioManager.STREAM_VOICE_CALL,
    )
    private var silence: MediaPlayer? = null
    private val receivers = mutableListOf<BroadcastReceiver>()
    private var watched: Context? = null

    /**
     * Android gives apps in the background no key events, only their effects. Volume keys show as a
     * volume change, but with a dark screen Android only acts on them while media plays, so a silent
     * track plays along. The power button only counts while the alarm screen holds the display on:
     * otherwise a timeout or another app waking the screen would look just like it.
     */
    private fun watchKeys(context: Context, tone: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        watched = context
        val volumes = volumeStreams.associateWith(audio::getStreamVolume)
        listen(context, Intent.ACTION_SCREEN_OFF) {
            if (SystemClock.elapsedRealtime() < screenHeldUntil) muteRinging(context)
        }
        listen(context, "android.media.VOLUME_CHANGED_ACTION") { intent ->
            val stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
            val now = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
            val before = intent.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", now)
            if (stream >= 0 && now != before) {
                // The press meant "be quiet", not "change the volume": put it back. One press is reported
                // for every stream that shares the volume, the one that was meant not necessarily first.
                quietly { audio.setStreamVolume(stream, before, 0) }
                volumes.forEach { (other, volume) ->
                    if (audio.getStreamVolume(other) != volume) quietly { audio.setStreamVolume(other, volume, 0) }
                }
                muteRinging(context)
            }
        }
        silence = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                setDataSource(context, uri(context, tone))
                setVolume(0f, 0f)
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
    }

    private fun listen(context: Context, action: String, onReceive: (Intent) -> Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = onReceive(intent)
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        receivers += receiver
    }

    private fun unwatchKeys() {
        receivers.forEach { watched?.unregisterReceiver(it) }
        receivers.clear()
        silence?.release()
        silence = null
    }

    /** What a hardware key does: five minutes of quiet. */
    fun muteRinging(context: Context) {
        val keys = ringing.value
        val until = Clock.now() + KEY_MUTE_MILLIS
        keys.forEach { Alerts.mute(context, it, until) }
    }

    private fun uri(context: Context, tone: Int) =
        "android.resource://${context.packageName}/${tones.pick(tone).second}".toUri()

    @Synchronized
    fun stop(key: String) {
        ringing.value -= key
        if (ringing.value.isNotEmpty()) return
        screenHeldUntil = 0
        player?.release()
        player = null
        unwatchKeys()
        vibrator?.cancel()
        vibrator = null
    }
}
