package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InitialCameraTest {
    private val friend = MapPoint("ravi", 18.53, 73.79, "Ravi", "#E53935")
    private val me = MapPoint("asha", 18.50, 73.80, "You", "#1E88E5", isMe = true)

    @Test fun `centres on a friend, then moves to me once my fix arrives, then stays put`() {
        val camera = InitialCamera()
        assertNull("nothing known yet", camera.next(emptyList()))
        assertEquals(friend, camera.next(listOf(friend)))
        assertNull("don't chase friends around", camera.next(listOf(friend.copy(lat = 18.54))))
        assertEquals(me, camera.next(listOf(friend, me)))
        assertNull("only once on me, so panning isn't undone", camera.next(listOf(friend, me.copy(lat = 18.51))))
    }

    @Test fun `centres straight on me when my fix is first`() {
        val camera = InitialCamera()
        assertEquals(me, camera.next(listOf(me, friend)))
        assertNull(camera.next(listOf(me, friend)))
    }
}
