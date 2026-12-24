package app.convoy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val UpdateState.worthSaying: Boolean
    get() = this is UpdateState.Available || this is UpdateState.Downloading || this is UpdateState.Ready || this is UpdateState.Failed

/** On the map before a ride: a newer Convoy is out, downloading, downloaded, or failed. Nothing otherwise. */
@Composable
internal fun UpdateBanner(update: UpdateState, onClick: () -> Unit, onLater: () -> Unit) {
    val later = "update_hide" to onLater
    when (update) {
        is UpdateState.Available -> InkNotice("Convoy ${update.release.version} is out", "Tap to update", "update_banner", onClick, close = later)
        is UpdateState.Downloading -> InkNotice("Downloading Convoy ${update.release.version}", "${percent(update.progress)}%", "update_banner", progress = update.progress)
        is UpdateState.Ready -> InkNotice("Convoy ${update.release.version} is ready", "Tap to install", "update_banner", onClick, close = later)
        is UpdateState.Failed -> InkNotice("The update didn't work", "${update.message} Tap to try again.", "update_banner", onClick, close = later)
        else -> Unit
    }
}

/** What's new in [release], before downloading it. */
@Composable
internal fun ColumnScope.UpdateCard(release: Release, installAllowed: Boolean, onUpdate: () -> Unit, onLater: () -> Unit, onClose: () -> Unit) {
    val ink = ink()
    CardHeader("Update to Convoy ${release.version}?", "update_card", about = null, onClose = onClose, long = true)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        val changes = release.changes
        for (v in changes) {
            // Skipped versions too, each under its number, so nothing they added goes unmentioned.
            if (changes.size > 1) InkNote(v.version, Modifier.padding(top = 10.dp))
            for (h in v.headlines) Text(h, style = InkText.item.copy(fontWeight = FontWeight(500)), color = ink.ink, modifier = Modifier.padding(vertical = 5.dp))
        }
        InkNote(
            buildString {
                if (release.apkBytes > 0) append("A ${megabytes(release.apkBytes)} MB download. ")
                append("Your group and settings stay.")
                if (!installAllowed) append(" The first time, Android asks you to let Convoy install apps: turn on Allow from this source, then go back.")
            },
            Modifier.padding(top = 10.dp, bottom = LocalInkSizes.current.aboveHalt),
        )
    }
    InkAnswers("Later", "update_later", onLater, "Update", "confirm_update", onUpdate)
}

/** Ending a ride: what that means for the others. */
@Composable
internal fun ColumnScope.EndRideCard(followed: Boolean, onEnd: () -> Unit, onClose: () -> Unit) {
    CardHeader(
        "End the ride?", "end_card", onClose = onClose,
        about = "You'll stop sharing your location, and halt calls won't reach you." + if (followed) " Your family sees that the ride is over." else "",
    )
    Spacer(Modifier.height(8.dp))
    // Under More, End ride is about here: a double tap there isn't an answer.
    val settled = rememberSettled()
    InkAnswers("Keep riding", "keep_riding", { if (settled()) onClose() }, "End ride", "confirm_end") { if (settled()) onEnd() }
}

internal fun percent(progress: Float) = (progress * 100).roundToInt()

private fun megabytes(bytes: Long) = (bytes / 1_000_000.0).roundToInt().coerceAtLeast(1)
