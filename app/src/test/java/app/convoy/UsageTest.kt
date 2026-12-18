package app.convoy

import android.app.Application
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

private const val MIN = 60_000L

/** Counting what each rider uses: kept until the server has it, and never in the way of a ride. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class) // for real JSON
@Config(application = Application::class, sdk = [36])
class UsageTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, "usage.json") }
    private var today = "2026-12-18"
    private var me: UsageBy? = UsageBy("asha1", "Asha", "0.27.0")
    private val free = MutableStateFlow(false)

    /** What the server has, and how it behaves. */
    private val server = object : UsageServer {
        val has = mutableMapOf<String, Map<String, Long>>()
        val times = mutableListOf<Long>()
        var clock: () -> Long = { 0 }
        var answer: suspend (day: String) -> Unit = {}
        override suspend fun save(day: String, by: UsageBy, counts: Map<String, Long>) {
            times += clock()
            answer(day)
            has["$day/${by.uid}"] = counts
        }
    }

    private fun TestScope.tracker(): UsageTracker {
        server.clock = { testScheduler.currentTime }
        return UsageTracker(file, server, { me }, StandardTestDispatcher(testScheduler)) { today }
    }

    // --- the book ---

    @Test fun `adds up by day`() {
        val book = UsageBook()
        book.add("2026-12-17", Use.HALT, 1)
        book.add("2026-12-18", Use.GOOGLE_TIME, 3)
        book.add("2026-12-18", Use.GOOGLE_TIME, 2)
        assertEquals(mapOf("2026-12-17" to mapOf("halts" to 1L), "2026-12-18" to mapOf("gTime" to 5L)), book.waiting())
        assertEquals("and after a restart", book.waiting(), UsageBook(book.toJson()).waiting())
    }

    @Test fun `what the server has doesn't go again, unless there's more`() {
        val book = UsageBook()
        book.add(today, Use.HALT, 1)
        book.sent(today, mapOf("halts" to 1L))
        assertTrue(book.waiting().isEmpty())
        assertTrue("nor after a restart", UsageBook(book.toJson()).waiting().isEmpty())
        book.add(today, Use.HALT, 1)
        assertEquals("the day's total, not just what's new", mapOf(today to mapOf("halts" to 2L)), book.waiting())
    }

    @Test fun `counted while sending - the day goes again`() {
        val book = UsageBook()
        book.add(today, Use.HALT, 1)
        val sending = book.waiting().getValue(today)
        book.add(today, Use.HALT, 1)
        book.sent(today, sending)
        assertEquals(mapOf(today to mapOf("halts" to 2L)), book.waiting())
    }

    @Test fun `old days go once they're sent, and never before`() {
        val book = UsageBook()
        val days = (1..9).map { "2026-12-0$it" }
        days.forEach { book.add(it, Use.OPENED, 1) }
        book.sent(days[0], mapOf("opens" to 1L))
        assertEquals(days.drop(1), book.waiting().keys.toList())
        assertFalse(days[0] in book.toJson())
        assertTrue(days[1] in book.toJson())
    }

    @Test fun `a year without the server is kept, and no more`() {
        val book = UsageBook()
        val first = java.time.LocalDate.of(2026, 1, 1)
        for (i in 0L until 400) book.add(first.plusDays(i).toString(), Use.OPENED, 1)
        assertEquals(UsageBook.MAX_DAYS, book.waiting().size)
        assertEquals("the newest", first.plusDays(399).toString(), book.waiting().keys.last())
    }

    @Test fun `a file that can't be read is started again`() {
        for (bad in listOf("", "{", "[]", """{"2026-12-18":7}""")) {
            val book = UsageBook(bad)
            book.add(today, Use.HALT, 1)
            assertEquals(bad, mapOf(today to mapOf("halts" to 1L)), book.waiting())
        }
    }

    // --- sending ---

    @Test fun `sent a little after opening Convoy, and again when there's more`() = runTest {
        val t = tracker()
        t.sendWhen(free)
        t.count(Use.OPENED, 1)
        free.value = true
        advanceTimeBy(UsageTracker.SETTLE_MS)
        assertTrue("not while it opens", server.has.isEmpty())
        runCurrent()
        assertEquals(mapOf("opens" to 1L), server.has["$today/asha1"])
        advanceTimeBy(60 * MIN)
        assertEquals("nothing new, nothing sent", 1, server.times.size)
        t.count(Use.GOOGLE_SEARCH, 4)
        advanceTimeBy(UsageTracker.AGAIN_MS + 1)
        assertEquals(mapOf("opens" to 1L, "gSearch" to 4L), server.has["$today/asha1"])
        t.stop()
    }

    @Test fun `nothing is sent during a ride, and a send under way stops when one starts`() = runTest {
        val t = tracker()
        t.sendWhen(free)
        t.count(Use.HALT, 1)
        advanceTimeBy(180 * MIN)
        assertTrue(server.times.isEmpty())

        var stopped = false
        server.answer = { try { awaitCancellation() } finally { stopped = true } }
        free.value = true
        advanceTimeBy(UsageTracker.SETTLE_MS + 1)
        assertEquals(1, server.times.size)
        assertFalse(stopped)
        free.value = false // Start ride
        runCurrent()
        assertTrue(stopped)
        advanceTimeBy(180 * MIN)
        assertEquals(1, server.times.size)

        server.answer = {}
        t.count(Use.RIDE_KM, 120)
        free.value = true // the ride is over
        advanceTimeBy(UsageTracker.SETTLE_MS + 1)
        assertEquals(mapOf("halts" to 1L, "rideKm" to 120L), server.has["$today/asha1"])
        t.stop()
    }

    @Test fun `refused or no answer - tried again, further and further apart, until it's there`() = runTest {
        val t = tracker()
        t.sendWhen(free)
        t.count(Use.HALT, 1)
        server.answer = { throw IOException("refused") }
        free.value = true
        advanceTimeBy(13 * MIN)
        val (first, second, third, fourth) = server.times
        assertEquals(listOf(30_000L, 2 * MIN, 10 * MIN), listOf(second - first, third - second, fourth - third))

        server.answer = { awaitCancellation() } // no signal
        advanceTimeBy(11 * MIN)
        assertTrue(server.has.isEmpty())
        server.answer = {}
        advanceTimeBy(11 * MIN)
        assertEquals(mapOf("halts" to 1L), server.has["$today/asha1"])
        t.stop()
    }

    @Test fun `not sent before Convoy was closed - it goes the next time`() = runTest {
        val before = tracker()
        before.count(Use.HALT, 2)
        runCurrent()
        before.stop()
        today = "2026-12-19"

        val t = tracker()
        t.sendWhen(free)
        t.count(Use.OPENED, 1)
        free.value = true
        advanceTimeBy(UsageTracker.SETTLE_MS + 1)
        assertEquals(mapOf("2026-12-18/asha1" to mapOf("halts" to 2L), "2026-12-19/asha1" to mapOf("opens" to 1L)), server.has)
        t.stop()
    }

    @Test fun `one refused day doesn't hold up the others`() = runTest {
        val t = tracker()
        t.count(Use.HALT, 1)
        runCurrent()
        today = "2026-12-19"
        t.count(Use.HALT, 1)
        t.sendWhen(free)
        server.answer = { day -> if (day == "2026-12-18") throw IOException("refused") }
        free.value = true
        advanceTimeBy(UsageTracker.SETTLE_MS + 1)
        assertEquals(setOf("2026-12-19/asha1"), server.has.keys)
        t.stop()
    }

    @Test fun `two people with the same name are two people`() = runTest {
        for (uid in listOf("asha1", "asha2")) {
            file.delete()
            me = UsageBy(uid, "Asha", "0.27.0")
            free.value = false
            val t = tracker()
            t.sendWhen(free)
            t.count(Use.OPENED, 1)
            free.value = true
            advanceTimeBy(UsageTracker.SETTLE_MS + 1)
            t.stop()
        }
        assertEquals(setOf("$today/asha1", "$today/asha2"), server.has.keys)
    }

    @Test fun `opens are counted each time Convoy comes to the front`() = runTest {
        val t = tracker()
        val open = MutableStateFlow(false)
        t.countOpens(open)
        for (now in listOf(true, false, true)) {
            open.value = now
            runCurrent()
        }
        assertEquals(mapOf(today to mapOf("opens" to 2L)), UsageBook(file.readText()).waiting())
        t.stop()
    }

    // --- in nobody's way ---

    @Test fun `counting returns at once, and can't fail the caller`() = runTest {
        val broken = UsageTracker(File(tmp.newFile("a file, not a folder"), "usage.json"), server, { me }, StandardTestDispatcher(testScheduler)) { error("no date") }
        broken.count(Use.SOS, 1)
        runCurrent()
        broken.stop()

        val t = tracker()
        t.count(Use.SOS, 1)
        assertFalse("not written yet: the caller didn't wait for that", file.exists())
        runCurrent()
        assertTrue(file.exists())
        t.stop()
        Usage.count(Use.SOS) // before it's set up, or without Firebase
    }

    @Test fun `kilometres and minutes are rounded`() {
        assertEquals(listOf(0, 2, 62, 0), listOf(0.4, 1.9, 61.5, Double.NaN).map(Usage::whole))
    }

    @Test fun `no two counts share a key`() {
        assertEquals(Use.entries.size, Use.entries.map { it.key }.toSet().size)
        assertTrue(Use.entries.all { it.key.matches(Regex("[a-zA-Z]{1,30}")) }) // what the database accepts
    }
}
