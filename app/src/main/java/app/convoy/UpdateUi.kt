package app.convoy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** On the map before a ride: a newer Convoy is out, downloading, downloaded, or failed. Nothing otherwise. */
@Composable
fun UpdateBanner(update: UpdateState, onClick: () -> Unit) {
    val text = when (update) {
        is UpdateState.Available -> "Convoy ${update.release.version} is out. Tap to update."
        is UpdateState.Downloading -> "Downloading Convoy ${update.release.version}… ${percent(update.progress)}%"
        is UpdateState.Ready -> "Convoy ${update.release.version} is downloaded. Tap to install."
        is UpdateState.Failed -> "${update.message} Tap to try again."
        else -> return
    }
    val clickable = update !is UpdateState.Downloading
    val failed = update is UpdateState.Failed
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (failed) colors.errorContainer else colors.primaryContainer,
        contentColor = if (failed) colors.onErrorContainer else colors.onPrimaryContainer,
        shadowElevation = 2.dp,
        modifier = Modifier.testTag("update_banner").then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(Ic.update), null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
            if (update is UpdateState.Downloading) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { update.progress }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** What's new in [release], before downloading it. */
@Composable
fun UpdateDialog(release: Release, installAllowed: Boolean, onUpdate: () -> Unit, onLater: () -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        modifier = DialogTags,
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(Ic.update), null) },
        title = { Text("Update to Convoy ${release.version}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val changes = release.changes
                if (changes.isNotEmpty()) {
                    Text("What's new", style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    for (v in changes) {
                        // Skipped versions too, each under its number, so nothing they added goes unmentioned.
                        if (changes.size > 1) {
                            Text(
                                v.version,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.primary,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        for (h in v.headlines) Text("•  $h")
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    buildString {
                        if (release.apkBytes > 0) append("A ${megabytes(release.apkBytes)} MB download. ")
                        append("Your group and settings stay.")
                        if (!installAllowed) {
                            append(" The first time, Android asks you to let Convoy install apps: turn on Allow from this source, then go back.")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onUpdate, modifier = Modifier.testTag("confirm_update")) { Text("Update") } },
        dismissButton = { TextButton(onClick = onLater, modifier = Modifier.testTag("update_later")) { Text("Later") } },
    )
}

internal fun percent(progress: Float) = (progress * 100).roundToInt()

private fun megabytes(bytes: Long) = (bytes / 1_000_000.0).roundToInt().coerceAtLeast(1)
