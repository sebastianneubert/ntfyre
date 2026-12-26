package click.netzport.ntfyre

import android.Manifest
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Puts a text on the clipboard; the system only takes it from a coroutine. */
@Composable
internal fun rememberCopy(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return { text -> scope.launch { clipboard.setClipEntry(ClipData.newPlainText("plain text", text).toClipEntry()) } }
}

/** Optional topic with write access; only with it can alerts be acknowledged. */
@Composable
fun BackChannelSetting(topic: Topic, onChange: (Topic) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copy = rememberCopy()
    val state by Store.state.collectAsStateWithLifecycle()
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
            stringResource(R.string.back_channel_intro),
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (topic.ackTopic.isNotEmpty()) {
            Text(stringResource(R.string.on_host, hostOf(topic.ackHost)), fontWeight = FontWeight.Bold)
            Text(topic.ackTopic, style = MaterialTheme.typography.bodyMedium)
            val pings by Pinger.pings.collectAsStateWithLifecycle()
            val listening by ListenService.backConnected.collectAsStateWithLifecycle()
            val ping = pings[Pinger.key(topic)]
            Text(
                when {
                    topic.id !in listening -> stringResource(R.string.ping_not_connected)
                    ping?.waiting == true -> stringResource(R.string.ping_waiting)
                    ping?.lost == true -> stringResource(R.string.ping_lost)
                    ping?.roundTrip != null -> stringResource(R.string.ping_back, ping.roundTrip / 1000.0)
                    else -> stringResource(R.string.ping_idle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (ping?.lost == true) MaterialTheme.colorScheme.error else Muted,
            )
            Button(enabled = !sending, onClick = { sharing = true }) {
                Text(stringResource(if (sending) R.string.sharing_busy else R.string.share_with_topic))
            }
            shared.forEach { code ->
                Text(
                    when (code) {
                        200 -> stringResource(R.string.shared_ok)
                        null -> stringResource(R.string.server_unreachable)
                        401, 403 -> stringResource(R.string.no_write_access_topic, topic.name, code)
                        else -> stringResource(R.string.server_answered, code)
                    },
                    color = if (code == 200) Muted else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (needsLogin(code) && !isPublic(topic.server)) AccessCommand(state.account(topic.server), topic.name)
            }
            if (sharing) Confirm(
                stringResource(R.string.share_confirm_title),
                stringResource(R.string.share_confirm_text, topic.name),
                action = stringResource(R.string.share_action),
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
                TextButton(onClick = { copy(topic.ackTopic) }) { Text(stringResource(R.string.copy_name)) }
                TextButton(onClick = { onChange(topic.copy(ackTopic = "", ackServer = "")) }) { Text(stringResource(R.string.turn_off)) }
            }
            return@Column
        }
        if (!isPublic(topic.server)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !public, onClick = { public = false }, label = { Text(hostOf(topic.server)) })
            FilterChip(selected = public, onClick = { public = true }, label = { Text(hostOf(PUBLIC_SERVER)) })
        }
        Text(
            stringResource(R.string.join_intro, hostOf(server)) +
                if (public) stringResource(R.string.join_public_note) else "",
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
                null -> stringResource(R.string.server_unreachable)
                401, 403 -> stringResource(R.string.no_write_access_code, problem!!)
                else -> stringResource(R.string.server_answered, problem!!)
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
                    if (code == 200) onChange(latest.joined(server, checked, Clock.now() / 1000))
                }
            },
        ) { Text(stringResource(if (checking) R.string.checking else R.string.check_write_access)) }
    }
}

/** The command that grants write access, to copy: rights can only be given on the server. */
@Composable
fun AccessCommand(account: String?, topic: String) {
    val copy = rememberCopy()
    val command = accessCommand(account, topic)
    Text(stringResource(R.string.access_command_help), style = MaterialTheme.typography.bodySmall)
    SelectionContainer { Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    TextButton(onClick = { copy(command) }) { Text(stringResource(R.string.copy_command)) }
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
                Text(stringResource(R.string.invite_offer, topic.shownName))
                Text(stringResource(R.string.invite_name_on, name, hostOf(server)), fontWeight = FontWeight.Bold)
                if (topic.ackTopic.isNotEmpty()) Text(
                    stringResource(R.string.invite_replaces, topic.ackTopic, hostOf(topic.ackHost)),
                )
                if (failed) Text(
                    when (problem) {
                        null -> stringResource(R.string.server_unreachable)
                        401, 403 -> stringResource(R.string.no_write_access_code, problem!!)
                        else -> stringResource(R.string.server_answered, problem!!)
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
                    if (code == 200) change { it.joined(server, name, Clock.now() / 1000) }
                }
            }) { Text(stringResource(if (checking) R.string.checking else R.string.join)) }
        },
        dismissButton = { TextButton(onClick = { change { it.copy(invite = "") } }) { Text(stringResource(R.string.no)) } },
    )
}

/** For a server that only exists at home: elsewhere, not reaching it is nothing to warn about. */
@Composable
fun HomeWifiSetting(server: String) {
    val context = LocalContext.current
    val state by Store.state.collectAsStateWithLifecycle()
    val home = state.homeWifi[server]
    // Permissions and location are changed elsewhere; bumping this looks at them again.
    var looked by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { looked++; onPauseOrDispose {} }
    DisposableEffect(Unit) {
        val forget = Wifi.watchLocation(context) { looked++ }
        onDispose { forget() }
    }
    val access = remember(looked) { Wifi.access(context) }
    // Asked for the permission: from then on it is said what is missing.
    var asked by rememberSaveable(server) { mutableStateOf(false) }
    // Switched on while the name could not be read: it is filled in as soon as it can.
    var filling by rememberSaveable(server) { mutableStateOf(false) }
    fun save(name: String?) {
        Store.update(context) { it.copy(homeWifi = if (name == null) it.homeWifi - server else it.homeWifi + (server to name)) }
        Watch.evaluate(context)
    }
    fun takeCurrent() {
        val name = Wifi.name(context, fresh = true)
        filling = name == null
        save(name.orEmpty())
    }
    LaunchedEffect(looked, filling) {
        if (!filling || !access.precise || !access.locationOn) return@LaunchedEffect
        // The name comes a moment after location is switched on.
        repeat(5) {
            val name = Wifi.name(context, fresh = true)
            if (name != null) {
                filling = false
                if (Store.state.value.homeWifi[server]?.isBlank() == true) save(name)
                return@LaunchedEffect
            }
            delay(1_000)
        }
        // Nothing is in the way, so there is no name to get. Later the phone may be on a Wi-Fi that is not home.
        filling = false
    }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        looked++
        Watch.evaluate(context)
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        looked++
        asked = true
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == true) takeCurrent()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.only_reachable_at_home), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Switch(checked = home != null, onCheckedChange = { on ->
                when {
                    !on -> {
                        filling = false
                        save(null)
                    }
                    Wifi.granted(context, Manifest.permission.ACCESS_FINE_LOCATION) -> takeCurrent()
                    else -> location.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    )
                }
            })
        }
        Text(
            stringResource(R.string.wifi_help, hostOf(server)),
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (home == null || !access.precise || !access.always) Text(
            stringResource(R.string.wifi_permission_help),
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (home != null) OutlinedTextField(
            home, { filling = false; save(it) }, singleLine = true, label = { Text(stringResource(R.string.name_of_the_home_wi_fi)) },
            modifier = Modifier.fillMaxWidth(),
        )
        // Follows the looks of the service too: a new Wi-Fi may have no name at first.
        val health by Watch.health.collectAsStateWithLifecycle()
        val problem = remember(looked, home, asked, health) {
            if (home == null) access.problem().takeIf { asked }
            else wifiProblem(listOf(home), access, Wifi.connected(context), Wifi.name(context))
        }
        if (problem != null) {
            Text(Watch.text(context, Reason(problem)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            val fix = Watch.fix(context, problem)
            // The one permission that is still to be asked for; everything else is changed in the settings.
            if (problem == Cause.WIFI_NAME && access.precise) Button(onClick = {
                background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }) { Text(stringResource(R.string.allow_location_all_the_time)) }
            else if (fix != null) Button(onClick = { quietly { context.startActivity(fix) } }) {
                Text(stringResource(if (problem == Cause.LOCATION_OFF) R.string.open_location_settings else R.string.open_app_settings))
            }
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
    if (topic.lastBeat == 0L) return stringResource(R.string.heartbeat_none_received)
    return stringResource(R.string.heartbeat_last, ago(topic.lastBeat), beatDue(topic.beatEvery * Timing.current.minute, topic.lastBeat, now).text(LocalResources.current))
}

/** Everything known about the heartbeat of [topic], one value per row, the countdowns running. */
@Composable
fun HeartbeatTable(topic: Topic) {
    val context = LocalContext.current
    val connected by ListenService.connected.collectAsStateWithLifecycle()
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
    // The kind says which row gets a color; the name is only text.
    val rows = listOfNotNull(
        Triple("status", stringResource(R.string.hb_status), stringResource(status.label)),
        Triple("", stringResource(R.string.hb_last), if (topic.lastBeat == 0L) stringResource(R.string.hb_none_yet) else "${moment(topic.lastBeat)}\n${ago(topic.lastBeat)}"),
        if (topic.lastBeat == 0L) null
        else Triple("", stringResource(R.string.hb_next), if (now < next) stringResource(R.string.hb_in, countdown(next - now)) else stringResource(R.string.hb_late, countdown(now - next))),
        Triple("alert", stringResource(R.string.hb_alert), if (status == Beat.MISSING) stringResource(R.string.hb_due) else stringResource(R.string.hb_in, countdown(alert - now))),
        Triple("", stringResource(R.string.hb_interval), stringResource(R.string.hb_interval_value, span(period), span(quietAfter(period)))),
        if (topic.prevBeat == 0L) null else Triple("", stringResource(R.string.hb_last_gap), countdown(topic.lastBeat - topic.prevBeat)),
        if (topic.beats == 0) null else Triple("", stringResource(R.string.hb_received), stringResource(R.string.hb_received_value, topic.beats, moment(topic.firstBeat))),
        Triple("", stringResource(R.string.hb_connected_since), ListenService.connectedAt[topic.id]?.takeIf { topic.id in connected }?.let(::moment) ?: stringResource(R.string.hb_not_connected)),
    )
    Column {
        rows.forEachIndexed { index, (kind, name, value) ->
            if (index > 0) HorizontalDivider(color = Muted.copy(alpha = 0.2f))
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Muted)
                Text(
                    value, Modifier.weight(1.4f), textAlign = TextAlign.End,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = when (kind) {
                        "status" -> statusColor
                        "alert" -> alertColor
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
    val copy = rememberCopy()
    val state by Store.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val rate = when (val minutes = topic.beatEvery) {
            0 -> stringResource(R.string.rate_x)
            60 -> stringResource(R.string.rate_hour)
            1440 -> stringResource(R.string.rate_24)
            else -> stringResource(R.string.rate_minutes, minutes)
        }
        Text(
            stringResource(R.string.heartbeat_rate_help, rate),
            style = MaterialTheme.typography.bodyMedium,
            color = Muted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to stringResource(R.string.off), 5 to stringResource(R.string.chip_5), 15 to stringResource(R.string.chip_15), 60 to stringResource(R.string.chip_1h), 1440 to stringResource(R.string.chip_24h)).forEach { (minutes, label) ->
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
            TextButton(onClick = { copy(command) }) { Text(stringResource(R.string.copy_command)) }
        }
    }
}
