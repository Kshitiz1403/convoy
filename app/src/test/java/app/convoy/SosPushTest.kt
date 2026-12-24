package app.convoy

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** A friend's SOS on a phone without a ride running: the push, who it's for, and the notification. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SosPushTest {
    private val now = 1_765_000_000_000L
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val nm = app.getSystemService(NotificationManager::class.java)

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Notifs.createChannels(app)
    }

    // What functions/messages.js sends (tools/test-functions.js checks that side).
    private val data = mapOf(
        "type" to "sos", "code" to "K7QX2M", "id" to "e1", "by" to "ravi", "name" to "Ravi", "ts" to "${now - 20_000}",
        "lat" to "18.49", "lng" to "73.8", "phone" to "+919876500002",
    )
    private val push = SosPushes.parse(data)!!

    @Test fun `parses the Cloud Function's message`() {
        assertEquals(
            SosPush("K7QX2M", Halt("e1", "ravi", "Ravi", Reason.SOS, 18.49, 73.8, now - 20_000, cancelled = false), "+919876500002"), push,
        )
        val bare = SosPushes.parse(data - "lat" - "lng" - "phone" - "name" + ("crash" to "true") + ("cancelled" to "true"))!!
        assertEquals(Halt("e1", "ravi", "A friend", Reason.SOS, null, null, now - 20_000, cancelled = true, crash = true), bare.halt)
        assertNull(bare.phone)
    }

    @Test fun `an invite isn't an SOS, nor is one that makes no sense`() {
        assertNull(SosPushes.parse(mapOf("type" to "ride_started", "code" to "K7QX2M", "by" to "ravi", "startedAt" to "1")))
        for (key in listOf("id", "by", "ts", "code")) assertNull(key, SosPushes.parse(data - key))
        assertNull(SosPushes.parse(data + ("ts" to "noon")))
        assertNull("and an SOS isn't an invite", RideInvites.parse(data))
    }

    @Test fun `for friends in the group without a ride running, for six hours`() {
        fun shows(p: SosPush = push, me: String? = "asha", groups: List<String> = listOf("AE7CRX", "K7QX2M"), ridingWith: String? = null) =
            SosPushes.shouldShow(p, me, groups, ridingWith, now)
        assertTrue(shows())
        assertFalse("my own", shows(me = "ravi"))
        assertFalse("left that group", shows(groups = listOf("P4WN8Q")))
        assertFalse("the ride has it", shows(ridingWith = "K7QX2M"))
        assertTrue("a ride with another group doesn't", shows(ridingWith = "AE7CRX"))
        assertFalse("long ago", shows(push.copy(halt = push.halt.copy(ts = now - Thresholds.SOS_VISIBLE_MS))))
        assertTrue("cancelled: they should know", shows(push.copy(halt = push.halt.copy(cancelled = true))))
    }

    /** Shows it as the phone would: the service is started, and puts up the notification. */
    private fun show(h: Halt = push.halt, number: String? = push.phone): SosAlarmService {
        assertTrue(Notifs.showSos(app, h, number))
        assertEquals(SosAlarmService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
        return Robolectric.buildService(SosAlarmService::class.java).create().startCommand(0, 1).get().also { ShadowLooper.idleMainLooper() }
    }
    private fun shown(): List<Notification> = shadowOf(nm).allNotifications
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun intentOf(p: PendingIntent): Intent = shadowOf(p).savedIntent

    @Test fun `sounds like an alarm, offers Call and Navigate, and opens the help card`() {
        show()
        val n = shown().single()
        assertEquals("SOS from Ravi", n.title)
        assertEquals(listOf("Call Ravi", "Navigate"), n.actions.map { it.title.toString() })
        val call = behind(n.actions[0])
        assertEquals("+919876500002", call.data!!.schemeSpecificPart)
        assertEquals(Intent.ACTION_DIAL, call.action) // not allowed to call by itself here
        val open = intentOf(n.contentIntent)
        assertEquals(MainActivity.ACTION_HELP to "ravi", open.action to open.getStringExtra(MainActivity.EXTRA_UID))
        assertEquals("stays until it's dealt with", 0L, n.timeoutAfter)
        assertEquals("red, as a halt is", 0xFFD3221A.toInt(), n.color)
        assertNull("Android may mute a notification's own sound", nm.getNotificationChannel(n.channelId).sound)
    }

    @Test fun `on a ride with another group it's said instead, once, and opens in its own group`() {
        var said = 0
        repeat(2) { assertTrue(Notifs.showSos(app, push.halt, push.phone, push.code, "your group with Meera", say = { said++ })) }
        assertEquals(1, said)
        assertNull("no siren over it", shadowOf(app).nextStartedService)
        val n = shown().single()
        assertEquals("In your group with Meera. Tap for where Ravi is, 112 and medical details.", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("K7QX2M", intentOf(n.contentIntent).getStringExtra(MainActivity.EXTRA_CODE))
        assertEquals(listOf("Call Ravi", "Navigate"), n.actions.map { it.title.toString() })
    }

    @Test fun `invites from two groups each join their own`() {
        Notifs.showInvite(app, Invite("K7QX2M", "ravi", "Ravi", now), "your group with Meera")
        Notifs.showInvite(app, Invite("P4WN8Q", "kabir", "Kabir", now), "your group with Zoya")
        assertEquals("In your group with Zoya. Join to share your location.", shown().first { it.title.startsWith("Kabir") }.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(setOf("Ravi started a ride", "Kabir started a ride"), shown().map { it.title }.toSet())
        for (n in shown()) {
            val code = if (n.title.startsWith("Ravi")) "K7QX2M" else "P4WN8Q"
            val join = intentOf(n.actions.single().actionIntent)
            assertEquals(MainActivity.ACTION_JOIN_RIDE to code, join.action to join.getStringExtra(MainActivity.EXTRA_CODE))
            val open = intentOf(n.contentIntent)
            assertEquals(MainActivity.ACTION_GROUP to code, open.action to open.getStringExtra(MainActivity.EXTRA_CODE))
        }
        // A second start in the same group takes the first one's place.
        Notifs.showInvite(app, Invite("K7QX2M", "meera", "Meera", now), "your group with Ravi")
        assertEquals(setOf("Meera started a ride", "Kabir started a ride"), shown().map { it.title }.toSet())
        Notifs.clearInvites(app)
        assertEquals(emptyList<Notification>(), shown())
    }

    @Test fun `the same push twice sounds once`() {
        show()
        assertTrue("still 'got it'", Notifs.showSos(app, push.halt, push.phone))
        assertNull(shadowOf(app).nextStartedService)
    }

    /** What a button does in the end, once it has stopped the siren. */
    private fun behind(action: Notification.Action): Intent {
        val buttons = Robolectric.buildActivity(SosButtonActivity::class.java, intentOf(action.actionIntent)).create().get()
        assertTrue(buttons.isFinishing)
        return shadowOf(buttons).nextStartedActivity
    }

    @Test fun `the siren's service ends with the siren, and leaves the notification`() {
        val service = show()
        assertFalse(shadowOf(service).isStoppedBySelf)
        ShadowLooper.idleMainLooper(31, TimeUnit.SECONDS)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertEquals("SOS from Ravi", shown().single().title)
    }

    @Test fun `with the permission, Call calls straight away`() {
        shadowOf(app).grantPermissions(Manifest.permission.CALL_PHONE)
        show()
        assertEquals(Intent.ACTION_CALL, behind(shown().single().actions[0]).action)
    }

    @Test fun `without a number or a place, just the help card`() {
        show(push.halt.copy(lat = null, lng = null), number = null)
        assertEquals(0, shown().single().actions?.size ?: 0)
    }

    @Test fun `two friends' SOS calls don't get mixed up`() {
        show(number = "111111")
        show(push.halt.copy(id = "e2", uid = "meera", name = "Meera"), "222222")
        assertEquals(setOf("tel:111111", "tel:222222"), shown().map { behind(it.actions[0]).dataString }.toSet())
        assertEquals(setOf("ravi", "meera"), shown().map { intentOf(it.contentIntent).getStringExtra(MainActivity.EXTRA_UID) }.toSet())
    }

    @Test fun `cancelling takes its place, quietly`() {
        show()
        Notifs.showSosCancelled(app, push.halt)
        val n = shown().single()
        assertEquals("Ravi cancelled the SOS", n.title)
        assertEquals("nothing is wrong any more", 0xFF000000.toInt(), n.color)

        Notifs.clearSos(app, push.halt.id)
        assertTrue(shown().isEmpty())
    }

    @Test fun `cancelled before the SOS itself got here - no siren, and no 'got it'`() {
        Notifs.showSosCancelled(app, push.halt)
        assertFalse(Notifs.showSos(app, push.halt, push.phone))
        assertNull(shadowOf(app).nextStartedService)
        assertEquals("Ravi cancelled the SOS", shown().single().title)
    }

    @Test fun `no 'got it' from a phone that can't show it`() {
        shadowOf(nm).setNotificationsEnabled(false)
        assertFalse(Notifs.showSos(app, push.halt, push.phone))
    }
}
