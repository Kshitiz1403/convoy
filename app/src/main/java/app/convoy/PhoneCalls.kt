package app.convoy

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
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

/** Speed dial: everyone in the group, one big name each. */
@Composable
internal fun ColumnScope.SpeedDialCard(
    friends: List<Rider>,
    numbers: Map<String, FriendNumber>,
    status: (Rider) -> FriendStatus,
    /** Friends have my number too. */
    myNumberShared: Boolean,
    onCall: (Rider) -> Unit,
    /** Choose a friend's number from the contacts. */
    onPick: (Rider) -> Unit,
    onAddMine: () -> Unit,
    onClose: () -> Unit,
) {
    val ink = ink()
    val small = LocalInkSizes.current.small
    CardHeader(title = "Call", titleTag = "call_friends", about = null, onClose = onClose)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        val name = InkText.word.copy(fontWeight = FontWeight(450), fontSize = if (small) 36.sp else 44.sp, letterSpacing = (-0.05).em)
        for (r in friends) {
            val known = r.uid in numbers
            val s = status(r)
            InkChoice(
                r.name, if (known) s.text else "Add number", "phone_${r.name}", name, if (small) 72.dp else 86.dp,
                noteStyle = if (known) InkText.plain else InkText.small, noteColor = if (!known) ink.ink else if (s.alarming) ink.word else ink.muted,
            ) { if (known) onCall(r) else onPick(r) }
        }
    }
    if (myNumberShared) Spacer(Modifier.height(8.dp))
    else InkWord("Add your number so they can call you", "phone_mine", modifier = Modifier.padding(top = 8.dp).heightIn(min = 60.dp), onClick = onAddMine)
}
