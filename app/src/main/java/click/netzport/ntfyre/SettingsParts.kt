package click.netzport.ntfyre

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Rows that belong together: one rounded block with hairline gaps. */
@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleSmall, color = Accent)
        Column(Modifier.clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

// Most calls name the texts and the icon by position, so the modifier stays behind them.
@SuppressLint("ModifierParameter")
@Composable
fun Entry(
    title: String,
    supporting: String? = null,
    icon: Int? = null,
    color: Color = Scheme.primaryContainer,
    titleColor: Color = Scheme.onSurface,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** A further line below [supporting] that starts with a small icon in the color of the text. */
    note: Pair<Int, String>? = null,
    onClick: (() -> Unit)? = null,
) {
    // Deprecated since Compose 1.13; to be replaced, see #76.
    @Suppress("DEPRECATION")
    ListItem(
        headlineContent = { Text(title, color = titleColor) },
        supportingContent = supporting?.let {
            {
                Column {
                    Text(it)
                    note?.let { (noteIcon, text) ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(painterResource(noteIcon), null, Modifier.size(16.dp))
                            Text(text)
                        }
                    }
                }
            }
        },
        leadingContent = leading ?: icon?.let {
            {
                Box(Modifier.size(44.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                    Icon(painterResource(it), null, tint = onColor(color))
                }
            }
        },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Panel, supportingColor = Muted),
        modifier = modifier.clip(RoundedCornerShape(4.dp))
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
            .heightIn(min = 72.dp),
    )
}

/** Puts free-form content on the same surface as the rows. */
@Composable
fun Inset(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Panel).padding(16.dp)) { content() }
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
