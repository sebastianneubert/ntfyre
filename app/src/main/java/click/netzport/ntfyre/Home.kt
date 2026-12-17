package click.netzport.ntfyre

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/*
 * What the home screen shows, worked out from the state of the app. The rules are plain functions,
 * free of Android code, so that tests can try them.
 */

/** Everything the home screen needs from the outside, in one value. */
data class Home(
    /** The whole state, with the switched-off topics. */
    val all: State = State(),
    /** The same without the switched-off topics: alerts, counts and signals know nothing of those. */
    val state: State = State(),
    val connected: Set<String> = emptySet(),
    /** Servers that refuse the login of an active topic, each once. */
    val refused: List<String> = emptyList(),
    val health: Health = Health(),
    /** Problems that need a mention at the top of the list. */
    val unsaid: List<Reason> = emptyList(),
)

/** The servers that want a login, in the order of the topics. */
fun refusedServers(topics: List<Topic>, errors: Map<String, Int>): List<String> =
    topics.filter { errors[it.id] in listOf(401, 403) }.map { it.server }.distinct()

/** The alerts of one list: open ones waiting first, then worked on, then muted in the order they come back. */
fun shownAlerts(alerts: List<Alert>, wanted: Status): List<Alert> = alerts.filter { it.tab == wanted }.sortedWith(
    compareBy<Alert> {
        if (wanted == Status.DONE) 0 else when (it.status) { Status.WORKING -> 1; Status.MUTED -> 2; else -> 0 }
    }
        .thenBy { if (wanted == Status.OPEN && it.status == Status.MUTED) it.mutedUntil else 0L }
        .thenByDescending { if (wanted == Status.OPEN) it.priority else 0 }
        .thenByDescending { if (wanted == Status.DONE && it.closedAt > 0) it.closedAt else it.time },
)

/**
 * The problems to mention at the top. A refused login has its own card with the button to sign in,
 * and a sender with an alert of its own needs no second mention.
 */
fun unsaidProblems(health: Health, alerts: List<Alert>): List<Reason> {
    val problems = health.reasons.filter { it.cause != Cause.REFUSED }
    val alerted = alerts.filter { it.about.isNotEmpty() && it.status != Status.DONE }.map { it.about }
    return problems.filterNot { it.cause == Cause.SENDER_QUIET && alerted.containsAll(it.topics) }
}

fun homeOf(all: State, connected: Set<String>, errors: Map<String, Int>, health: Health): Home {
    val state = all.active()
    return Home(all, state, connected, refusedServers(state.topics, errors), health, unsaidProblems(health, state.alerts))
}

/** Keeps the home screen's value across a rotation and does the work of putting it together once. */
class HomeViewModel : ViewModel() {
    val home: StateFlow<Home> = combine(Store.state, ListenService.connected, ListenService.errors, Watch.health, ::homeOf)
        .stateIn(
            viewModelScope, SharingStarted.WhileSubscribed(5_000),
            homeOf(Store.state.value, ListenService.connected.value, ListenService.errors.value, Watch.health.value),
        )
}
