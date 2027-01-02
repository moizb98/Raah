package app.raah.home

import android.content.Context
import android.os.SystemClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/** The storage or the unit's system does not answer, as in the car on 2 January 2027. The screen must go on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SlowUnitTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val answer = CountDownLatch(1)

    @Before fun real() { Back.inline = false; Back.disk.settle(5000); Back.ask.settle(5000); Volume.forget() }
    @After fun again() { answer.countDown(); Back.disk.settle(5000); Back.ask.settle(5000) }

    private fun quick(what: String, ms: Long, job: () -> Unit) {
        val t = System.nanoTime(); job(); val took = (System.nanoTime() - t) / 1_000_000
        assertTrue("$what held up the screen for $took ms", took < ms)
    }

    @Test fun `a storage that does not answer holds nothing up`() {
        Back.disk.run { answer.await() }
        quick("saving", 300) {
            repeat(50) { Store.put(c, "plate" to "ABC $it", "slogan" to null); Journal.add(c, "line $it") }
            History.add(c, Trip(1000.0, 60.0, 0.0, 1, 2)); Moods.save(c, "Song", "Singer", Mood.CALM, true)
        }
        assertEquals("the new value counts at once", "ABC 49", Store.get(c, "plate"))
        assertEquals(1000.0, History.last(c)!!.trip.metres, 0.1)
        assertNull("nothing is on the storage yet", raw("plate"))
        answer.countDown(); assertTrue(Back.disk.settle(5000))
        assertEquals("ABC 49", raw("plate")); assertEquals(40, Journal.read(c).size)
    }

    private fun raw(key: String) = c.getSharedPreferences("raah", Context.MODE_PRIVATE).getString(key, null)

    @Test fun `a system that does not answer holds nothing up`() {
        Back.ask.run { answer.await() }
        Volume.forget()
        quick("the first look", 900) { Music.song(c); Volume.now(c); Volume.most(c) }
        quick("everything after it", 300) { repeat(100) { Music.song(c); Volume.now(c); Volume.set(c, it % 15); Music.next(c); Drive.hasGps(c) } }
        assertTrue("the last wish waits", Volume.busy)
        answer.countDown(); assertTrue(Back.ask.settle(5000))
        assertEquals("only the last of the hundred wishes is sent", 99 % 15, c.getSystemService(android.media.AudioManager::class.java).getStreamVolume(android.media.AudioManager.STREAM_MUSIC))
    }
}
