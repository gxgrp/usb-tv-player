package cc.gaoxun.tvplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File

class QueueTest {
    private val files = (1..50).map { File("/usb/show/$it.mp4") }

    @Test fun inOrderIsUnchanged() = assertSame(files, Queue.order(files, shuffle = false, seed = 7))

    @Test fun sameSeedGivesTheSameShuffle() {
        val first = Queue.order(files, shuffle = true, seed = 42)
        assertEquals(first, Queue.order(files, shuffle = true, seed = 42))
        assertEquals(files.toSet(), first.toSet())
    }

    @Test fun recreatedShufflePicksUpAtTheSameFile() {
        val before = Queue.order(files, shuffle = true, seed = 99)
        val playing = before[17]
        val after = Queue.order(files, shuffle = true, seed = 99)
        assertEquals(playing, after[Queue.restoreIndex(after, playing.path, 17)])
    }

    @Test fun shuffleTurnedOnKeepsThePlayingFileFirst() {
        val playing = files[20]
        val order = Queue.order(files, shuffle = true, seed = 5, first = playing)
        assertEquals(playing, order[0])
        assertEquals(files.toSet(), order.toSet())
        assertEquals(order, Queue.order(files, shuffle = true, seed = 5, first = File(playing.path)))
        assertSame(files, Queue.order(files, shuffle = false, seed = 5, first = playing))
    }

    @Test fun findsTheFileWhereverItMoved() {
        val fewer = files.drop(5)
        assertEquals(15, Queue.restoreIndex(fewer, "/usb/show/21.mp4", 20))
    }

    @Test fun missingFileFallsBackToItsPlace() {
        assertEquals(3, Queue.restoreIndex(files, "/usb/show/deleted.mp4", 3))
        assertEquals(49, Queue.restoreIndex(files, "/usb/show/deleted.mp4", 80))
        assertEquals(0, Queue.restoreIndex(emptyList(), "/usb/show/1.mp4", 4))
    }
}
