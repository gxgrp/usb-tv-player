package cc.gaoxun.tvplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopTimerTest {
    private val start = 1_700_000_000_000L
    private val deadline = StopTimer.deadline(30, start)

    @Test fun noTimeStop() {
        assertEquals(0L, StopTimer.deadline(0, start))
        assertEquals(Long.MAX_VALUE, StopTimer.left(0L, start + 99 * 3_600_000L))
        assertTrue(StopTimer.mayPlay(visible = true, wantPlay = true, deadline = 0L, now = start + 99 * 3_600_000L))
    }

    @Test fun countsFromTheStart() {
        assertEquals(start + 30 * 60_000L, deadline)
        assertEquals(20 * 60_000L, StopTimer.left(deadline, start + 10 * 60_000L))
    }

    @Test fun deadlinePassedWhileAsleepStopsPlay() {
        // The TV slept through the deadline: the Handler callback hasn't run, but the wall clock says time is up.
        val wake = start + 2 * 3_600_000L
        assertEquals(0L, StopTimer.left(deadline, wake))
        assertFalse(StopTimer.mayPlay(visible = true, wantPlay = true, deadline = deadline, now = wake))
        assertFalse(StopTimer.mayPlay(visible = true, wantPlay = true, deadline = deadline, now = deadline))
    }

    @Test fun beforeTheDeadlinePlaysOnlyWhenWanted() {
        val now = start + 60_000L
        assertTrue(StopTimer.mayPlay(visible = true, wantPlay = true, deadline = deadline, now = now))
        assertFalse(StopTimer.mayPlay(visible = false, wantPlay = true, deadline = deadline, now = now))
        assertFalse(StopTimer.mayPlay(visible = true, wantPlay = false, deadline = deadline, now = now))
    }

    @Test fun stepsThroughTheChoicesAndWraps() {
        assertEquals(1 to 0, StopTimer.step(0 to 0, 1))
        assertEquals(0 to 15, StopTimer.step(10 to 0, 1))
        assertEquals(0 to 0, StopTimer.step(0 to 120, 1))
        assertEquals(0 to 120, StopTimer.step(0 to 0, -1))
        assertEquals(1 to 0, StopTimer.step(7 to 33, 1))
    }
}
