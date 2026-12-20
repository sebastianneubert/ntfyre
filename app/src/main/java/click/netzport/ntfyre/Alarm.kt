package click.netzport.ntfyre

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

/** What rings for priority 5. The app has one, [Siren]; tests put a silent one in its place. */
interface Alarm {
    /** Keys of the alerts that are ringing right now. */
    val ringing: StateFlow<Set<String>>

    /** While the alarm screen keeps the display on, only the power button can turn it off. */
    var screenHeldUntil: Long

    fun start(context: Context, key: String, tone: Int)

    /** Silences one alert; the sound ends with the last of them. */
    fun stop(key: String)

    /** What a hardware key does: five minutes of quiet. */
    fun muteRinging(context: Context)

    /** Plays a tone once, at the volume the alarm would have. */
    fun preview(context: Context, tone: Int)

    fun stopPreview()

    companion object {
        var current: Alarm = Siren
    }
}
