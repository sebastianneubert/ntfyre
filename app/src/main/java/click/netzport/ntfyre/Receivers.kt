package click.netzport.ntfyre

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/** Within the ten seconds a broadcast may take. */
private const val RECONNECT_MILLIS = 8_000L

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.load(context)
        if (intent.action == "wake") {
            Notifier.createChannels(context)
            Alerts.wake(context)
            return
        }
        if (intent.action == "health" || intent.action == "escalate") {
            Notifier.createChannels(context)
            // Brings the service back if it has died, then looks at how things are.
            val started = runCatching { ListenService.sync(context) }.isSuccess
            if (Store.state.value.active().topics.isEmpty()) return
            Watch.schedule(context)
            // A service that cannot even start gets no time to connect.
            if (!started) Watch.evaluate(context, listeningSince = 0)
            else if (!ListenService.revive()) Watch.evaluate(context)
            else {
                // The new connections get a moment before they are judged.
                val pending = goAsync()
                Handler(Looper.getMainLooper()).postDelayed({
                    Watch.evaluate(context.applicationContext)
                    pending.finish()
                }, RECONNECT_MILLIS)
            }
            return
        }
        val key = intent.data?.schemeSpecificPart ?: return
        when (intent.action) {
            "work" -> Alerts.work(context, key)
            "done" -> Alerts.done(context, key)
            "silence" -> Siren.stop(key)
            "mute" -> Alerts.mute(context, key, Clock.now() + 3_600_000)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.load(context)
        Watch.repost(context)
        Notifier.restore(context)
        ListenService.sync(context)
    }
}
