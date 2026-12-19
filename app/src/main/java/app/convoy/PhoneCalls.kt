package app.convoy

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.json.JSONObject

/*
 * Phoning a friend from Convoy, instead of looking them up in the phone app. (Not to be confused with a [Call],
 * a spoken heads-up to the group.)
 */

/** Where to reach a friend. [pickedAs]: picked from this phone's contacts, under this name; null: they shared it themselves. */
data class FriendNumber(val number: String, val pickedAs: String? = null)

/** Who can be phoned, and on which number. Pure logic, unit-tested. */
object FriendNumbers {
    /**
     * [picked]: from this phone's contacts, by Convoy ID. Only for friends who haven't shared a number: their own
     * is the one they keep up to date.
     */
    fun of(riders: Collection<Rider>, myId: String?, picked: Map<String, SosContact>): Map<String, FriendNumber> = buildMap {
        for (r in riders) {
            if (r.uid == myId) continue
            val own = r.phone?.let(::dialable)
            if (own != null) put(r.uid, FriendNumber(own))
            else picked[r.uid]?.let { c -> dialable(c.number)?.let { put(r.uid, FriendNumber(it, c.name.ifBlank { c.number })) } }
        }
    }

    /**
     * Only digits and a leading +, or null if that's not a number. What a friend typed goes straight to the phone,
     * and with * or # in it, it could be a code that changes this phone's settings (forwarding its calls, say).
     */
    fun dialable(number: String): String? = SosText.clean(number).takeIf { n -> n.count(Char::isDigit) >= 3 }

    fun parse(json: String?): Map<String, SosContact> = runCatching {
        val all = JSONObject(json ?: return emptyMap())
        all.keys().asSequence().associateWith { uid ->
            val o = all.getJSONObject(uid)
            SosContact(o.optString("name"), o.getString("number"))
        }
    }.getOrDefault(emptyMap())

    fun toJson(picked: Map<String, SosContact>): String =
        JSONObject().apply { picked.forEach { (uid, c) -> put(uid, JSONObject().put("name", c.name).put("number", c.number)) } }.toString()
}

object PhoneCalls {
    /** India's one emergency number, which mobile phones elsewhere connect too. */
    const val EMERGENCY = "112"

    fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    /** Opens the phone app with 112 filled in. Android doesn't let apps place an emergency call themselves. */
    fun dialEmergency(context: Context) {
        Diag.log("opening the phone app for 112")
        try {
            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", EMERGENCY, null)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "This phone can't make calls.", Toast.LENGTH_LONG).show()
        }
    }

    /** The same as [call], for a notification's button. */
    fun intent(context: Context, number: String): Intent =
        Intent(if (allowed(context)) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))

    /** Calls [number] straight away. Without Android's permission, the phone app opens with it filled in. */
    fun call(context: Context, number: String) {
        val straightAway = allowed(context)
        val tel = Uri.fromParts("tel", number, null)
        try {
            context.startActivity(intent(context, number))
            Diag.log(if (straightAway) "phoning a friend" else "phoning a friend, by way of the phone app") // never the number
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "This phone can't make calls.", Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            bestEffort { context.startActivity(Intent(Intent.ACTION_DIAL, tel)) }
        }
    }
}

/** Speed dial: everyone in the group, one big row each. */
@Composable
internal fun ColumnScope.SpeedDialCard(
    friends: List<Rider>,
    numbers: Map<String, FriendNumber>,
    color: (String) -> Color,
    status: (Rider) -> FriendStatus,
    /** Friends have my number too. */
    myNumberShared: Boolean,
    onCall: (Rider) -> Unit,
    /** Choose a friend's number from the contacts. */
    onPick: (Rider) -> Unit,
    onAddMine: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    CardHeader(title = "Call a friend", titleTag = "call_friends", about = null, onClose = onClose) { Badge(Ic.call, signals.go, signals.onGo) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in friends) {
            val known = r.uid in numbers
            val s = status(r)
            Surface(
                onClick = { if (known) onCall(r) else onPick(r) },
                shape = MaterialTheme.shapes.medium,
                color = colors.surfaceContainer,
                modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp).testTag("phone_${r.name}"),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(r.name, color(r.uid), 44.dp, faded = s.faded)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (known) s.text else "Tap to pick their number from your contacts",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (known && s.alarming) colors.error else colors.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(
                        Modifier.size(52.dp).background(if (known) signals.go else colors.surfaceContainerHighest, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(if (known) Ic.call else Ic.add), if (known) "Call" else "Add number",
                            tint = if (known) signals.onGo else colors.onSurface, modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
        }
        if (!myNumberShared) {
            TextButton(onClick = onAddMine, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).testTag("phone_mine")) {
                Text("Add your number so they can call you")
            }
        }
    }
}
