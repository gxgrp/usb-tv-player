package cc.gaoxun.tvplayer

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File
import java.util.Date

/** Plays a folder's videos (in order, going on to the next folder; or shuffled, optionally with its subfolders; screen on or off) or its music (in order or shuffled, looping, black screen). */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    companion object {
        const val EXTRA_DIR = "dir"
        const val EXTRA_ROOT = "root"
        const val EXTRA_MODE = "mode"
        const val EXTRA_START = "start"
        const val EXTRA_SHUFFLE = "shuffle"
        const val EXTRA_ALL = "all"
        const val EXTRA_STOP_AFTER = "stopAfter"
        const val EXTRA_STOP_MINUTES = "stopMinutes"
        const val EXTRA_SCREEN_OFF = "screenOff"
        const val MODE_VIDEO = "video"
        const val MODE_MUSIC = "music"
        private const val SEEK_MS = 10_000L
        private const val OVERLAY_MS = 4_000L
        private const val SAVE_MS = 15_000L
        private const val RESTART_MS = 5_000L
        private const val UP_NEXT_MS = 10_000L
        private const val FADE_IN_MS = 160L
        private const val FADE_OUT_MS = 220L
    }

    /** Videos of the folder that in-order play goes on to, from [start]. */
    private class UpNext(val dir: File, val videos: List<File>, val start: Int)

    private lateinit var player: ExoPlayer
    private lateinit var video: PlayerView
    private lateinit var pauseBadge: View
    private lateinit var overlay: View
    private lateinit var name: TextView
    private lateinit var badgeScreenOff: TextView
    private lateinit var badgePaused: TextView
    private lateinit var info: TextView
    private lateinit var timeView: TextView
    private lateinit var hints: TextView
    private lateinit var progress: ProgressBar
    private var music = false
    /** Videos play with a black screen, sound only, as music does. */
    private var screenOff = false
    private var files: List<File> = emptyList()
    private var failuresInARow = 0
    private var stopAfter = 0
    private var finished = 0
    private var stopMinutes = 0
    /** Clock time the time stop ends play, as shown in the overlay. */
    private var stopAt = ""

    private val timeUp = Runnable {
        Toast.makeText(this, getString(R.string.stopped_after_min, stopMinutes), Toast.LENGTH_LONG).show()
        finish()
    }
    private var hideAt = 0L
    private var overlayShown = false
    private val main = Handler(Looper.getMainLooper())
    private lateinit var resume: Resume
    private var dir = File("")
    private var root = File("")
    /** Videos in name order of one folder: "Continue" follows them, and the next folder follows the last one. */
    private var ordered = false
    private var shuffled = false
    /** The next folder, offered with a countdown once the last video has ended. */
    private var upNext: UpNext? = null
    private var upNextAt = 0L
    private val goNext = Runnable { upNext?.let(::switchTo) }
    private var lookingForNext = false
    private var visible = false
    private var current = 0
    /** Set when the count stop ends play, so the next video's saved place isn't overwritten with 0. */
    private var keepPlace = false

    private val saver = object : Runnable {
        override fun run() {
            remember()
            main.postDelayed(this, SAVE_MS)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!overlayShown) return
            if (!player.isPlaying && player.playbackState != Player.STATE_BUFFERING) hideAt = Long.MAX_VALUE
            if (System.currentTimeMillis() >= hideAt) {
                hideOverlay()
                return
            }
            updateOverlay()
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        pauseBadge = findViewById(R.id.pause_badge)
        overlay = findViewById(R.id.overlay)
        name = findViewById(R.id.name)
        badgeScreenOff = findViewById(R.id.badge_screen_off)
        badgePaused = findViewById(R.id.badge_paused)
        info = findViewById(R.id.info)
        timeView = findViewById(R.id.time)
        hints = findViewById(R.id.hints)
        progress = findViewById(R.id.progress)
        hideSystemBars()

        resume = Resume(this)
        dir = File(intent.getStringExtra(EXTRA_DIR) ?: "")
        root = File(intent.getStringExtra(EXTRA_ROOT) ?: "")
        music = intent.getStringExtra(EXTRA_MODE) == MODE_MUSIC
        val all = !music && intent.getBooleanExtra(EXTRA_ALL, false)
        shuffled = intent.getBooleanExtra(EXTRA_SHUFFLE, false)
        ordered = !music && !all && !shuffled
        stopAfter = if (music) 0 else intent.getIntExtra(EXTRA_STOP_AFTER, 0)
        stopMinutes = if (music) 0 else intent.getIntExtra(EXTRA_STOP_MINUTES, 0)
        screenOff = !music && intent.getBooleanExtra(EXTRA_SCREEN_OFF, false)
        if (stopMinutes > 0) {
            // Counted from the start, paused or not, like a bedtime timer.
            val ms = stopMinutes * 60_000L
            main.postDelayed(timeUp, ms)
            stopAt = DateFormat.getTimeFormat(this).format(Date(System.currentTimeMillis() + ms))
        }
        Thread {
            val found = when {
                all -> Media.allVideos(dir)
                music -> Media.list(dir)?.songs
                else -> Media.list(dir)?.videos
            }.orEmpty()
            main.post { if (!isFinishing && !isDestroyed) begin(found) }
        }.start()
    }

    private fun begin(found: List<File>) {
        files = found
        if (files.isEmpty()) {
            Toast.makeText(this, R.string.nothing_to_play, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        var start = intent.getIntExtra(EXTRA_START, 0).coerceIn(0, files.size - 1)
        if (shuffled) {
            files = files.shuffled()
            start = 0
        }

        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(if (music) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(attributes, true)
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .build()

        video = findViewById(R.id.video)
        if (!music) video.player = player
        showScreen()

        player.setMediaItems(items(files), start, if (music) 0L else resume.position(files[start]))
        current = start
        if (ordered) resume.setNext(dir, files[start].name)
        if (music && !shuffled) resume.setSong(dir, files[start].name)
        player.repeatMode = if (music) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) failuresInARow = 0
                if (state == Player.STATE_ENDED && !music) ended()
            }

            // Music and screen-off videos keep the screen black: the overlay shows only when a key is pressed.
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (!music) moveTo(player.currentMediaItemIndex, finishedLast = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                else if (!shuffled) files.getOrNull(player.currentMediaItemIndex)?.let { resume.setSong(dir, it.name) }
                // Only videos played to the end count toward the stop; skipped ones don't.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && stopAfter > 0 && ++finished >= stopAfter) {
                    player.pause()
                    keepPlace = true
                    stoppedAfterCount()
                    return
                }
                refreshOverlay()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = refreshOverlay()

            override fun onPlayerError(error: PlaybackException) {
                val bad = files.getOrNull(player.currentMediaItemIndex)?.name ?: ""
                failuresInARow++
                if (failuresInARow >= files.size) {
                    Toast.makeText(this@PlayerActivity, R.string.cant_play_any, Toast.LENGTH_LONG).show()
                    finish()
                    return
                }
                Toast.makeText(this@PlayerActivity, getString(R.string.cant_play, bad), Toast.LENGTH_SHORT).show()
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                } else {
                    finish()
                }
            }
        })
        player.prepare()
        player.play()
        showOverlay()
    }

    private fun items(files: List<File>) = files.map { f ->
        MediaItem.Builder()
            .setUri(Uri.fromFile(f))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(f.nameWithoutExtension).build())
            .build()
    }

    /** Black for music and screen-off videos, whose pictures then aren't decoded at all. */
    private fun showScreen() {
        val dark = music || screenOff
        video.visibility = if (dark) View.GONE else View.VISIBLE
        if (dark) pauseBadge.visibility = View.GONE
        // Dims the panel where the TV allows it; elsewhere the screen is just black.
        window.attributes = window.attributes.apply {
            screenBrightness = if (dark) 0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (!music) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, screenOff)
            .build()
    }

    /** Menu while a video plays: the picture off or back on, kept for the next time as the folder's Screen button. */
    private fun toggleScreen() {
        screenOff = !screenOff
        getSharedPreferences("state", MODE_PRIVATE).edit().putBoolean("screenOff", screenOff).apply()
        showScreen()
    }

    private fun stoppedAfterCount() {
        Toast.makeText(this, resources.getQuantityString(R.plurals.stopped_after, finished, finished), Toast.LENGTH_LONG).show()
        finish()
    }

    /** The last video played to the end: in order, the next folder follows; otherwise back to the folder. */
    private fun ended() {
        files.getOrNull(current)?.let(resume::clear)
        if (!ordered) {
            finish()
            return
        }
        resume.setNext(dir, null)
        if (stopAfter > 0 && ++finished >= stopAfter) {
            stoppedAfterCount()
            return
        }
        findNextFolder { next ->
            if (next == null || !visible) {
                finish()
                return@findNextFolder
            }
            upNext = next
            upNextAt = System.currentTimeMillis() + UP_NEXT_MS
            main.postDelayed(goNext, UP_NEXT_MS)
            showOverlay()
        }
    }

    /** Looks off the main thread, since a folder on a slow drive can take a moment to list. */
    private fun findNextFolder(then: (UpNext?) -> Unit) {
        if (lookingForNext) return
        lookingForNext = true
        val from = dir
        Thread {
            val found = Media.nextVideoFolder(root, from)?.let { (d, videos) ->
                // Where that folder's in-order play stopped, if it was started before.
                val at = resume.next(d)?.let { name -> videos.indexOfFirst { it.name == name } } ?: -1
                UpNext(d, videos, at.coerceAtLeast(0))
            }
            main.post {
                lookingForNext = false
                if (!isFinishing && !isDestroyed) then(found)
            }
        }.start()
    }

    private fun switchTo(next: UpNext) {
        main.removeCallbacks(goNext)
        upNext = null
        dir = next.dir
        files = next.videos
        current = next.start
        failuresInARow = 0
        keepPlace = false
        resume.setNext(dir, files[current].name)
        // The folder list opens on this folder when playing ends.
        setResult(RESULT_OK, Intent().putExtra(EXTRA_DIR, dir.path))
        player.setMediaItems(items(files), current, resume.position(files[current]))
        player.prepare()
        player.play()
        showOverlay()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        if (::player.isInitialized) player.play()
        if (!music) main.postDelayed(saver, SAVE_MS)
    }

    override fun onStop() {
        visible = false
        main.removeCallbacks(saver)
        // Left during the countdown: don't start the next folder unseen.
        if (upNext != null) finish()
        if (::player.isInitialized) {
            player.pause()
            remember()
        }
        super.onStop()
    }

    /** Saves where the current video is, so it starts there next time. */
    private fun remember() {
        if (music || keepPlace || !::player.isInitialized || player.playbackState == Player.STATE_IDLE) return
        val f = files.getOrNull(current) ?: return
        resume.save(f, player.currentPosition, player.duration)
    }

    /** The player moved to video [index]: forget the last one if it played to the end, and start this one where it stopped. */
    private fun moveTo(index: Int, finishedLast: Boolean) {
        if (index == current) return
        if (finishedLast) files.getOrNull(current)?.let(resume::clear)
        current = index
        keepPlace = false
        val f = files.getOrNull(index) ?: return
        if (ordered) resume.setNext(dir, f.name)
        val at = resume.position(f)
        if (at > 0) player.seekTo(at)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::player.isInitialized || event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        upNext?.let { next ->
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN,
                KeyEvent.KEYCODE_MEDIA_NEXT -> switchTo(next)
                KeyEvent.KEYCODE_MEDIA_STOP -> finish()
                else -> return super.dispatchKeyEvent(event)
            }
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK ->
                if (player.playWhenReady) player.pause() else play()
            KeyEvent.KEYCODE_MEDIA_PLAY -> play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
            KeyEvent.KEYCODE_DPAD_LEFT -> if (music) previous() else player.seekBack()
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (music) next() else player.seekForward()
            KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekBack()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekForward()
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> previous()
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_MEDIA_NEXT -> next()
            KeyEvent.KEYCODE_MEDIA_STOP -> finish()
            KeyEvent.KEYCODE_MENU -> if (!music) toggleScreen()
            KeyEvent.KEYCODE_INFO -> Unit
            else -> return super.dispatchKeyEvent(event)
        }
        showOverlay()
        return true
    }

    private fun play() {
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    private fun previous() {
        remember()
        // On a video past its first seconds, the first press goes back to its start.
        when {
            !music && player.currentPosition > RESTART_MS -> player.seekTo(0L)
            player.hasPreviousMediaItem() -> player.seekToPreviousMediaItem()
            else -> player.seekTo(0L)
        }
    }

    private fun next() {
        remember()
        when {
            player.hasNextMediaItem() -> player.seekToNextMediaItem()
            ordered -> findNextFolder { found -> found?.let(::switchTo) }
        }
    }

    private fun showOverlay() {
        hideAt = System.currentTimeMillis() + OVERLAY_MS
        if (!overlayShown) {
            overlayShown = true
            overlay.animate().cancel()
            overlay.alpha = 0f
            overlay.visibility = View.VISIBLE
            overlay.animate().alpha(1f).setDuration(FADE_IN_MS).start()
        } else if (overlay.alpha < 1f) {
            overlay.animate().cancel()
            overlay.visibility = View.VISIBLE
            overlay.animate().alpha(1f).setDuration(FADE_IN_MS).start()
        }
        updateOverlay()
        main.removeCallbacks(tick)
        main.postDelayed(tick, 500)
    }

    private fun hideOverlay() {
        overlayShown = false
        main.removeCallbacks(tick)
        overlay.animate().cancel()
        overlay.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction {
            if (!overlayShown) overlay.visibility = View.GONE
        }.start()
    }

    private fun refreshOverlay() {
        if (!music && !screenOff) showOverlay() else if (overlayShown) updateOverlay()
    }

    private fun updateOverlay() {
        upNext?.let { next ->
            val left = (upNextAt - System.currentTimeMillis()).coerceIn(0L, UP_NEXT_MS)
            name.text = getString(R.string.up_next, next.dir.name, next.videos[next.start].nameWithoutExtension)
            info.text = getString(R.string.up_next_info, (left + 999) / 1000)
            timeView.visibility = View.GONE
            badgePaused.visibility = View.GONE
            badgeScreenOff.visibility = if (screenOff) View.VISIBLE else View.GONE
            pauseBadge.visibility = View.GONE
            hints.visibility = View.GONE
            progress.progress = ((UP_NEXT_MS - left) * 1000 / UP_NEXT_MS).toInt()
            return
        }
        val index = player.currentMediaItemIndex
        name.text = files.getOrNull(index)?.nameWithoutExtension ?: ""
        info.text = when {
            music -> getString(R.string.song_n, index + 1, files.size)
            stopAfter > 0 -> getString(R.string.video_n_limit, index + 1, files.size, (finished + 1).coerceAtMost(stopAfter), stopAfter)
            stopMinutes > 0 -> getString(R.string.video_n_until, index + 1, files.size, stopAt)
            else -> getString(R.string.video_n, index + 1, files.size)
        }
        val duration = player.duration
        val position = player.currentPosition
        timeView.visibility = View.VISIBLE
        timeView.text = if (duration > 0) "${clock(position)} / ${clock(duration)}" else clock(position)
        val paused = !player.playWhenReady &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        badgePaused.visibility = if (paused) View.VISIBLE else View.GONE
        badgeScreenOff.visibility = if (!music && screenOff) View.VISIBLE else View.GONE
        pauseBadge.visibility = if (paused && !music && !screenOff) View.VISIBLE else View.GONE
        hints.visibility = if (paused) View.VISIBLE else View.GONE
        if (paused) hints.setText(if (music) R.string.hint_music else R.string.hint_video)
        progress.progress = if (duration > 0) (position * 1000 / duration).toInt() else 0
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = s / 60 % 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
