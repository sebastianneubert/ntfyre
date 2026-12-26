package click.netzport.ntfyre

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.load(context)
        if (intent.action == "wake") {
            Notifications.current.createChannels(context)
            Alerts.wake(context)
            return
        }
        if (intent.action == "health" || intent.action == "escalate") {
            History.add(context, "alarm ${intent.action}")
            Notifications.current.createChannels(context)
            // Brings the service back if it has died, then looks at how things are.
            val started = runCatching { ListenService.sync(context) }.isSuccess
            if (Store.state.value.active().topics.isEmpty()) return
            Watch.schedule(context)
            // A service that cannot even start gets no time to connect.
            if (!started) Watch.evaluate(context, listeningSince = 0)
            else {
                ListenService.revive()
                Watch.evaluate(context)
            }
            return
        }
        val key = intent.data?.schemeSpecificPart ?: return
        when (intent.action) {
            "work" -> Alerts.work(context, key)
            "done" -> Alerts.done(context, key)
            "silence" -> Alerts.silence(context, key)
            "mute" -> Alerts.mute(context, key, Clock.now() + 3_600_000)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Store.load(context)
        History.add(context, "after ${intent.action?.substringAfterLast('.')}")
        Watch.repost(context)
        Notifications.current.restore(context)
        // What rang before rings on, but only once the service has heard whether that still holds.
        ListenService.sync(context, restarted = true)
    }
}
