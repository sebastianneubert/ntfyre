package click.netzport.ntfyre

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.data?.schemeSpecificPart ?: return
        Store.load(context)
        when (intent.action) {
            "work" -> Alerts.work(context, key)
            "done" -> Alerts.done(context, key)
            "silence" -> Siren.stop(key)
            "mute" -> Alerts.mute(context, key, System.currentTimeMillis() + 3_600_000)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ListenService.sync(context)
    }
}
