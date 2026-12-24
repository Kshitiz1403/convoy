package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideInvitesTest {
    private val now = 1_765_000_000_000L
    private fun rider(uid: String, riding: Boolean, ts: Long = now) =
        Rider(uid, uid.replaceFirstChar { it.uppercase() }, 18.5, 73.8, 0.0, 80, ts, null, riding)

    // --- who invites ---

    @Test fun `first one out invites the others`() {
        val riders = mapOf("me" to rider("me", riding = false), "ravi" to rider("ravi", riding = false))
        assertTrue(RideInvites.shouldAnnounce(riders, "me", now))
    }

    @Test fun `joining a ride already under way sends no second invite`() {
        val riders = mapOf("me" to rider("me", riding = false), "ravi" to rider("ravi", riding = true))
        assertFalse(RideInvites.shouldAnnounce(riders, "me", now))
    }

    @Test fun `a friend whose phone died mid-ride doesn't count as riding`() {
        val stale = rider("ravi", riding = true, ts = now - Thresholds.STALE_MS - 1)
        assertTrue(RideInvites.shouldAnnounce(mapOf("ravi" to stale), "me", now))
    }

    @Test fun `alone in the group still announces (nobody to bother, harmless)`() {
        assertTrue(RideInvites.shouldAnnounce(emptyMap(), "me", now))
    }

    // --- who sees it ---

    private val invite = Invite(code = "AE7CRX", by = "ravi", name = "Ravi", startedAt = now - 60_000)

    @Test fun `a friend's invite shows`() {
        assertTrue(RideInvites.shouldShow(invite, myId = "me", myGroups = listOf("AE7CRX"), iAmRiding = false, now = now))
        assertTrue("whichever group is open", RideInvites.shouldShow(invite, "me", listOf("K7QX2M", "AE7CRX"), false, now))
    }

    @Test fun `my own start, a group I left, already riding, or a stale invite don't show`() {
        assertFalse("mine", RideInvites.shouldShow(invite.copy(by = "me"), "me", listOf("AE7CRX"), false, now))
        assertFalse("left that group", RideInvites.shouldShow(invite, "me", listOf("K7QX2M"), false, now))
        assertFalse("no group", RideInvites.shouldShow(invite, "me", emptyList(), false, now))
        assertFalse("already riding", RideInvites.shouldShow(invite, "me", listOf("AE7CRX"), true, now))
        assertFalse(
            "arrived hours late",
            RideInvites.shouldShow(invite.copy(startedAt = now - RideInvites.MAX_AGE_MS - 1), "me", listOf("AE7CRX"), false, now),
        )
    }

    // --- the message the Cloud Function sends (functions/index.js) ---

    @Test fun `parses the Cloud Function's message`() {
        val data = mapOf("type" to "ride_started", "code" to "AE7CRX", "by" to "ravi", "name" to "Ravi", "startedAt" to "$now")
        assertEquals(Invite("AE7CRX", "ravi", "Ravi", now), RideInvites.parse(data))
    }

    @Test fun `ignores other or malformed messages`() {
        assertNull(RideInvites.parse(mapOf("type" to "something_else")))
        assertNull(RideInvites.parse(mapOf("type" to "ride_started", "code" to "AE7CRX")))
        assertEquals("A friend", RideInvites.parse(
            mapOf("type" to "ride_started", "code" to "X", "by" to "u", "name" to "", "startedAt" to "1")
        )!!.name)
    }

    @Test fun `topic per group`() = assertEquals("group-AE7CRX", RideInvites.topic("AE7CRX"))
}
