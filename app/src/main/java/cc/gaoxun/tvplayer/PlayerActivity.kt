package cc.gaoxun.tvplayer

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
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
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.ui.PlayerView
import java.io.File
import java.util.Date
import kotlin.random.Random

/** Plays a folder's videos (in order, going on to the next folder; or shuffled, optionally with its subfolders; screen on or off) or its music (in order or shuffled, looping, black screen). */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    companion object {
        const val EXTRA_DIR = "dir"
        const val EXTRA_ROOT = "root"
        const val EXTRA_MODE = "mode"
        const val EXTRA_START = "start"
        /** Name of the file to start from, instead of [EXTRA_START]. */
        const val EXTRA_FILE = "file"
        const val EXTRA_SHUFFLE = "shuffle"
        const val EXTRA_ALL = "all"
        const val EXTRA_STOP_AFTER = "stopAfter"
        const val EXTRA_STOP_MINUTES = "stopMinutes"
        const val EXTRA_SCREEN_OFF = "screenOff"
        const val MODE_VIDEO = "video"
        const val MODE_MUSIC = "music"
        private const val TAG = "USBPlayer"
        private const val SEEK_MS = 10_000L
        private const val OVERLAY_MS = 4_000L
        private const val SAVE_MS = 15_000L
        private const val RESTART_MS = 5_000L
        private const val UP_NEXT_MS = 10_000L
        private const val FADE_IN_MS = 160L
        private const val FADE_OUT_MS = 220L
        // Saved when Android recreates the player; the queue itself is rebuilt from the folder and the shuffle seed.
        private const val S_DIR = "dir"
        private const val S_SEED = "seed"
        private const val S_FILE = "file"
        private const val S_INDEX = "index"
        private const val S_POS = "pos"
        private const val S_FINISHED = "finished"
        private const val S_DEADLINE = "deadline"
        private const val S_SCREEN_OFF = "screenOff"
        private const val S_WANT_PLAY = "wantPlay"
        private const val S_ENDED = "ended"
        private const val S_SKIPPING = "skipping"
        private const val S_SHUFFLED = "shuffled"
        private const val S_FIRST = "first"
        private const val S_STOP_AFTER = "stopAfter"
        private const val S_STOP_MINUTES = "stopMinutes"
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
    private lateinit var panel: SidePanel
    private var music = false
    /** Videos play with a black screen, sound only, as music does. */
    private var screenOff = false
    private var files: List<File> = emptyList()
    /** The files in name order, which [files] is when not shuffled. */
    private var base: List<File> = emptyList()
    /** Shuffle switched on from the panel: the file playing then stays first, the rest shuffled after it. */
    private var first: File? = null
    /** Playing the videos of this folder and every folder inside it. */
    private var all = false
    private var failuresInARow = 0
    private var stopAfter = 0
    private var finished = 0
    private var stopMinutes = 0
    /** Wall-clock time the time stop ends play, 0 if none. */
    private var deadline = 0L
    /** Clock time the time stop ends play, as shown in the overlay. */
    private var stopAt = ""
    /** Shuffles with this, so a recreated player gets the same order back. */
    private var seed = 0L
    /** False once the user pauses: leaving and coming back doesn't start play again. */
    private var wantPlay = true
    /** File, index and position to pick up at after Android recreated the player. */
    private var restorePath: String? = null
    private var restoreIndex = 0
    private var restorePos = 0L
    /** Skipped past a file that failed: Continue and Play music point at the next one only once it plays. */
    private var skipping = false
    private var pending: File? = null
    private val recovery = Recovery()
    private var job: Thread? = null

    private val timeUp = Runnable { timeIsUp() }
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
        video = findViewById(R.id.video)
        panel = SidePanel(this, findViewById<ViewGroup>(android.R.id.content)) { dim() }
        hideSystemBars()

        resume = Resume(this)
        val saved = savedInstanceState
        dir = File(saved?.getString(S_DIR) ?: intent.getStringExtra(EXTRA_DIR) ?: "")
        // Had gone on into the next folder: the folder list opens there when playing ends.
        if (saved != null && dir.path != intent.getStringExtra(EXTRA_DIR)) setResult(RESULT_OK, Intent().putExtra(EXTRA_DIR, dir.path))
        // Recreated after the last video ended, while finding or counting down to the next folder: leaving then stops play.
        if (saved?.getBoolean(S_ENDED) == true) {
            finish()
            return
        }
        root = File(intent.getStringExtra(EXTRA_ROOT) ?: "")
        music = intent.getStringExtra(EXTRA_MODE) == MODE_MUSIC
        all = !music && intent.getBooleanExtra(EXTRA_ALL, false)
        // The panel may have changed shuffle and the stop since the player started.
        shuffled = saved?.getBoolean(S_SHUFFLED) ?: intent.getBooleanExtra(EXTRA_SHUFFLE, false)
        first = saved?.getString(S_FIRST)?.let(::File)
        ordered = !music && !all && !shuffled
        stopAfter = if (music) 0 else saved?.getInt(S_STOP_AFTER) ?: intent.getIntExtra(EXTRA_STOP_AFTER, 0)
        stopMinutes = if (music) 0 else saved?.getInt(S_STOP_MINUTES) ?: intent.getIntExtra(EXTRA_STOP_MINUTES, 0)
        screenOff = !music && (saved?.getBoolean(S_SCREEN_OFF) ?: intent.getBooleanExtra(EXTRA_SCREEN_OFF, false))
        reportScreenSetting()
        if (saved != null) {
            seed = saved.getLong(S_SEED)
            finished = saved.getInt(S_FINISHED)
            wantPlay = saved.getBoolean(S_WANT_PLAY, true)
            deadline = saved.getLong(S_DEADLINE)
            restorePath = saved.getString(S_FILE)
            restoreIndex = saved.getInt(S_INDEX)
            restorePos = saved.getLong(S_POS)
            skipping = saved.getBoolean(S_SKIPPING)
        } else {
            seed = Random.nextLong()
            // Counted from the start, paused or not, like a bedtime timer.
            deadline = StopTimer.deadline(stopMinutes, System.currentTimeMillis())
        }
        if (deadline > 0) {
            stopAt = DateFormat.getTimeFormat(this).format(Date(deadline))
            if (timeIsUp()) return
        }
        updateWake()
        inBackground(work = {
            val found = when {
                all -> if (Media.list(dir, root) == null) null else Media.allVideos(dir, root)
                music -> Media.list(dir, root)?.songs
                else -> Media.list(dir, root)?.videos
            }
            main.post {
                if (!isFinishing && !isDestroyed) {
                    if (found == null) {
                        Toast.makeText(this, R.string.cant_read, Toast.LENGTH_LONG).show()
                        finish()
                    } else begin(found)
                }
            }
        }, onError = {
            Toast.makeText(this, R.string.drive_gone, Toast.LENGTH_LONG).show()
            finish()
        })
    }

    /** Runs [work] off the main thread; it's interrupted when the player closes. */
    private fun inBackground(work: () -> Unit, onError: () -> Unit) {
        job = Thread {
            try {
                work()
            } catch (_: InterruptedException) {
            } catch (error: Exception) {
                Log.e(TAG, "Background playback task failed", error)
                main.post { if (!isFinishing && !isDestroyed) onError() }
            }
        }.apply { start() }
    }

    private fun begin(found: List<File>) {
        if (timeIsUp()) return
        base = found
        files = Queue.order(found, shuffled, seed, first)
        if (files.isEmpty()) {
            Toast.makeText(this, if (dir.isDirectory) R.string.nothing_to_play else R.string.drive_gone, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val restoring = restorePath != null
        val start = when {
            restoring -> Queue.restoreIndex(files, restorePath, restoreIndex)
            shuffled -> 0
            else -> (intent.getStringExtra(EXTRA_FILE)?.let { name -> files.indexOfFirst { it.name == name } }
                ?: intent.getIntExtra(EXTRA_START, 0)).coerceIn(0, files.size - 1)
        }
        val at = when {
            restoring && files[start].path == restorePath -> restorePos
            music -> 0L
            else -> resume.position(files[start])
        }

        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector { mime, secure, tunneling ->
                val found = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
                if (recovery.software) found.sortedBy { !it.softwareOnly } else found
            }
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(if (music) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(attributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .build()

        if (!music) video.player = player
        showScreen()

        player.setMediaItems(items(files), start, at)
        current = start
        markCurrent(files[start])
        player.repeatMode = if (music) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    failuresInARow = 0
                    skipping = false
                    pending?.let {
                        pending = null
                        markCurrent(it)
                    }
                }
                if (state == Player.STATE_ENDED && !music) ended()
                updateWake()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = updateWake()

            // Music and screen-off videos keep the screen black: the overlay shows only when a key is pressed.
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (!music) moveTo(player.currentMediaItemIndex, finishedLast = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                else files.getOrNull(player.currentMediaItemIndex)?.let(::markCurrent)
                // The software decoder was only for the file before; loading again goes back to the TV's own.
                if (files.getOrNull(player.currentMediaItemIndex)?.let { recovery.moved(it.path) } == true) {
                    player.stop()
                    player.prepare()
                }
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
                val file = files.getOrNull(player.currentMediaItemIndex)
                Log.w(TAG, "Playback failed for ${file?.name}: ${error.errorCodeName}", error)
                // The drive was pulled out: stop here, rather than failing through the rest and moving Continue past them.
                if (file != null && Media.unavailable(file)) {
                    Toast.makeText(this@PlayerActivity, R.string.drive_gone, Toast.LENGTH_LONG).show()
                    finish()
                    return
                }
                if (file != null && recover(file, error)) return
                val bad = file?.name ?: ""
                failuresInARow++
                if (failuresInARow >= files.size) {
                    Toast.makeText(this@PlayerActivity, R.string.cant_play_any, Toast.LENGTH_LONG).show()
                    finish()
                    return
                }
                Toast.makeText(this@PlayerActivity, getString(R.string.cant_play, bad, error.errorCodeName.removePrefix("ERROR_CODE_")), Toast.LENGTH_SHORT).show()
                if (player.hasNextMediaItem()) {
                    skipping = true
                    player.seekToNextMediaItem()
                    player.prepare()
                    // Not while away from the player, after a pause, or past the time stop.
                    player.playWhenReady = mayPlay()
                } else {
                    finish()
                }
            }
        })
        player.prepare()
        // Loaded after leaving the player (or paused before Android recreated it): plays on return instead.
        player.playWhenReady = mayPlay()
        updateWake()
        showOverlay()
    }

    /** Carries on with [file] after [error] if it can; false to skip the file. */
    private fun recover(file: File, error: PlaybackException): Boolean {
        val kind = when (error.errorCode) {
            // Damaged data on the drive can read without an error and then make no sense.
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> Recovery.Kind.READ
            // The player reports a decoder that hangs as a timeout.
            PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_TIMEOUT -> Recovery.Kind.DECODE
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> Recovery.Kind.DECODER_INIT
            else -> Recovery.Kind.OTHER
        }
        val step = recovery.next(file.path, player.currentPosition, player.duration, kind)
        Log.i(TAG, "Recovery at ${player.currentPosition}: $step, software ${recovery.software}")
        when (step) {
            Recovery.Step.GiveUp -> return false
            Recovery.Step.Retry -> Unit
            is Recovery.Step.JumpTo -> {
                Toast.makeText(this, R.string.skipped_part, Toast.LENGTH_SHORT).show()
                player.seekTo(step.positionMs)
            }
        }
        player.prepare()
        player.playWhenReady = mayPlay()
        return true
    }

    /** Whether play may start now; past the time stop, this ends play. */
    private fun mayPlay(): Boolean = !timeIsUp() && StopTimer.mayPlay(visible, wantPlay, deadline, System.currentTimeMillis())

    /**
     * Ends play once the time stop's wall-clock deadline has passed, and returns true; otherwise waits for it again.
     * Handler delays don't count deep sleep, so the posted callback alone can come late after the TV slept.
     */
    private fun timeIsUp(): Boolean {
        if (deadline <= 0) return false
        main.removeCallbacks(timeUp)
        val left = StopTimer.left(deadline, System.currentTimeMillis())
        if (left > 0) {
            main.postDelayed(timeUp, left)
            return false
        }
        if (!isFinishing) {
            Toast.makeText(this, getString(R.string.stopped_after_min, stopMinutes), Toast.LENGTH_LONG).show()
            finish()
        }
        return true
    }

    /** Points Continue (videos in order) or Play music (songs in order) at [f]; after a failed file, only once [f] plays. */
    private fun markCurrent(f: File) {
        if (skipping) {
            pending = f
            return
        }
        if (!music) resume.setLast(f)
        if (ordered) resume.setNext(dir, f.name)
        if (music && !shuffled) resume.setSong(dir, f.name)
    }

    /** Keeps the screen on while loading, playing or counting down; paused, the TV may sleep as usual. */
    private fun updateWake() {
        val active = !::player.isInitialized || upNext != null || (player.playWhenReady &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING))
        if (active) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
        dim()
        if (!music) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, screenOff)
            .build()
    }

    /** Dims the backlight where the TV allows it while the screen is black, but not while the Menu panel is open. */
    private fun dim() {
        val dark = (music || screenOff) && !panel.isOpen
        window.attributes = window.attributes.apply {
            screenBrightness = if (dark) 0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    /** The Menu panel: the picture on or off and the stop for videos, and shuffle. */
    private fun openPanel() {
        val rows = ArrayList<SidePanel.Row>()
        if (!music) {
            rows += SidePanel.Row(
                { if (screenOff) R.drawable.ic_screen_off else R.drawable.ic_screen_on }, getString(R.string.panel_screen),
                { getString(if (screenOff) R.string.value_off else R.string.value_on) }
            ) { toggleScreen() }
            rows += SidePanel.Row({ R.drawable.ic_timer }, getString(R.string.panel_stop),
                { SidePanel.stopValue(this, stopAfter, stopMinutes) }
            ) { by -> setStop(StopTimer.step(stopAfter to stopMinutes, by)) }
        }
        if (base.size > 1) rows += SidePanel.Row({ R.drawable.ic_shuffle }, getString(R.string.panel_shuffle),
            { getString(if (shuffled) R.string.value_on else R.string.value_off) }
        ) { setShuffle(!shuffled) }
        panel.show(rows)
    }

    /** A new stop, counted from now; kept for the next time as the folder's Stop after button. */
    private fun setStop(choice: Pair<Int, Int>) {
        stopAfter = choice.first
        stopMinutes = choice.second
        finished = 0
        deadline = StopTimer.deadline(stopMinutes, System.currentTimeMillis())
        main.removeCallbacks(timeUp)
        if (deadline > 0) {
            stopAt = DateFormat.getTimeFormat(this).format(Date(deadline))
            timeIsUp()
        }
        getSharedPreferences("state", MODE_PRIVATE).edit().putInt("stopAfter", stopAfter).putInt("stopMinutes", stopMinutes).apply()
        if (overlayShown) updateOverlay()
    }

    /** Shuffles the rest after the file playing, or puts all back in name order, without interrupting the file playing. */
    private fun setShuffle(on: Boolean) {
        val index = player.currentMediaItemIndex
        val playing = files.getOrNull(index) ?: return
        if (on) seed = Random.nextLong()
        first = if (on) playing else null
        val order = Queue.order(base, on, seed, first)
        val at = order.indexOf(playing)
        if (at < 0) return
        shuffled = on
        ordered = !music && !all && !on
        files = order
        current = at
        player.removeMediaItems(index + 1, player.mediaItemCount)
        player.removeMediaItems(0, index)
        player.addMediaItems(0, items(order.subList(0, at)))
        player.addMediaItems(items(order.subList(at + 1, order.size)))
        // Back in name order, Continue and Play music follow this file again.
        markCurrent(playing)
        if (overlayShown) updateOverlay()
    }

    /** The picture off or back on for this app session. */
    private fun toggleScreen() {
        screenOff = !screenOff
        reportScreenSetting()
        showScreen()
    }

    private fun reportScreenSetting() {
        if (!music) setResult(
            RESULT_OK,
            Intent().putExtra(EXTRA_DIR, dir.path).putExtra(EXTRA_SCREEN_OFF, screenOff)
        )
    }

    private fun stoppedAfterCount() {
        Toast.makeText(this, resources.getQuantityString(R.plurals.stopped_after, finished, finished), Toast.LENGTH_LONG).show()
        finish()
    }

    /** The last video played to the end: in order, the next folder follows; otherwise back to the folder. */
    private fun ended() {
        panel.hide()
        files.getOrNull(current)?.let(resume::clear)
        resume.setLast(null)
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
            updateWake()
            showOverlay()
        }
    }

    /** Looks off the main thread, since a folder on a slow drive can take a moment to list. */
    private fun findNextFolder(then: (UpNext?) -> Unit) {
        if (lookingForNext) return
        lookingForNext = true
        val from = dir
        inBackground(work = {
            val found = Media.nextVideoFolder(root, from)?.let { (d, videos) ->
                // Where that folder's in-order play stopped, if it was started before.
                val at = resume.next(d)?.let { name -> videos.indexOfFirst { it.name == name } } ?: -1
                UpNext(d, videos, at.coerceAtLeast(0))
            }
            main.post {
                lookingForNext = false
                if (!isFinishing && !isDestroyed) then(found)
            }
        }, onError = {
            lookingForNext = false
            then(null)
        })
    }

    private fun switchTo(next: UpNext) {
        main.removeCallbacks(goNext)
        upNext = null
        dir = next.dir
        files = next.videos
        base = next.videos
        current = next.start
        failuresInARow = 0
        keepPlace = false
        skipping = false
        pending = null
        markCurrent(files[current])
        // The folder list opens on this folder when playing ends.
        reportScreenSetting()
        player.setMediaItems(items(files), current, resume.position(files[current]))
        player.prepare()
        // Found after leaving the player: it starts on return instead.
        player.playWhenReady = mayPlay()
        updateWake()
        showOverlay()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        // Back after the TV slept past the time stop: the delayed callback may not have run yet.
        if (timeIsUp()) return
        if (::player.isInitialized) {
            // Paused before leaving: stays paused.
            if (wantPlay) play() else showOverlay()
        }
        if (!music) main.postDelayed(saver, SAVE_MS)
    }

    override fun onStop() {
        visible = false
        main.removeCallbacks(saver)
        // Left during the countdown: don't start the next folder unseen.
        if (upNext != null) {
            main.removeCallbacks(goNext)
            finish()
        }
        if (::player.isInitialized) {
            player.pause()
            remember()
        }
        super.onStop()
    }

    /** Saves where the current video is, so it starts there next time. */
    private fun remember() {
        if (music || keepPlace || !::player.isInitialized || player.playbackState == Player.STATE_IDLE) return
        // Not loaded yet (just skipped to, or the drive went away): keep the place saved before.
        if (player.duration == C.TIME_UNSET) return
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
        markCurrent(f)
        val at = resume.position(f)
        if (at > 0) player.seekTo(at)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(S_DIR, dir.path)
        outState.putLong(S_SEED, seed)
        outState.putInt(S_FINISHED, finished)
        outState.putLong(S_DEADLINE, deadline)
        outState.putBoolean(S_SCREEN_OFF, screenOff)
        outState.putBoolean(S_WANT_PLAY, wantPlay)
        // A file after a failed one that hasn't played yet: Continue and Play music still wait for it.
        outState.putBoolean(S_SKIPPING, skipping)
        outState.putBoolean(S_SHUFFLED, shuffled)
        outState.putString(S_FIRST, first?.path)
        outState.putInt(S_STOP_AFTER, stopAfter)
        outState.putInt(S_STOP_MINUTES, stopMinutes)
        if (!::player.isInitialized) {
            // Still loading: start where this was asked to, or where an earlier recreation left off.
            restorePath?.let {
                outState.putString(S_FILE, it)
                outState.putInt(S_INDEX, restoreIndex)
                outState.putLong(S_POS, restorePos)
            }
            return
        }
        outState.putBoolean(S_ENDED, upNext != null || player.playbackState == Player.STATE_ENDED)
        val index = player.currentMediaItemIndex
        files.getOrNull(index)?.let {
            outState.putString(S_FILE, it.path)
            outState.putInt(S_INDEX, index)
            outState.putLong(S_POS, player.currentPosition)
        }
    }

    override fun onDestroy() {
        job?.interrupt()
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
        if (panel.handleKey(event)) return true
        if (!::player.isInitialized || event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        // A held key repeats: seeking goes on, but toggles and track changes act once per press.
        if (event.repeatCount > 0 && RemoteKeys.actsOnce(event.keyCode, music)) return true
        upNext?.let { next ->
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN,
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    wantPlay = true
                    switchTo(next)
                }
                KeyEvent.KEYCODE_MEDIA_STOP -> finish()
                else -> return super.dispatchKeyEvent(event)
            }
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK ->
                if (player.playWhenReady) pause() else play()
            KeyEvent.KEYCODE_MEDIA_PLAY -> play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> pause()
            KeyEvent.KEYCODE_DPAD_LEFT -> if (music) previous() else player.seekBack()
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (music) next() else player.seekForward()
            KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekBack()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekForward()
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> previous()
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_MEDIA_NEXT -> next()
            KeyEvent.KEYCODE_MEDIA_STOP -> finish()
            KeyEvent.KEYCODE_MENU -> openPanel()
            KeyEvent.KEYCODE_INFO -> Unit
            else -> return super.dispatchKeyEvent(event)
        }
        showOverlay()
        return true
    }

    private fun pause() {
        wantPlay = false
        player.pause()
    }

    private fun play() {
        if (timeIsUp()) return
        wantPlay = true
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
