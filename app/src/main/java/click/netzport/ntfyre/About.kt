package click.netzport.ntfyre

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private const val SOURCE = "https://github.com/sebastianneubert/ntfyre"

/** What this is, who made it, what happens with the data. */
@Composable
fun About() {
    val browser = LocalUriHandler.current

    @Composable
    fun Section(title: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Muted)
    }

    @Composable
    fun Link(label: String, url: String) = Entry(label) { quietly { browser.openUri(url) } }

    Version()
    Inset {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Section(stringResource(R.string.alerts_you_can_acknowledge), stringResource(R.string.an_unofficial_ntfy_client_it_is_not_af))
            Section(stringResource(R.string.made_by), stringResource(R.string.sebastian_neubert))
            Section(stringResource(R.string.privacy), stringResource(R.string.about_privacy))
            Section(stringResource(R.string.license), stringResource(R.string.about_license))
        }
    }
    Group {
        Link(stringResource(R.string.source_code_and_changelog), SOURCE)
        Link(stringResource(R.string.license_text), "https://www.apache.org/licenses/LICENSE-2.0")
        Link(stringResource(R.string.about_ntfy), "https://ntfy.sh")
    }
}

/** The installed version. The button asks github.com once whether there is a newer one, and then leads to it. */
@Composable
private fun Version() {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val installed = remember { Updates.versionOf(context) }
    var asking by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<Answer?>(null) }
    val found = answer
    Inset {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(Scheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.sym_update), null, tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text("Ntfyre $installed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    // A screen reader says the answer as soon as it is there.
                    Text(
                        when (found) {
                            null -> stringResource(if (asking) R.string.checking else R.string.version_ask_help)
                            Answer.Latest -> stringResource(R.string.version_latest)
                            is Answer.Newer -> stringResource(R.string.version_available, found.version)
                            Answer.Unknown -> stringResource(R.string.version_unknown)
                        },
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (found is Answer.Newer) Color(0xFF34D399) else Muted,
                    )
                }
            }
            if (found is Answer.Newer) Button(onClick = { quietly { browser.openUri(Updates.PAGE) } }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.version_get))
            } else FilledTonalButton(
                enabled = !asking,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    asking = true
                    answer = null
                    scope.launch {
                        try {
                            answer = Updates.ask(context)
                        } finally {
                            asking = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.check_for_new_versions)) }
        }
    }
}
