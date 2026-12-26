package click.netzport.ntfyre

import android.content.Context

/** What shows alerts as notifications. The app has one, [Notifier]; tests put a recording one in its place. */
interface Notifications {
    fun createChannels(context: Context)

    /** [alarm] false shows a priority 5 alert without siren and alarm screen. */
    fun show(context: Context, alert: Alert, silent: Boolean = false, alarm: Boolean = true)

    /**
     * Shows the open alerts again, without sound or siren: a reboot takes all notifications. The
     * siren follows with [AlertActions.ringOn].
     * Not all of them, as Android drops new ones from an app that already shows too many.
     */
    fun restore(context: Context, alerts: List<Alert> = Store.state.value.active().alerts)

    /** Takes the notification of one alert away, and its siren. */
    fun cancel(context: Context, key: String)

    /** Takes the bundle of a topic away. */
    fun cancelSummary(context: Context, topicId: String)

    companion object {
        var current: Notifications = Notifier
    }
}
