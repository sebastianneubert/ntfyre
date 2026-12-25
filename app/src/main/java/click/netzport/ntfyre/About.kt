package click.netzport.ntfyre

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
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
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val version = Updates.versionOf(context)

    @Composable
    fun Section(title: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Muted)
    }

    @Composable
    fun Link(label: String, url: String) = TextButton(onClick = { quietly { browser.openUri(url) } }) { Text(label) }

    Column(
        Modifier.padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ntfyre $version", style = MaterialTheme.typography.titleLarge)
            CheckForUpdate()
        }
        Section(stringResource(R.string.alerts_you_can_acknowledge), stringResource(R.string.an_unofficial_ntfy_client_it_is_not_af))
        Section(stringResource(R.string.made_by), stringResource(R.string.sebastian_neubert))
        Section(
            stringResource(R.string.privacy),
            stringResource(R.string.about_privacy),
        )
        Section(
            stringResource(R.string.license),
            stringResource(R.string.about_license),
        )
        Column {
            Link(stringResource(R.string.source_code_and_changelog), SOURCE)
            Link(stringResource(R.string.license_text), "https://www.apache.org/licenses/LICENSE-2.0")
            Link(stringResource(R.string.about_ntfy), "https://ntfy.sh")
        }
    }
}

/** Asks github.com once, when tapped, and says here what came of it. */
@Composable
private fun CheckForUpdate() {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<Answer?>(null) }
    OutlinedButton(enabled = !asking, onClick = {
        asking = true
        answer = null
        scope.launch {
            try {
                answer = Updates.ask(context)
            } finally {
                asking = false
            }
        }
    }) { Text(stringResource(if (asking) R.string.checking else R.string.check_for_new_versions)) }
    val found = answer
    // A screen reader says the answer as soon as it is there.
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        if (found != null) Text(
            when (found) {
                Answer.Latest -> stringResource(R.string.version_latest)
                is Answer.Newer -> stringResource(R.string.version_available, found.version)
                Answer.Unknown -> stringResource(R.string.version_unknown)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (found is Answer.Newer) TextButton(onClick = { quietly { browser.openUri(Updates.PAGE) } }) { Text(stringResource(R.string.version_get)) }
}
