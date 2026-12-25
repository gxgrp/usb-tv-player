package cc.gaoxun.tvplayer

import cc.gaoxun.tvplayer.Recovery.Kind
import cc.gaoxun.tvplayer.Recovery.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTest {
    private val r = Recovery()
    private fun fail(at: Long, kind: Kind, path: String = "a") = r.next(path, at, 308_000, kind)

    @Test fun decoderFailureGoesToSoftwareThenJumps() {
        assertEquals(Step.Retry, fail(119_000, Kind.DECODE))
        assertTrue(r.software)
        assertEquals(Step.JumpTo(124_000), fail(119_000, Kind.DECODE))
    }

    @Test fun badSpotNeverLoops() {
        assertEquals(Step.Retry, fail(119_000, Kind.READ))
        // Each try plays up to the same spot again.
        assertEquals(Step.JumpTo(124_000), fail(119_500, Kind.READ).let { Step.JumpTo((it as Step.JumpTo).positionMs - 500) })
        var steps = 0
        while (fail(119_500, Kind.READ) != Step.GiveUp) assertTrue(++steps < 10)
        assertEquals(3, steps)
    }

    @Test fun laterTroubleStartsAfresh() {
        fail(50_000, Kind.READ)
        assertEquals(Step.JumpTo(55_000), fail(50_000, Kind.READ))
        assertEquals(Step.Retry, fail(200_000, Kind.READ))
    }

    @Test fun givesUpNearTheEndAndOnOtherErrors() {
        assertEquals(Step.GiveUp, fail(1_000, Kind.OTHER))
        assertEquals(Step.Retry, fail(305_000, Kind.READ))
        assertEquals(Step.GiveUp, fail(305_000, Kind.READ))
    }

    @Test fun unreadableFileIsRetriedOnce() {
        // Its length never got known.
        assertEquals(Step.Retry, r.next("a", 0, Long.MIN_VALUE + 1, Kind.READ))
        assertEquals(Step.GiveUp, r.next("a", 0, Long.MIN_VALUE + 1, Kind.READ))
    }

    @Test fun undecodableFileIsTriedInSoftwareOnly() {
        assertEquals(Step.Retry, fail(0, Kind.DECODER_INIT))
        assertEquals(Step.GiveUp, fail(0, Kind.DECODER_INIT))
    }

    @Test fun nextFileLeavesSoftware() {
        fail(119_000, Kind.DECODE)
        assertFalse(r.moved("a"))
        assertTrue(r.moved("b"))
        assertFalse(r.software)
        assertFalse(r.moved("c"))
    }
}
