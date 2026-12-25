package click.netzport.ntfyre

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun connection(topic: Topic, connected: Set<String>): String {
    val errors by ListenService.errors.collectAsStateWithLifecycle()
    return when {
        !topic.enabled -> stringResource(R.string.conn_off)
        topic.id in connected -> stringResource(R.string.conn_connected)
        needsLogin(errors[topic.id]) -> stringResource(R.string.conn_login)
        errors[topic.id] != null -> stringResource(R.string.conn_error, errors[topic.id]!!)
        else -> stringResource(R.string.conn_connecting)
    }
}

/** For a row whose server refuses the login; null otherwise. */
private fun signInButton(status: Int?, onClick: () -> Unit): (@Composable () -> Unit)? =
    if (needsLogin(status)) ({ Button(onClick = onClick) { Text(stringResource(R.string.sign_in)) } }) else null

@Composable
fun TopicList(
    state: State,
    connected: Set<String>,
    onOpen: (Topic) -> Unit,
    onSwitch: (Topic, Boolean) -> Unit,
    onSignIn: (String) -> Unit,
) {
    if (state.topics.isEmpty()) {
        Text(stringResource(R.string.no_topics_yet), Modifier.fillMaxWidth().padding(16.dp), color = Muted)
        return
    }
    val errors by ListenService.errors.collectAsStateWithLifecycle()
    Group {
        state.topics.forEach { topic ->
            val beat = key(topic.id) { heartbeatLine(topic) }
            Entry(
                topic.shownName,
                listOfNotNull(
                    "${hostOf(topic.server)}/${topic.name}".takeIf { topic.label.isNotEmpty() } ?: hostOf(topic.server),
                    connection(topic, connected),
                ).joinToString(" · "),
                note = beat?.let { R.drawable.sym_favorite to it },
                leading = { Badge(topic, Modifier.alpha(if (topic.enabled) 1f else 0.4f)) },
                titleColor = if (topic.enabled) Scheme.onSurface else Muted,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        signInButton(errors[topic.id]) { onSignIn(topic.server) }?.invoke()
                        val receive = stringResource(R.string.receive_topic, topic.shownName)
                        Switch(
                            topic.enabled, { onSwitch(topic, it) },
                            Modifier.semantics { contentDescription = receive },
                        )
                    }
                },
            ) { onOpen(topic) }
        }
    }
}

/** Everything about one topic at a glance; each row leads to its own page. */
@Composable
fun TopicOverview(
    topic: Topic,
    state: State,
    connected: Set<String>,
    onOpen: (Screen) -> Unit,
    onChange: (Topic) -> Unit,
    onMove: (String, String) -> Unit,
    onSignIn: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val errors by ListenService.errors.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf(false) }
    Group(stringResource(R.string.channel)) {
        Entry(stringResource(R.string.name_color_and_icon), if (topic.label.isEmpty()) topic.name else "${topic.label} · ${topic.name}", leading = { Badge(topic) }) { onOpen(Screen.LOOK) }
        Entry(
            stringResource(R.string.server_and_topic), "${hostOf(topic.server)}/${topic.name} · ${connection(topic, connected)}",
            R.drawable.sym_dns,
            trailing = signInButton(errors[topic.id]) { onSignIn(topic.server) },
        ) { moving = true }
        Entry(stringResource(R.string.alarm_tone), stringResource(R.string.tone_priority, stringResource(tones.pick(topic.tone).first)), R.drawable.sym_notifications_active) { onOpen(Screen.TONE) }
        Entry(stringResource(R.string.your_name_in_this_topic), state.userName(topic), R.drawable.sym_front_hand) { naming = true }
    }
    if (moving) Move(topic, state, onDismiss = { moving = false }, onMove = onMove)
    Group(stringResource(R.string.delivery)) {
        Entry(
            stringResource(R.string.response_channel),
            if (topic.ackTopic.isEmpty()) stringResource(R.string.off) else stringResource(R.string.on_host, hostOf(topic.ackHost)),
            R.drawable.sym_chat_bubble,
        ) { onOpen(Screen.BACK_CHANNEL) }
        val beat = heartbeatLine(topic)
        Entry(
            stringResource(R.string.heartbeat),
            when (val minutes = topic.beatEvery) {
                0 -> stringResource(R.string.off)
                60 -> stringResource(R.string.every_hour)
                1440 -> stringResource(R.string.every_24)
                else -> stringResource(R.string.every_minutes, minutes)
            },
            R.drawable.sym_monitor_heart,
            note = beat?.let { R.drawable.sym_favorite to it },
        ) { onOpen(Screen.HEARTBEAT) }
        val possible = homeWifiPossible(topic.server)
        Entry(
            stringResource(R.string.home_wi_fi),
            if (!possible) stringResource(R.string.wifi_only_own)
            else state.homeWifi[topic.server]?.let { stringResource(R.string.wifi_only_on, it.ifEmpty { stringResource(R.string.wifi_no_name) }) } ?: stringResource(R.string.off),
            R.drawable.sym_wifi,
            modifier = Modifier.alpha(if (possible) 1f else 0.5f),
            onClick = if (possible) ({ onOpen(Screen.WIFI) }) else null,
        )
        Entry(stringResource(R.string.setup_send_test), stringResource(R.string.setup_test_entry_help), R.drawable.sym_bolt) { onOpen(Screen.TEST) }
    }
    Group {
        Entry(stringResource(R.string.remove_topic), titleColor = MaterialTheme.colorScheme.error) { removing = true }
    }
    if (naming) {
        var name by rememberSaveable { mutableStateOf(topic.myName) }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.your_name_in_this_topic)) },
            text = {
                OutlinedTextField(
                    name, { name = it.take(40) }, singleLine = true,
                    placeholder = { Text(state.userName(topic.copy(myName = ""))) },
                    supportingText = { Text(stringResource(R.string.empty_uses_your_general_name)) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    naming = false
                    onChange(topic.copy(myName = name))
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (removing) Confirm(
        stringResource(R.string.remove_title, topic.shownName),
        stringResource(R.string.remove_text),
        action = stringResource(R.string.remove_action),
        onDismiss = { removing = false },
        onConfirm = onRemove,
    )
}

@Composable
private fun Move(topic: Topic, state: State, onDismiss: () -> Unit, onMove: (String, String) -> Unit) {
    var server by rememberSaveable { mutableStateOf(hostOf(topic.server)) }
    var name by rememberSaveable { mutableStateOf(topic.name) }
    val url = serverUrl(server)
    val valid = url != null && isTopicName(name)
    val changed = valid && topicId(url, name) != topic.id
    val problem = when {
        !valid -> stringResource(R.string.invalid_topic)
        !changed -> null
        state.topics.any { it.id == topicId(url, name) } -> stringResource(R.string.already_subscribed)
        state.isBackChannel(url, name) -> stringResource(R.string.is_response_channel)
        else -> null
    }
    val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.server_and_topic)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    server, { server = it.trim() }, singleLine = true, label = { Text(stringResource(R.string.server)) },
                    placeholder = { Text("ntfy.sh") }, isError = url == null,
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    name, { name = it.trim() }, singleLine = true, label = { Text(stringResource(R.string.topic)) },
                    keyboardOptions = plain,
                )
                Text(
                    when {
                        problem != null -> problem
                        topic.losesBackChannel(url!!) -> stringResource(R.string.move_old_server)
                        else -> stringResource(R.string.move_stay)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem != null) MaterialTheme.colorScheme.error else Muted,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = changed && problem == null, onClick = {
                onDismiss()
                onMove(url!!, name)
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Look(topic: Topic, onChange: (Topic) -> Unit) {
    // A preview that looks like an alert card of this topic.
    val color = Color(palette.pick(topic.color))
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(Panel)
            .background(Brush.linearGradient(listOf(
                color.copy(alpha = 0.4f),
                lerp(color, Color.Black, 0.65f).copy(alpha = 0.65f),
                lerp(color, Color.Black, 0.75f).copy(alpha = 0.6f),
            )))
            .background(color.copy(alpha = 0.2f))
            .border(1.dp, color.copy(alpha = 0.5f), shape)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            Icon(painterResource(icons.pick(topic.symbol)), null, Modifier.size(28.dp), tint = lerp(color, Color.Black, 0.25f))
        }
        Column(Modifier.weight(1f)) {
            Text(topic.shownName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // With a name of your own, the topic it stands for stays in view.
            Text(
                if (topic.label.isEmpty()) hostOf(topic.server) else "${hostOf(topic.server)}/${topic.name}",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    // Saved as typed, minus the blanks around it; the field keeps what is being typed.
    var label by rememberSaveable { mutableStateOf(topic.label) }
    OutlinedTextField(
        label, { label = it.take(40); onChange(topic.copy(label = label.trim())) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        label = { Text(stringResource(R.string.name)) },
        placeholder = { Text(topic.name) },
        supportingText = { Text(stringResource(R.string.only_on_this_phone_empty_shows_the_top)) },
    )
    Group(stringResource(R.string.color)) {
        Column(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 16.dp, vertical = 8.dp)) {
            // One row per color, light to dark.
            // A topic with a color that has no row of its own gets its row below the others.
            val own = topic.color.mod(palette.size)
            val rows = if (shades.any { own in it }) shades else shades + listOfNotNull(rowOf(own))
            rows.forEachIndexed { rowIndex, row ->
                val family = shadeNames.getOrNull(rowIndex)?.let { stringResource(it) } ?: stringResource(R.string.color_other)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEachIndexed { shade, index ->
                        val selected = index == topic.color.mod(palette.size)
                        val shadeText = stringResource(R.string.color_shade, family, shade + 1, row.size)
                        // The circle is small, the area to tap is not.
                        Box(
                            Modifier.size(48.dp).clip(CircleShape)
                                .selectable(selected, role = Role.RadioButton) { onChange(topic.copy(color = index)) }
                                // The circle says nothing to a screen reader: name the color and how light it is.
                                .semantics { contentDescription = shadeText },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(Color(palette[index]))
                                    .border(if (selected) 3.dp else 0.dp, if (selected) Scheme.onSurface else Color.Transparent, CircleShape),
                            )
                        }
                    }
                }
            }
        }
    }
    Group(stringResource(R.string.icon)) {
        val resources = LocalResources.current
        // As many to a row as fit, spread so that the margins left and right are the same.
        BoxWithConstraints(Modifier.fillMaxWidth().background(Panel).padding(12.dp)) {
            val columns = (maxWidth / 48.dp).toInt().coerceAtLeast(1)
            Column {
                iconOrder.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { index ->
                            val selected = index == topic.symbol.mod(icons.size)
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                FilledIconToggleButton(checked = selected, onCheckedChange = { onChange(topic.copy(symbol = index)) }) {
                                    Icon(painterResource(icons[index]), iconName(resources, icons[index]))
                                }
                            }
                        }
                        // The last row keeps the places of the missing icons.
                        repeat(columns - row.size) { Spacer(Modifier.size(48.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
fun Tone(topic: Topic, onChange: (Topic) -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) { onDispose { Alarm.current.stopPreview() } }
    Text(stringResource(R.string.rings_for_priority_5_also_in_do_not_di), Modifier.padding(horizontal = 16.dp), color = Muted)
    Text(stringResource(R.string.sounds), Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleSmall, color = Accent)
    // Two columns, so that the list stays short; the first half down the left, the rest down the right.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        toneOrder.chunked((toneOrder.size + 1) / 2).forEach { members ->
            Box(Modifier.weight(1f)) {
                Group {
                    members.forEach { index ->
                        val selected = index == topic.tone.mod(tones.size)
                        Entry(
                            stringResource(tones[index].first),
                            leading = { RadioButton(selected = selected, onClick = null) },
                            modifier = Modifier.selectable(selected, role = Role.RadioButton) {
                                onChange(topic.copy(tone = index))
                                Alarm.current.preview(context, index)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AddTopic(state: State, onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val defaultServer = state.defaultServer
    val parsed = parseTopic(input, defaultServer)
    val problem = parsed?.let { (server, name) ->
        when {
            state.topics.any { it.id == topicId(server, name) } -> stringResource(R.string.already_subscribed)
            state.isBackChannel(server, name) -> stringResource(R.string.is_response_channel)
            else -> null
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_topic)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.topic_or_https_server_topic)) },
                // Say where it goes: a name alone does not show the server.
                supportingText = {
                    Text(
                        when {
                            problem != null -> problem
                            parsed != null -> stringResource(R.string.add_on, hostOf(parsed.first))
                            serverUrl(defaultServer) == null -> stringResource(R.string.add_default_invalid)
                            else -> stringResource(R.string.add_name_alone, hostOf(serverUrl(defaultServer)!!))
                        },
                    )
                },
                isError = problem != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                ),
            )
        },
        confirmButton = {
            TextButton(enabled = parsed != null && problem == null, onClick = { onAdd(parsed!!.first, parsed.second) }) { Text(stringResource(R.string.subscribe)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The rows of [shades], in the order they are shown. */
private val shadeNames = listOf(R.string.color_fire_orange, R.string.color_red, R.string.color_yellow, R.string.color_green, R.string.color_blue, R.string.color_purple)

/** "sym_door_front" -> "door front": the drawables are named after what they show. */
private fun iconName(resources: android.content.res.Resources, id: Int) =
    resources.getResourceEntryName(id).removePrefix("sym_").replace('_', ' ')
