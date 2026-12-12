package click.netzport.ntfyre

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Ntfyre $version", style = MaterialTheme.typography.titleLarge)
        Section("Alerts you can acknowledge", "An unofficial ntfy client. It is not affiliated with or endorsed by the ntfy project.")
        Section("Made by", "Sebastian Neubert")
        Section(
            "Privacy",
            "No ads, no tracking, no accounts with us. Ntfyre connects only to the ntfy servers of your topics. " +
                "Alerts and settings stay on this phone, logins are stored encrypted. What you publish, " +
                "such as your name on an acknowledgement, is stored by that server. \"Only reachable at home\" " +
                "needs the location permission to read the Wi-Fi name; no position is read or sent.",
        )
        Section(
            "License",
            "Apache License 2.0, provided without any warranty. Do not rely on it as your only way to be alerted.\n" +
                "Includes AndroidX, Jetpack Compose, Kotlin and Google Material Symbols (all Apache License 2.0).",
        )
        Column {
            Link("Source code and changelog", SOURCE)
            Link("License text", "https://www.apache.org/licenses/LICENSE-2.0")
            Link("About ntfy", "https://ntfy.sh")
        }
    }
}
