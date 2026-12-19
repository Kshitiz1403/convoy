package app.convoy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** On the map before a ride: a newer Convoy is out, downloading, downloaded, or failed. Nothing otherwise. */
@Composable
fun UpdateBanner(update: UpdateState, onClick: () -> Unit, onLater: () -> Unit) {
    when (update) {
        is UpdateState.Available -> InkNotice("Convoy ${update.release.version} is out", "Tap to update", "update_banner", onClick, onClose = onLater, closeTag = "update_hide")
        is UpdateState.Downloading -> InkNotice("Downloading Convoy ${update.release.version}", "${percent(update.progress)}%", "update_banner") {
            LinearProgressIndicator(progress = { update.progress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp))
        }
        is UpdateState.Ready -> InkNotice("Convoy ${update.release.version} is ready", "Tap to install", "update_banner", onClick, onClose = onLater, closeTag = "update_hide")
        is UpdateState.Failed -> InkNotice("The update didn't work", "${update.message} Tap to try again.", "update_banner", onClick, onClose = onLater, closeTag = "update_hide")
        else -> Unit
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
