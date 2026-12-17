package click.netzport.ntfyre

import androidx.compose.ui.res.stringResource
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Optional topic with write access; only with it can alerts be acknowledged. */
@Composable
fun BackChannelSetting(topic: Topic, onChange: (Topic) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val state by Store.state.collectAsState()
    var public by remember(topic.id) { mutableStateOf(isPublic(topic.ackHost)) }
    val server = if (public && !isPublic(topic.server)) PUBLIC_SERVER else topic.server
    // On the public server everybody who knows a name can use it, so make it one nobody guesses.
    var name by remember(topic.id, public) {
        mutableStateOf(if (public) publicBackChannel(topic.name) else "${topic.name.take(60)}-ack")
    }
    var problem by remember(topic.id, public) { mutableStateOf<Int?>(null) }
    var failed by remember(topic.id, public) { mutableStateOf(false) }
    var checking by remember(topic.id) { mutableStateOf(false) }
    var sharing by remember(topic.id) { mutableStateOf(false) }
    var sending by remember(topic.id) { mutableStateOf(false) }
    // Empty until shared; then the status of publishing, null if the server was not reached.
    var shared by remember(topic.id, topic.ackTopic) { mutableStateOf(emptyList<Int?>()) }
    // The check takes a moment, and messages keep changing the topic meanwhile.
    val latest by rememberUpdatedState(topic)
    val subscribed = state.topics.any { it.id == topicId(server, name) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "A second topic you may write to. It adds \"Ack\" and shares it with everyone using the same one.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (topic.ackTopic.isNotEmpty()) {
            Text("On ${hostOf(topic.ackHost)}", fontWeight = FontWeight.Bold)
            Text(topic.ackTopic, style = MaterialTheme.typography.bodyMedium)
            val pings by Pinger.pings.collectAsState()
            val listening by ListenService.backConnected.collectAsState()
            val ping = pings[Pinger.key(topic)]
            Text(
                when {
                    topic.id !in listening -> "Not connected, nothing to test."
                    ping?.waiting == true -> "Test message sent, waiting …"
                    ping?.lost == true -> "Test message did not come back."
                    ping?.roundTrip != null -> "Test message came back after %.1f s.".format(Locale.US, ping.roundTrip / 1000.0)
                    else -> "A silent test message goes out every hour."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (ping?.lost == true) MaterialTheme.colorScheme.error else Muted,
            )
            Button(enabled = !sending, onClick = { sharing = true }) {
                Text(if (sending) "Sharing …" else "Share with this topic")
            }
            shared.forEach { code ->
                Text(
                    when (code) {
                        200 -> "Shared. Ntfyre on the other phones asks whether to join."
                        null -> "Server not reachable."
                        401, 403 -> "No write access to ${topic.name} ($code)."
                        else -> "Server answered $code."
                    },
                    color = if (code == 200) Muted else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (needsLogin(code) && !isPublic(topic.server)) AccessCommand(state.account(topic.server), topic.name)
            }
            if (sharing) Confirm(
                "Share the response channel?",
                "Everyone who can read ${topic.name} learns its name. With it they can acknowledge alerts, " +
                    "also falsely, which silences them on your phones.",
                action = "Share",
                onDismiss = { sharing = false },
            ) {
                sending = true
                shared = emptyList()
                scope.launch {
                    val code = withContext(Dispatchers.IO) { BackChannel.share(latest) }
                    sending = false
                    shared = listOf(code)
                }
            }
            Row {
                TextButton(
                    enabled = topic.id in listening && ping?.waiting != true,
                    onClick = { Pinger.test(context, topic) },
                ) { Text(stringResource(R.string.test_now)) }
                TextButton(onClick = { clipboard.setText(AnnotatedString(topic.ackTopic)) }) { Text(stringResource(R.string.copy_name)) }
                TextButton(onClick = { onChange(topic.copy(ackTopic = "", ackServer = "")) }) { Text(stringResource(R.string.turn_off)) }
            }
            return@Column
        }
        if (!isPublic(topic.server)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !public, onClick = { public = false }, label = { Text(hostOf(topic.server)) })
            FilterChip(selected = public, onClick = { public = true }, label = { Text(hostOf(PUBLIC_SERVER)) })
        }
        Text(
            "On ${hostOf(server)}. To join others, paste their name here." +
                if (public) " The server sees who acknowledges." else "",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        OutlinedTextField(
            name, { name = it.trim(); problem = null; failed = false },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            label = { Text(stringResource(R.string.topic_for_acknowledgements)) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (failed) Text(
            when (problem) {
                null -> "Server not reachable."
                401, 403 -> "No write access ($problem)."
                else -> "Server answered $problem."
            },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        // Rights can only be given on the server itself, so hand over the command for it.
        if (failed && !public && needsLogin(problem)) AccessCommand(state.account(server), name)
        Button(
            enabled = !checking && !subscribed && isTopicName(name),
            onClick = {
                checking = true
                failed = false
                // The field stays editable meanwhile: enable only what was checked.
                val checked = name
                scope.launch {
                    val code = withContext(Dispatchers.IO) { BackChannel.check(server, checked) }
                    checking = false
                    // Another name by now: the result says nothing about it.
                    if (checked != name) return@launch
                    problem = code
                    failed = code != 200
                    if (code == 200) onChange(latest.joined(server, checked, System.currentTimeMillis() / 1000))
                }
            },
        ) { Text(if (checking) "Checking …" else "Check write access and enable") }
    }
}

/** The command that grants write access, to copy: rights can only be given on the server. */
@Composable
fun AccessCommand(account: String?, topic: String) {
    val clipboard = LocalClipboardManager.current
    val command = accessCommand(account, topic)
    Text("Run this on your server, then try again. With Docker, put \"docker exec CONTAINER\" in front.", style = MaterialTheme.typography.bodySmall)
    SelectionContainer { Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    TextButton(onClick = { clipboard.setText(AnnotatedString(command)) }) { Text(stringResource(R.string.copy_command)) }
}

/** Asks about the back channel somebody offered; nothing changes without a yes. */
@Composable
fun Invitation(state: State) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // One at a time, and only what may still be joined: the topics may have changed since.
    val (topic, offer) = state.topics.firstNotNullOfOrNull { topic ->
        state.offered(topic, topic.invite)?.let { topic to it }
    } ?: return
    val (server, name) = offer
    var checking by remember(topic.id, topic.invite) { mutableStateOf(false) }
    var failed by remember(topic.id, topic.invite) { mutableStateOf(false) }
    var problem by remember(topic.id, topic.invite) { mutableStateOf<Int?>(null) }
    fun change(change: (Topic) -> Topic) {
        Store.update(context) { it.copy(topics = it.topics.map { t -> if (t.id == topic.id) change(t) else t }) }
        ListenService.sync(context)
    }
    AlertDialog(
        // Only an answer closes it: a tap beside it must not lose the invitation.
        onDismissRequest = {},
        title = { Text(stringResource(R.string.join_response_channel)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Somebody writing to ${topic.shownName} offers to share who takes its alerts.")
                Text("$name on ${hostOf(server)}", fontWeight = FontWeight.Bold)
                if (topic.ackTopic.isNotEmpty()) Text(
                    "This replaces the response channel ${topic.ackTopic} on ${hostOf(topic.ackHost)}.",
                )
                if (failed) Text(
                    when (problem) {
                        null -> "Server not reachable."
                        401, 403 -> "No write access ($problem)."
                        else -> "Server answered $problem."
                    },
                    color = MaterialTheme.colorScheme.error,
                )
                if (failed && !isPublic(server) && needsLogin(problem)) AccessCommand(state.account(server), name)
            }
        },
        confirmButton = {
            TextButton(enabled = !checking, onClick = {
                checking = true
                failed = false
                scope.launch {
                    val code = withContext(Dispatchers.IO) { BackChannel.check(server, name) }
                    checking = false
                    problem = code
                    failed = code != 200
                    if (code == 200) change { it.joined(server, name, System.currentTimeMillis() / 1000) }
                }
            }) { Text(if (checking) "Checking …" else "Join") }
        },
        dismissButton = { TextButton(onClick = { change { it.copy(invite = "") } }) { Text(stringResource(R.string.no)) } },
    )
}

/** For a server that only exists at home: elsewhere, not reaching it is nothing to warn about. */
@Composable
fun HomeWifiSetting(server: String) {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    val home = state.homeWifi[server]
    // Permissions are granted elsewhere; bumping this reads them again.
    var asked by remember { mutableIntStateOf(0) }
    fun save(name: String?) {
        Store.update(context) { it.copy(homeWifi = if (name == null) it.homeWifi - server else it.homeWifi + (server to name)) }
        Watch.evaluate(context)
    }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked++
        Watch.evaluate(context)
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked++
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == true) save(Wifi.name(context).orEmpty())
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.only_reachable_at_home), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Switch(checked = home != null, onCheckedChange = { on ->
                when {
                    !on -> save(null)
                    Wifi.granted(context, Manifest.permission.ACCESS_FINE_LOCATION) -> save(Wifi.name(context).orEmpty())
                    else -> location.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    )
                }
            })
        }
        Text(
            "Away from your Wi-Fi, no connection to ${hostOf(server)} is fine and raises no alarm. " +
                "Its alerts do not arrive there.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (home == null || !Wifi.allowedAlways(context)) Text(
            "Android asks for your location. Choose \"While using the app\", not \"Only this time\", " +
                "then allow it all the time.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (home != null) {
            OutlinedTextField(
                home, { save(it) }, singleLine = true, label = { Text(stringResource(R.string.name_of_the_home_wi_fi)) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (asked >= 0 && !Wifi.allowedAlways(context)) Button(onClick = {
                background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }) { Text(stringResource(R.string.allow_location_all_the_time)) }
        }
    }
}

/** For senders that sign in regularly: their silence is then worth an alarm. */
@OptIn(ExperimentalLayoutApi::class)
/** The heartbeat of [topic] in one short line; null where none is expected. */
@Composable
fun heartbeatLine(topic: Topic): String? {
    if (!topic.enabled || topic.beatEvery == 0) return null
    val now = ticking()
    if (topic.lastBeat == 0L) return "None received yet"
    return "Last ${ago(topic.lastBeat)} · ${beatDue(topic.beatEvery * Timing.current.minute, topic.lastBeat, now)}"
}

/** Everything known about the heartbeat of [topic], one value per row, the countdowns running. */
@Composable
fun HeartbeatTable(topic: Topic) {
    val context = LocalContext.current
    val connected by ListenService.connected.collectAsState()
    val now = ticking()
    val period = topic.beatEvery * Timing.current.minute
    val since = Watch.beatSince(context, topic).takeIf { it > 0 } ?: now
    val status = beatState(period, topic.lastBeat, since, now)
    val alert = maxOf(topic.lastBeat, since) + quietAfter(period)
    val next = topic.lastBeat + period
    val red = MaterialTheme.colorScheme.error
    val statusColor = when (status) {
        Beat.WAITING -> Scheme.onSurface
        Beat.ON_TIME -> Color(0xFF22C55E)
        Beat.OVERDUE -> Color(0xFFEAB308)
        Beat.MISSED_TWICE, Beat.MISSING -> red
    }
    val alertColor = if (alertNear(period, topic.lastBeat, since, now)) red else Scheme.onSurface
    val rows = listOfNotNull(
        "Status" to status.label,
        "Last heartbeat" to if (topic.lastBeat == 0L) "None yet" else "${moment(topic.lastBeat)}\n${ago(topic.lastBeat)}",
        if (topic.lastBeat == 0L) null
        else "Next heartbeat" to if (now < next) "in ${countdown(next - now)}" else "${countdown(now - next)} late",
        "Alert" to if (status == Beat.MISSING) "Due" else "in ${countdown(alert - now)}",
        "Interval" to "${span(period)}, alert after ${span(quietAfter(period))}",
        if (topic.prevBeat == 0L) null else "Last gap" to countdown(topic.lastBeat - topic.prevBeat),
        if (topic.beats == 0) null else "Received" to "${topic.beats} since ${moment(topic.firstBeat)}",
        "Connected since" to (ListenService.connectedAt[topic.id]?.takeIf { topic.id in connected }?.let(::moment) ?: "Not connected"),
    )
    Column {
        rows.forEachIndexed { index, (name, value) ->
            if (index > 0) HorizontalDivider(color = Muted.copy(alpha = 0.2f))
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Muted)
                Text(
                    value, Modifier.weight(1.4f), textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = when (name) {
                        "Status" -> statusColor
                        "Alert" -> alertColor
                        else -> Scheme.onSurface
                    },
                )
            }
        }
    }
}

@Composable
fun HeartbeatSetting(topic: Topic, onChange: (Topic) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by Store.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val rate = when (val minutes = topic.beatEvery) {
            0 -> "x minutes"
            60 -> "hour"
            1440 -> "24 hours"
            else -> "$minutes minutes"
        }
        Text(
            stringResource(R.string.heartbeat_rate_help, rate),
            style = MaterialTheme.typography.bodyMedium,
            color = Muted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Off", 5 to "5 min", 15 to "15 min", 60 to "1 h", 1440 to "24 h").forEach { (minutes, label) ->
                FilterChip(
                    selected = topic.beatEvery == minutes,
                    onClick = {
                        onChange(topic.copy(beatEvery = minutes))
                        Watch.evaluate(context)
                    },
                    label = { Text(label) },
                )
            }
        }
        if (topic.beatEvery > 0) {
            val login = if (state.logins[topic.server] != null) "-u USER:PASSWORD " else ""
            val command = "curl $login-H \"Tags: heartbeat\" -H \"Priority: 1\" -d alive ${topic.server}/${topic.name}"
            Text(
                stringResource(R.string.your_monitoring_sends_it_like_this),
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            SelectionContainer { Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { clipboard.setText(AnnotatedString(command)) }) { Text(stringResource(R.string.copy_command)) }
        }
    }
}
