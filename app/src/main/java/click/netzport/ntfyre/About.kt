package click.netzport.ntfyre

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private const val SOURCE = "https://github.com/sebastianneubert/ntfyre"

/** What this is, who made it, what happens with the data. */
@Composable
fun About() {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    @Composable
    fun Section(title: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Muted)
    }

    @Composable
    fun Link(label: String, url: String) = TextButton(onClick = { runCatching { browser.openUri(url) } }) { Text(label) }

    Column(
        Modifier.padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Ntfyre $version", style = MaterialTheme.typography.titleLarge)
        Section(stringResource(R.string.alerts_you_can_acknowledge), stringResource(R.string.an_unofficial_ntfy_client_it_is_not_af))
        Section(stringResource(R.string.made_by), stringResource(R.string.sebastian_neubert))
        Section(
            stringResource(R.string.privacy),
            stringResource(R.string.about_privacy),
        )
        Section(
            stringResource(R.string.license),
            "Apache License 2.0, provided without any warranty. Do not rely on it as your only way to be alerted.\n" +
                "Includes AndroidX, Jetpack Compose, Kotlin and Google Material Symbols (all Apache License 2.0).\n" +
                "The alarm tones were made for Ntfyre.",
        )
        Column {
            Link(stringResource(R.string.source_code_and_changelog), SOURCE)
            Link(stringResource(R.string.license_text), "https://www.apache.org/licenses/LICENSE-2.0")
            Link(stringResource(R.string.about_ntfy), "https://ntfy.sh")
        }
    }
}
