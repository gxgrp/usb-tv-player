package cc.gaoxun.tvplayer

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteKeysTest {
    @Test fun togglesAndTrackChangesActOncePerPress() {
        for (key in listOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS
        )) {
            assertTrue("video $key", RemoteKeys.actsOnce(key, music = false))
            assertTrue("music $key", RemoteKeys.actsOnce(key, music = true))
        }
    }

    @Test fun seekingRepeats() {
        for (key in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) {
            assertFalse("$key", RemoteKeys.actsOnce(key, music = false))
        }
    }

    @Test fun musicLeftRightChangeSongOncePerPress() {
        assertTrue(RemoteKeys.actsOnce(KeyEvent.KEYCODE_DPAD_LEFT, music = true))
        assertTrue(RemoteKeys.actsOnce(KeyEvent.KEYCODE_DPAD_RIGHT, music = true))
    }

    @Test fun otherKeysAreLeftAlone() {
        assertFalse(RemoteKeys.actsOnce(KeyEvent.KEYCODE_VOLUME_UP, music = false))
        assertFalse(RemoteKeys.actsOnce(KeyEvent.KEYCODE_BACK, music = true))
    }
}
