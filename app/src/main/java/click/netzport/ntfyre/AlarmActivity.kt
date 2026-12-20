package click.netzport.ntfyre

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Lights up the screen for a priority 5 alert, like an alarm clock does. */
class AlarmActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        // Stay lit for a short while only, to spare the battery if nobody is there.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Alarm.current.screenHeldUntil = SystemClock.elapsedRealtime() + LIT_MILLIS
        main.postDelayed({ window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }, LIT_MILLIS)
        Store.load(this)
        setContent { AlarmScreen(onFinished = ::finish) }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // In the foreground the volume keys arrive directly and leave the volume alone.
    // Lint takes the override of a platform method for one of a library-internal method.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) Alarm.current.muteRinging(this)
        return true
    }

    private companion object {
        const val LIT_MILLIS = 30_000L
    }
}

@Composable
private fun AlarmScreen(onFinished: () -> Unit) {
    val ringing by Alarm.current.ringing.collectAsStateWithLifecycle()
    val state by Store.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val alert = state.alerts.find { it.key in ringing }
    LaunchedEffect(alert == null) { if (alert == null) onFinished() }
    if (alert == null) return
    val topic = state.topics.find { it.id == alert.look }
    val color = Color(palette.pick(topic?.color ?: 0))

    MaterialTheme(Scheme) {
        Box(Modifier.fillMaxSize().background(Ink).background(Brush.verticalGradient(listOf(color.copy(alpha = 0.55f), Color.Transparent)))) {
            Backdrop()
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(112.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                        Icon(painterResource(alert.icon(topic)), null, Modifier.size(60.dp), tint = color)
                    }
                    Text(topic?.shownName.orEmpty(), color = Color.White.copy(alpha = 0.7f))
                    Text(alert.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(remember(alert.message, alert.markdown) { if (alert.markdown) markdown(alert.message) else AnnotatedString(alert.message) }, textAlign = TextAlign.Center, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    if (ringing.size > 1) Text(stringResource(R.string.alarm_more_ringing, ringing.size - 1), color = Color.White.copy(alpha = 0.7f))
                    Spacer(Modifier.weight(1f))
                    val wide = Modifier.fillMaxWidth().height(60.dp)
                    if (Alerts.ackable(state, alert)) Button(
                        onClick = { Alerts.work(context, alert.key) },
                        modifier = wide,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ink),
                    ) {
                        Icon(painterResource(R.drawable.sym_front_hand), null, Modifier.padding(end = 10.dp))
                        Text(stringResource(R.string.ack), style = MaterialTheme.typography.titleLarge)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        listOf(5, 30).forEach { minutes ->
                            FilledTonalButton(
                                onClick = { Alerts.mute(context, alert.key, Clock.now() + minutes * 60_000) },
                                modifier = Modifier.weight(1f).height(52.dp),
                            ) {
                                Icon(painterResource(R.drawable.sym_notifications_off), null, Modifier.padding(end = 6.dp).size(18.dp))
                                Text(stringResource(R.string.mute_minutes, minutes))
                            }
                        }
                    }
                    TextButton(onClick = { Alerts.done(context, alert.key) }) { Text(stringResource(R.string.close), color = Color.White) }
                }
            }
        }
    }
}
