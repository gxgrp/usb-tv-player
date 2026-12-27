package cc.gaoxun.tvplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText("x") }

    @Test fun allVideosLooksInsideFolders() {
        file("a.mp4")
        file("s1/b.mkv")
        file("s1/deep/c.avi")
        file("s1/song.mp3")
        assertEquals(setOf("a.mp4", "b.mkv", "c.avi"), Media.allVideos(tmp.root, tmp.root).map { it.name }.toSet())
        assertEquals(2, Media.allVideos(tmp.root, tmp.root, limit = 2).size)
    }

    @Test fun labelFromNamesVideosInAndBelowAFolder() {
        val f = File("/usb/a/b/c.mp4")
        assertEquals("c", Media.labelFrom(File("/usb/a/b"), f))
        assertEquals("b › c", Media.labelFrom(File("/usb/a"), f))
        assertEquals("b › c", Media.labelFrom(File("/usb"), f))
        assertEquals(null, Media.labelFrom(File("/usb/a/b2"), f))
        assertEquals(null, Media.labelFrom(File("/usb/a/b/c"), File("/usb/a/b/c2/d.mp4")))
    }

    @Test fun allVideosStopsOnceInterrupted() {
        file("s1/b.mkv")
        Thread.currentThread().interrupt()
        try {
            assertThrows(InterruptedException::class.java) { Media.allVideos(tmp.root, tmp.root) }
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun nextVideoFolderStopsOnceInterrupted() {
        file("Season 1/a.mp4")
        file("Season 2/b.mp4")
        assertEquals("Season 2", Media.nextVideoFolder(tmp.root, File(tmp.root, "Season 1"))?.first?.name)
        Thread.currentThread().interrupt()
        try {
            assertThrows(InterruptedException::class.java) { Media.nextVideoFolder(tmp.root, File(tmp.root, "Season 1")) }
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun systemFoldersAreSkipped() {
        for (d in listOf("LOST.DIR", "lost+found", "Android", "System Volume Information", "\$RECYCLE.BIN", "FOUND.000", "Show")) file("$d/x.mp4")
        file("Show/Android/y.mp4")
        assertEquals(listOf("Show"), Media.list(tmp.root, tmp.root)!!.folders.map { it.name })
        assertEquals(listOf("x.mp4", "y.mp4"), Media.allVideos(tmp.root, tmp.root).map { it.name })
        // Android, found.000 and lost.dir sort before it.
        assertEquals("Show", Media.nextVideoFolder(tmp.root, File(tmp.root, "A"))?.first?.name)
    }

    @Test fun oneMissingFileIsNotARemovedDrive() {
        val kept = file("show/1.mp4")
        file("show/2.mp4")
        assertFalse(Media.unavailable(kept))
        assertFalse(Media.unavailable(File(tmp.root, "show/gone.mp4")))
    }

    @Test fun removedDriveIsUnavailable() {
        // The folder went with the drive.
        assertTrue(Media.unavailable(File(tmp.root, "drive/show/1.mp4")))
        // The mount point stayed behind, empty.
        val mount = tmp.newFolder("mnt")
        assertTrue(Media.unavailable(File(mount, "1.mp4")))
    }
}
