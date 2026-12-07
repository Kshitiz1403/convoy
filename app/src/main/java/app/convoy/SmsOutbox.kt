package app.convoy

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

/**
 * Sends texts from this phone's SIM. Without mobile network Android doesn't queue a text, it just fails,
 * so a failed one is tried again every minute for up to half an hour. Each text says when it was written
 * ([SosText]), so one that arrives late can't mislead.
 *
 * Phone numbers are never logged.
 */
class SmsOutbox(
    private val ctx: Context,
    /** Every text tagged [tag] has gone out. */
    private val onAllSent: (tag: String) -> Unit,
    /** A text tagged [tag] failed for the first time (no network); retries follow. */
    private val onFirstFailure: (tag: String) -> Unit,
) {
    private companion object {
        const val ACTION_SENT = "app.convoy.action.SMS_SENT"
        const val RETRY_MS = 60_000L
        const val GIVE_UP_MS = 30 * 60_000L
    }

    private class Text(val id: Int, val tag: String, val number: String, val body: String, val firstTry: Long) {
        var partsLeft = 0
        var failed = false
        var nextTry = 0L
    }

    private val texts = mutableMapOf<Int, Text>()
    private val failedTags = mutableSetOf<String>()
    private var nextId = 1
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val t = texts[intent.getIntExtra("id", -1)] ?: return
            if (resultCode == Activity.RESULT_OK) {
                t.partsLeft--
                if (t.partsLeft <= 0 && !t.failed) finish(t)
            } else if (!t.failed) {
                t.failed = true
                t.nextTry = System.currentTimeMillis() + RETRY_MS
                Diag.log("SOS text not sent (result $resultCode): retrying in a minute")
                if (failedTags.add(t.tag)) onFirstFailure(t.tag)
            }
        }
    }

    fun canSend() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun send(tag: String, numbers: List<String>, body: String) {
        val now = System.currentTimeMillis()
        for (n in numbers) {
            val t = Text(nextId++, tag, n, body, now)
            texts[t.id] = t
            attempt(t)
        }
    }

    /** Try failed texts again; called every few seconds by the ride service. */
    fun retryDue() {
        val now = System.currentTimeMillis()
        for (t in texts.values.toList()) {
            if (!t.failed || now < t.nextTry) continue
            if (now - t.firstTry > GIVE_UP_MS) {
                Diag.log("SOS text given up after 30 minutes without network")
                texts.remove(t.id)
                continue
            }
            attempt(t)
        }
    }

    fun close() {
        if (registered) bestEffort { ctx.unregisterReceiver(receiver) }
        registered = false
        texts.clear()
    }

    private fun attempt(t: Text) {
        if (!registered) {
            ContextCompat.registerReceiver(ctx, receiver, IntentFilter(ACTION_SENT), ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        val sms = smsManager()
        if (sms == null || !canSend()) {
            texts.remove(t.id)
            return
        }
        val parts = sms.divideMessage(t.body)
        t.partsLeft = parts.size
        t.failed = false
        val sent = ArrayList<PendingIntent>(parts.size)
        repeat(parts.size) { i ->
            sent += PendingIntent.getBroadcast(
                ctx, t.id * 16 + i,
                Intent(ACTION_SENT).setPackage(ctx.packageName).putExtra("id", t.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        try {
            sms.sendMultipartTextMessage(t.number, null, parts, sent, null)
        } catch (e: Exception) {
            Diag.error("SOS text couldn't be handed to the phone", e)
            t.failed = true
            t.nextTry = System.currentTimeMillis() + RETRY_MS
            if (failedTags.add(t.tag)) onFirstFailure(t.tag)
        }
    }

    private fun finish(t: Text) {
        texts.remove(t.id)
        if (texts.values.none { it.tag == t.tag }) onAllSent(t.tag)
    }

    private fun smsManager(): SmsManager? =
        if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()
}
