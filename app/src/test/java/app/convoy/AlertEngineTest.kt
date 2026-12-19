package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEngineTest {
    private val start = 1_000_000_000_000L
    private val me = "me"
    /** Heading due north at 50 km/h. */
    private val moving = Fix(lat = 18.50, lng = 73.80, speed = 14f, bearing = 0f, time = start)
    private val parked = moving.copy(speed = 0f)

    private fun halt(
        id: String = "h1",
        uid: String = "ravi",
        reason: Reason = Reason.FUEL,
        ts: Long = start + 1_000,
        cancelled: Boolean = false,
        lat: Double? = 18.49, // ~1.1 km south: behind me
    ) = Halt(id, uid, if (uid == me) "Me" else "Ravi", reason, lat, 73.80, ts, cancelled)

    private fun rider(
        uid: String = "ravi",
        lat: Double = 18.49,
        ts: Long = start,
        stillSince: Long? = null,
        riding: Boolean = true,
    ) = Rider(uid, "Ravi", lat, 73.80, speed = 0.0, battery = 80, ts = ts, stillSince = stillSince, riding = riding)

    // --- halts ---

    @Test fun `halt from a friend alarms once and acknowledges`() {
        val e = AlertEngine(start)
        val actions = e.onHalts(listOf(halt()), me, moving, connected = true)
        assertEquals(AlertAction.Ack("h1"), actions[0])
        val alarm = actions[1] as AlertAction.Alarm
        assertEquals("Halt! Ravi needs fuel. 1.1 kilometers behind you.", alarm.spoken)
        assertEquals(false, alarm.urgent)
        assertEquals(2, actions.size)
        // The same list arriving again (every database update re-sends it) must not re-alert.
        assertTrue(e.onHalts(listOf(halt()), me, moving, connected = true).isEmpty())
    }

    @Test fun `SOS is urgent`() {
        val alarm = AlertEngine(start).onHalts(listOf(halt(reason = Reason.SOS)), me, moving, true)[1] as AlertAction.Alarm
        assertTrue(alarm.urgent)
        assertTrue(alarm.spoken.startsWith("Emergency! Ravi needs help now."))
    }

    @Test fun `old halts from before the ride are ignored, recent ones still alert`() {
        val e = AlertEngine(start)
        val tooOld = halt(id = "old", ts = start - AlertEngine.GRACE_MS - 1)
        val justBefore = halt(id = "recent", ts = start - 60_000)
        val actions = e.onHalts(listOf(tooOld, justBefore), me, moving, true)
        assertEquals(listOf(AlertAction.Ack("recent")), actions.filterIsInstance<AlertAction.Ack>())
    }

    @Test fun `my own halt gives feedback, with a warning when offline`() {
        val online = AlertEngine(start).onHalts(listOf(halt(uid = me)), me, moving, connected = true)
        assertEquals(listOf(AlertAction.Say("Fuel call sent.", vibrate = true)), online)
        val offline = AlertEngine(start).onHalts(listOf(halt(uid = me)), me, moving, connected = false)
        assertTrue((offline.single() as AlertAction.Say).spoken.contains("No signal"))
    }

    @Test fun `a cancelled halt is announced once`() {
        val e = AlertEngine(start)
        e.onHalts(listOf(halt()), me, moving, true)
        val cancelled = listOf(halt(cancelled = true))
        assertEquals(
            listOf(AlertAction.Say("Ravi cancelled the fuel call.", vibrate = true)),
            e.onHalts(cancelled, me, moving, true),
        )
        assertTrue(e.onHalts(cancelled, me, moving, true).isEmpty())
    }

    @Test fun `halts already handled by an earlier ride are not repeated`() {
        val handled = mutableSetOf<String>()
        AlertEngine(start, handled).onHalts(listOf(halt()), me, moving, true)
        assertTrue(AlertEngine(start + 1, handled).onHalts(listOf(halt()), me, moving, true).isEmpty())
    }

    // --- acknowledgements ---

    @Test fun `caller hears each friend who received the halt, once`() {
        val e = AlertEngine(start)
        val mine = listOf(halt(uid = me))
        val riders = mapOf("ravi" to rider())
        val acks = mapOf("h1" to mapOf("ravi" to start + 2_000))
        assertEquals(listOf(AlertAction.Say("Ravi got it.", vibrate = false)), e.onAcks(mine, acks, riders, me))
        assertTrue(e.onAcks(mine, acks, riders, me).isEmpty())
    }

    @Test fun `an SOS that reached someone who isn't riding - their phone got it, not necessarily they`() {
        val mine = listOf(halt(uid = me, reason = Reason.SOS))
        val riders = mapOf("ravi" to rider().copy(riding = false))
        assertEquals(
            listOf(AlertAction.Say("Ravi's phone got it.", vibrate = false)),
            AlertEngine(start).onAcks(mine, mapOf("h1" to mapOf("ravi" to start + 2_000)), riders, me),
        )
    }

    @Test fun `acks of other people's halts are not announced`() {
        val acks = mapOf("h1" to mapOf("meera" to start))
        assertTrue(AlertEngine(start).onAcks(listOf(halt()), acks, emptyMap(), me).isEmpty())
    }

    // --- destination / regroup ---

    @Test fun `new regroup point from a friend chimes once`() {
        val e = AlertEngine(start)
        val p = Place(18.6, 73.8, "Fuel stop", by = "ravi", byName = "Ravi", ts = start + 5_000)
        val action = e.onPlace(PlaceKind.REGROUP, p, me, parked).single() as AlertAction.Chime
        assertTrue(action.spoken, action.spoken.startsWith("New regroup point from Ravi: Fuel stop."))
        assertTrue(e.onPlace(PlaceKind.REGROUP, p, me, parked).isEmpty())
    }

    @Test fun `places set before the ride or by me are silent`() {
        val e = AlertEngine(start)
        val before = Place(18.6, 73.8, "Old", by = "ravi", ts = start - 1)
        val mine = Place(18.6, 73.8, "Mine", by = me, ts = start + 1)
        assertTrue(e.onPlace(PlaceKind.DEST, before, me, parked).isEmpty())
        assertTrue(e.onPlace(PlaceKind.DEST, mine, me, parked).isEmpty())
    }

    // --- stopped riders ---

    @Test fun `friend stopped 3+ minutes while I ride raises one alarm per stop`() {
        val e = AlertEngine(start)
        val now = start + 10_000
        val stopped = mapOf("ravi" to rider(ts = now, stillSince = now - 4 * 60_000))
        val me = moving.copy(time = now)
        val alarm = e.checkRiders(stopped, this.me, me, now).single() as AlertAction.Alarm
        assertEquals("Ravi has been stopped for 4 minutes, 1.1 kilometers behind you.", alarm.spoken)
        assertTrue(e.checkRiders(stopped, this.me, me, now + 5_000).isEmpty())
        // They move off and stop again later: that's a new stop.
        val again = mapOf("ravi" to rider(ts = now + 600_000, stillSince = now + 300_000))
        assertEquals(1, e.checkRiders(again, this.me, me.copy(time = now + 600_000), now + 600_000).size)
    }

    @Test fun `no stopped alarm when I'm stopped too (group halt)`() {
        val now = start + 10_000
        val stopped = mapOf("ravi" to rider(ts = now, stillSince = now - 10 * 60_000))
        assertTrue(AlertEngine(start).checkRiders(stopped, me, parked.copy(time = now), now).isEmpty())
    }

    @Test fun `riders with stale positions or not riding are ignored`() {
        val now = start + 10 * 60_000
        val stale = mapOf("ravi" to rider(ts = now - Thresholds.STALE_MS - 1, stillSince = start))
        val notRiding = mapOf("ravi" to rider(ts = now, stillSince = start, riding = false))
        val e = AlertEngine(start)
        assertTrue(e.checkRiders(stale, me, moving.copy(time = now), now).isEmpty())
        assertTrue(e.checkRiders(notRiding, me, moving.copy(time = now), now).isEmpty())
    }

    // --- gaps ---

    @Test fun `gap alert only after being close, then re-arms`() {
        val e = AlertEngine(start)
        val far = mapOf("ravi" to rider(lat = 18.47)) // ~3.3 km
        val near = mapOf("ravi" to rider(lat = 18.497)) // ~330 m
        // Never been close (e.g. still riding to the meeting point): silent.
        assertTrue(e.checkRiders(far, me, parked, start).isEmpty())
        assertTrue(e.checkRiders(near, me, parked, start).isEmpty())
        val chime = e.checkRiders(far, me, moving, start).single() as AlertAction.Chime
        assertEquals("Ravi is 3.3 kilometers behind you.", chime.spoken)
        assertTrue(e.checkRiders(far, me, moving, start).isEmpty())
        e.checkRiders(near, me, moving, start)
        assertEquals(1, e.checkRiders(far, me, moving, start).size)
    }

    // --- road calls ---

    private fun call(
        id: String = "c1",
        uid: String = "ravi",
        kind: RoadCall = RoadCall.POLICE,
        sentAt: Long = start + 10_000,
        lat: Double? = 18.51, // ~1.1 km north: ahead of me
    ) = Call(id, uid, if (uid == me) "Me" else "Ravi", kind, lat, 73.80, ts = sentAt + 300, sentAt = sentAt)

    @Test fun `a friend's road call chimes once, with where it was sent from`() {
        val e = AlertEngine(start)
        val actions = e.onCalls(listOf(call()), me, moving, connected = true, now = start + 12_000)
        val chime = actions.single() as AlertAction.Chime
        assertEquals("Ravi: police. 1.1 kilometers ahead of you.", chime.spoken)
        assertEquals("Ravi: Police", chime.title)
        assertTrue(e.onCalls(listOf(call()), me, moving, connected = true, now = start + 15_000).isEmpty())
    }

    @Test fun `each kind of road call says what it means`() {
        assertEquals("Asha: slow down.", RoadCall.SLOW.spoken("Asha"))
        assertEquals("Asha: wait for me.", RoadCall.WAIT.spoken("Asha"))
        assertEquals("Asha: bad road.", RoadCall.ROAD.spoken("Asha"))
    }

    @Test fun `my own road call is confirmed, with a warning when offline`() {
        val e = AlertEngine(start)
        val sent = e.onCalls(listOf(call(uid = me, kind = RoadCall.SLOW)), me, moving, connected = true, now = start + 11_000)
        assertEquals(listOf(AlertAction.Say("Slow down sent.", vibrate = true)), sent)
        val offline = e.onCalls(listOf(call(id = "c2", uid = me)), me, moving, connected = false, now = start + 11_000)
        assertTrue((offline.single() as AlertAction.Say).spoken.contains("No signal"))
    }

    @Test fun `a road call that arrives late, or from before the ride, is not announced`() {
        val e = AlertEngine(start)
        val late = call(sentAt = start + 10_000)
        assertTrue(e.onCalls(listOf(late), me, moving, connected = true, now = start + 10_000 + Thresholds.CALL_FRESH_MS + 1).isEmpty())
        val before = call(id = "c2", sentAt = start - 5_000)
        assertTrue(e.onCalls(listOf(before), me, moving, connected = true, now = start + 1_000).isEmpty())
    }

    // --- crash SOS ---

    @Test fun `a crash SOS says the rider may have crashed, urgently`() {
        val e = AlertEngine(start)
        val crash = halt(reason = Reason.SOS).copy(crash = true)
        val alarm = e.onHalts(listOf(crash), me, moving, connected = true)[1] as AlertAction.Alarm
        assertEquals("Emergency! Ravi may have crashed. 1.1 kilometers behind you.", alarm.spoken)
        assertTrue(alarm.urgent)
        assertEquals("Ravi may have crashed", alarm.title)
    }

    // --- what the notification says ---

    @Test fun `a halt's notification has the words on the screen, and is the red one`() {
        for (reason in Reason.entries) {
            val h = halt(reason = reason)
            val alarm = AlertEngine(start).onHalts(listOf(h), me, moving, connected = true)[1] as AlertAction.Alarm
            assertEquals(h.headline(), alarm.title)
            assertTrue(alarm.halt)
        }
    }

    @Test fun `a long address is neither read aloud nor written out`() {
        val p = Place(18.75, 73.41, "Karla Caves, Ekvira Devi Road, Karla, Lonavala, Maharashtra, India", by = "ravi", byName = "Ravi", ts = start + 1_000)
        val chime = AlertEngine(start).onPlace(PlaceKind.DEST, p, me, moving).single() as AlertAction.Chime
        assertEquals("New destination: Karla Caves", chime.title)
        assertTrue(chime.spoken, chime.spoken.startsWith("New destination from Ravi: Karla Caves. "))
    }
}
