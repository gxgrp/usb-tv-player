package cc.gaoxun.tvplayer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private class Entry(
        val label: String,
        val icon: Int,
        val iconTint: Int,
        val status: String?,
        val badge: String?,
        val hasChevron: Boolean,
        val file: File,
        val drive: Drive?
    )

    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var settings: View
    private lateinit var actions: HorizontalScrollView
    private lateinit var continueLast: Button
    private lateinit var continueVideos: Button
    private lateinit var playVideos: Button
    private lateinit var shuffleVideos: Button
    private lateinit var shuffleAll: Button
    private lateinit var stopAfter: Button
    private lateinit var screen: Button
    private lateinit var playMusic: Button
    private lateinit var shuffleMusic: Button
    private lateinit var message: TextView
    private lateinit var allow: Button
    private lateinit var list: RecyclerView
    private lateinit var panel: SidePanel
    private val adapter = EntryAdapter()

    /** Lists folders and drives; two threads, so one stuck on a slow folder doesn't hold up the next. */
    private val browse = worker(2)
    /** Counts the videos for Shuffle all folders, apart from browsing, since a whole drive can take a while. */
    private val counter = worker(1)
    private var browseTask: Future<*>? = null
    private var countTask: Future<*>? = null
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("state", MODE_PRIVATE) }
    private val resume by lazy { Resume(this) }

    /** The drive being browsed and the folder in it; both null on the drive list. */
    private var root: File? = null
    private var rootName: String? = null
    private var dir: File? = null
    private var listing: Listing? = null
    private var loadId = 0
    /** No file access yet: browsing starts once it's allowed, from the dialog or in Settings. */
    private var waitingForAccess = false
    /** The permission dialog is showing. */
    private var asking = false
    /** Screen-off is a session choice; it resets to screen-on when the app is recreated. */
    private var screenIsOff = false

    private val startPlayer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data ?: return@registerForActivityResult
        if (data.hasExtra(PlayerActivity.EXTRA_SCREEN_OFF)) {
            screenIsOff = data.getBooleanExtra(PlayerActivity.EXTRA_SCREEN_OFF, false)
            showScreen()
        }
        // Playing went on into the next folder: show that one, where Continue now points.
        val moved = data.getStringExtra(PlayerActivity.EXTRA_DIR)?.let(::File) ?: return@registerForActivityResult
        val r = root ?: return@registerForActivityResult
        if (moved != dir && moved.isDirectory) {
            prefs.edit().putString("dir", moved.path).apply()
            open(r, moved, rootName)
        }
    }

    private val mediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (waitingForAccess) return
            val current = dir
            if (current != null && !current.exists()) showDrives(autoOpen = false)
            else if (current == null) showDrives(autoOpen = intent.action == Intent.ACTION_MEDIA_MOUNTED)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        title = findViewById(R.id.title)
        subtitle = findViewById(R.id.subtitle)
        settings = findViewById(R.id.settings)
        actions = findViewById(R.id.actions)
        continueLast = findViewById(R.id.continue_last)
        continueVideos = findViewById(R.id.continue_videos)
        playVideos = findViewById(R.id.play_videos)
        shuffleVideos = findViewById(R.id.shuffle_videos)
        shuffleAll = findViewById(R.id.shuffle_all)
        stopAfter = findViewById(R.id.stop_after)
        screen = findViewById(R.id.screen)
        playMusic = findViewById(R.id.play_music)
        shuffleMusic = findViewById(R.id.shuffle_music)
        message = findViewById(R.id.message)
        allow = findViewById(R.id.allow)
        list = findViewById(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        panel = SidePanel(this, findViewById<ViewGroup>(android.R.id.content))

        continueLast.setOnClickListener {
            val f = resume.last() ?: return@setOnClickListener
            play(PlayerActivity.MODE_VIDEO, 0, shuffle = false, file = f)
        }
        continueVideos.setOnClickListener {
            val l = listing ?: return@setOnClickListener
            play(PlayerActivity.MODE_VIDEO, l.videos.indexOfFirst { it.name == resumeName(l) }, shuffle = false)
        }
        playVideos.setOnClickListener { play(PlayerActivity.MODE_VIDEO, 0, shuffle = false) }
        shuffleVideos.setOnClickListener { play(PlayerActivity.MODE_VIDEO, 0, shuffle = true) }
        shuffleAll.setOnClickListener { play(PlayerActivity.MODE_VIDEO, 0, shuffle = true, all = true) }
        stopAfter.setOnClickListener { chooseStop() }
        showStopAfter()
        screen.setOnClickListener {
            screenIsOff = !screenIsOff
            showScreen()
        }
        showScreen()
        playMusic.setOnClickListener { play(PlayerActivity.MODE_MUSIC, listing?.let(::songIndex) ?: 0, shuffle = false) }
        shuffleMusic.setOnClickListener { play(PlayerActivity.MODE_MUSIC, 0, shuffle = true) }
        allow.setOnClickListener { if (deniedForGood()) openSettings() else askAccess() }
        onBackPressedDispatcher.addCallback(this) { goBack() }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(mediaReceiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(mediaReceiver, filter)

        if (hasAccess()) start() else askAccess()
    }

    override fun onDestroy() {
        unregisterReceiver(mediaReceiver)
        loadId++
        main.removeCallbacksAndMessages(null)
        browse.shutdownNow()
        counter.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (waitingForAccess) {
            // Back from Settings, where access may have been allowed.
            if (!asking) {
                if (hasAccess()) accessGranted() else showNeedAccess()
            }
            return
        }
        // A drive may have been removed while a video played.
        val current = dir
        if (current != null && !current.exists()) showDrives(autoOpen = false)
        // Back from playing: where to continue may have moved, and the Menu panel may have changed the screen or the stop.
        else listing?.let {
            showContinue(it)
            showMusic(it)
            showScreen()
            showStopAfter()
            adapter.submit(buildEntries(it), resetScroll = false)
        }
    }

    private fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun hasAccess() = permissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun askAccess() {
        waitingForAccess = true
        // The system would deny it again without asking.
        if (deniedForGood()) {
            showNeedAccess()
            return
        }
        if (asking) return
        asking = true
        requestPermissions(permissions(), 1)
    }

    /** Denied with "Don't ask again" (or twice on Android 11 and later): only Settings can allow it now. */
    private fun deniedForGood() = prefs.getBoolean("askedAccess", false) && permissions().any {
        checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(it)
    }

    @Deprecated("Activity result API isn't worth a dependency for one request")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        asking = false
        // Empty when the request was interrupted rather than answered.
        if (grantResults.isNotEmpty()) prefs.edit().putBoolean("askedAccess", true).apply()
        if (hasAccess()) accessGranted() else showNeedAccess()
    }

    private fun accessGranted() {
        if (!waitingForAccess) return
        waitingForAccess = false
        allow.visibility = View.GONE
        showMessage(null)
        start()
    }

    private fun showNeedAccess() {
        val inSettings = deniedForGood()
        title.text = getString(R.string.app_name)
        subtitle.visibility = View.GONE
        settings.visibility = View.GONE
        actions.visibility = View.GONE
        adapter.submit(emptyList())
        showMessage(getString(if (inSettings) R.string.need_access_settings else R.string.need_access))
        allow.setText(if (inSettings) R.string.open_settings else R.string.allow)
        allow.visibility = View.VISIBLE
        allow.requestFocus()
    }

    /** This app's page in Settings, or Settings itself where a TV has no such page. */
    private fun openSettings() {
        val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        for (intent in listOf(app, Intent(Settings.ACTION_SETTINGS))) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
    }

    private fun worker(threads: Int) =
        ThreadPoolExecutor(threads, threads, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }

    private fun submit(pool: ExecutorService, task: () -> Unit): Future<*>? =
        try {
            pool.submit(Runnable { task() })
        } catch (_: RejectedExecutionException) {
            null
        }

    /** Loads a new folder or the drive list, dropping whatever the last one was still listing or counting. */
    private fun load(task: () -> Unit) {
        browseTask?.cancel(true)
        countTask?.cancel(true)
        countTask = null
        browseTask = submit(browse, task)
    }

    /** Runs [block] on the main thread, unless the user has moved on from load [id] or the activity is gone. */
    private fun deliver(id: Int, block: () -> Unit) {
        main.post { if (id == loadId && !isDestroyed) block() }
    }

    /** Opens the last folder played if it's still there, else the drive list. */
    private fun start() {
        val last = prefs.getString("dir", null)?.let(::File)
        val lastRoot = prefs.getString("root", null)?.let(::File)
        val lastRootName = prefs.getString("rootName", null)
        if (last != null && lastRoot != null && last.isDirectory && last.canRead()) open(lastRoot, last, lastRootName)
        else showDrives(autoOpen = true)
    }

    private fun showDrives(autoOpen: Boolean) {
        root = null
        rootName = null
        dir = null
        listing = null
        val id = ++loadId
        load {
            val drives = Drives.list(this)
            deliver(id) {
                val usb = drives.filter { it.removable }
                if (autoOpen && usb.size == 1) {
                    open(usb[0].dir, usb[0].dir, usb[0].name)
                    return@deliver
                }
                title.text = getString(R.string.drives)
                subtitle.visibility = View.GONE
                settings.visibility = View.GONE
                actions.visibility = View.GONE
                showMessage(if (usb.isEmpty()) getString(R.string.no_drives) else null)
                adapter.submit(drives.map {
                    Entry(
                        label = it.name,
                        icon = if (it.removable) R.drawable.ic_drive else R.drawable.ic_folder,
                        iconTint = if (it.removable) R.color.icon_drive_tint else R.color.icon_folder_tint,
                        status = null,
                        badge = if (it.removable) getString(R.string.usb) else null,
                        hasChevron = true,
                        file = it.dir,
                        drive = it
                    )
                })
                list.post { list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
            }
        }
    }

    private fun open(driveRoot: File, folder: File, driveName: String? = rootName, focus: File? = null) {
        root = driveRoot
        rootName = driveName
        dir = folder
        listing = null
        val id = ++loadId
        updateHeader(driveRoot, folder, driveName, null)
        load {
            val l = Media.list(folder, driveRoot)
            deliver(id) {
                listing = l
                if (l == null) {
                    settings.visibility = View.GONE
                    actions.visibility = View.GONE
                    adapter.submit(emptyList())
                    showMessage(getString(R.string.cant_read))
                    return@deliver
                }
                updateHeader(driveRoot, folder, driveName, l)
                val entries = buildEntries(l)
                adapter.submit(entries)
                showMessage(if (entries.isEmpty()) getString(R.string.empty_folder) else null)

                playVideos.text = getString(R.string.play_videos, l.videos.size)
                showMusic(l)
                playVideos.visibility = if (l.videos.isNotEmpty()) View.VISIBLE else View.GONE
                showContinue(l)
                shuffleVideos.visibility = if (l.videos.size > 1) View.VISIBLE else View.GONE
                shuffleAll.visibility = View.GONE
                settings.visibility = if (l.videos.isNotEmpty() || continueLast.isVisible) View.VISIBLE else View.GONE
                playMusic.visibility = if (l.songs.isNotEmpty()) View.VISIBLE else View.GONE
                shuffleMusic.visibility = if (l.songs.size > 1) View.VISIBLE else View.GONE
                actions.visibility = if (l.videos.isEmpty() && l.songs.isEmpty() && !continueLast.isVisible) View.GONE else View.VISIBLE
                actions.scrollTo(0, 0)
                // Counted after the list shows; dropped as soon as another folder opens.
                if (l.folders.isNotEmpty()) countTask = submit(counter) {
                    val all = Media.allVideos(folder, driveRoot).size
                    deliver(id) { showShuffleAll(all, l) }
                }

                val at = focus?.let { f -> entries.indexOfFirst { it.file == f } } ?: -1
                when {
                    at >= 0 -> {
                        list.scrollToPosition(at)
                        list.post { list.findViewHolderForAdapterPosition(at)?.itemView?.requestFocus() }
                    }
                    actions.isVisible ->
                        focusAction()
                    else -> list.post { list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
                }
            }
        }
    }

    private fun updateHeader(driveRoot: File, folder: File, driveName: String?, l: Listing?) {
        val rootLabel = driveName ?: driveRoot.name.ifEmpty { driveRoot.path }
        val isRoot = folder == driveRoot
        title.text = if (isRoot) rootLabel else folder.name

        val parts = ArrayList<String>(4)
        if (!isRoot) {
            val rel = folder.path.removePrefix(driveRoot.path).trimStart(File.separatorChar)
            val parents = rel.split(File.separatorChar).dropLast(1).filter { it.isNotEmpty() }
            val crumb = (listOf(rootLabel) + parents).joinToString(" › ")
            parts.add(crumb)
        }
        if (l != null) {
            if (l.folders.isNotEmpty()) parts.add(resources.getQuantityString(R.plurals.folder_count, l.folders.size, l.folders.size))
            if (l.videos.isNotEmpty()) parts.add(resources.getQuantityString(R.plurals.video_count, l.videos.size, l.videos.size))
            if (l.songs.isNotEmpty()) parts.add(resources.getQuantityString(R.plurals.song_count, l.songs.size, l.songs.size))
        }
        if (parts.isEmpty()) {
            subtitle.visibility = View.GONE
        } else {
            subtitle.text = parts.joinToString("  ·  ")
            subtitle.visibility = View.VISIBLE
        }
    }

    private fun buildEntries(l: Listing): List<Entry> {
        val nextVideo = resumeName(l)
        val lastSong = dir?.let(resume::song)
        return l.folders.map {
            Entry(it.name, R.drawable.ic_folder, R.color.icon_folder_tint, null, null, hasChevron = true, it, null)
        } + l.videos.map { f ->
            val pos = resume.position(f)
            val status = when {
                pos > 0L -> formatClock(pos)
                f.name == nextVideo -> getString(R.string.badge_next)
                else -> null
            }
            Entry(
                label = f.nameWithoutExtension.ifEmpty { f.name },
                icon = R.drawable.ic_video,
                iconTint = R.color.icon_video_tint,
                status = status,
                badge = f.extension.uppercase().takeIf { it.isNotEmpty() },
                hasChevron = false,
                file = f,
                drive = null
            )
        } + l.songs.map { f ->
            Entry(
                label = f.nameWithoutExtension.ifEmpty { f.name },
                icon = R.drawable.ic_music,
                iconTint = R.color.icon_music_tint,
                status = if (f.name == lastSong) getString(R.string.badge_last) else null,
                badge = f.extension.uppercase().takeIf { it.isNotEmpty() },
                hasChevron = false,
                file = f,
                drive = null
            )
        }
    }

    private fun formatClock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = s / 60 % 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** The video "Continue" starts from: where ordered play last stopped, unless that's the very start. */
    private fun resumeName(l: Listing): String? {
        val d = dir ?: return null
        val name = resume.next(d) ?: return null
        val at = l.videos.indexOfFirst { it.name == name }
        if (at < 0 || (at == 0 && resume.position(l.videos[0]) == 0L)) return null
        return name
    }

    private fun showContinue(l: Listing) {
        val name = resumeName(l)
        val wasShown = continueVideos.isVisible
        continueVideos.text = getString(R.string.continue_video, name?.substringBeforeLast('.'))
        continueVideos.visibility = if (name == null) View.GONE else View.VISIBLE
        if (name != null && !wasShown) {
            actions.post { actions.scrollTo(0, 0) }
            // Back from playing part way: Continue is what you'd press next.
            if (playVideos.hasFocus()) continueVideos.requestFocus()
        }
        showContinueLast(l, name)
    }

    /** The video played last, in this folder or any inside it, unless it's the one Continue ([own]) or Play videos starts. */
    private fun showContinueLast(l: Listing, own: String?) {
        val d = dir ?: return
        val f = resume.last()?.takeIf { it.isFile }
        val label = f?.let { Media.labelFrom(d, it) }
        val covered = f != null && f.parentFile == d &&
            (f.name == own || (f.name == l.videos.firstOrNull()?.name && resume.position(f) == 0L))
        val show = label != null && !covered
        val hadFocus = continueLast.hasFocus()
        if (show) continueLast.text = getString(R.string.continue_video, label)
        continueLast.visibility = if (show) View.VISIBLE else View.GONE
        if (hadFocus && !show) focusAction()
    }

    private fun focusAction() {
        listOf(continueLast, continueVideos, playVideos, playMusic).firstOrNull { it.isVisible }?.requestFocus()
    }

    /** The song "Play music" starts from: where in-order music last played, else the first. */
    private fun songIndex(l: Listing): Int {
        val name = dir?.let(resume::song) ?: return 0
        return l.songs.indexOfFirst { it.name == name }.coerceAtLeast(0)
    }

    private fun showMusic(l: Listing) {
        val at = songIndex(l)
        playMusic.text = if (at > 0) getString(R.string.play_music_from, l.songs[at].nameWithoutExtension)
            else getString(R.string.play_music, l.songs.size)
    }

    /** Shown only when folders inside hold videos too. */
    private fun showShuffleAll(count: Int, l: Listing) {
        if (count <= l.videos.size) return
        shuffleAll.text = getString(R.string.shuffle_all, count)
        shuffleAll.visibility = View.VISIBLE
        settings.visibility = View.VISIBLE
        actions.visibility = View.VISIBLE
    }

    /** Videos to play before stopping; 0 means don't stop, or stop by time instead. */
    private fun stopAfterCount() = if (stopMinutes() > 0) 0 else prefs.getInt("stopAfter", 5)

    /** Minutes of playing before stopping; 0 means stop by count, or not at all. */
    private fun stopMinutes() = prefs.getInt("stopMinutes", 0)

    private fun showStopAfter() {
        val n = stopAfterCount()
        val min = stopMinutes()
        stopAfter.text = when {
            min > 0 -> getString(R.string.stop_after_min, min)
            n > 0 -> resources.getQuantityString(R.plurals.stop_after_videos, n, n)
            else -> getString(R.string.dont_stop)
        }
    }

    /** Videos play with a black screen, sound only. */
    private fun screenOff() = screenIsOff

    private fun showScreen() {
        val off = screenOff()
        screen.setText(if (off) R.string.screen_off else R.string.screen_on)
        screen.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (off) R.drawable.ic_screen_off else R.drawable.ic_screen_on, 0, 0, 0
        )
        screen.setBackgroundResource(if (off) R.drawable.chip_active_bg else R.drawable.chip_bg)
    }

    // Activity's own method; androidx.core only marks its copy restricted.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (panel.handleKey(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_MENU && !waitingForAccess) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) openPanel()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** The Menu panel: the same Screen and Stop after settings as the buttons at the top. */
    private fun openPanel() {
        panel.show(listOf(
            SidePanel.Row(
                { if (screenOff()) R.drawable.ic_screen_off else R.drawable.ic_screen_on }, getString(R.string.panel_screen),
                { getString(if (screenOff()) R.string.value_off else R.string.value_on) }
            ) {
                screenIsOff = !screenIsOff
                showScreen()
            },
            SidePanel.Row({ R.drawable.ic_timer }, getString(R.string.panel_stop),
                { SidePanel.stopValue(this, stopAfterCount(), stopMinutes()) }
            ) { by ->
                val (n, min) = StopTimer.step(stopAfterCount() to stopMinutes(), by)
                prefs.edit().putInt("stopAfter", n).putInt("stopMinutes", min).apply()
                showStopAfter()
            }
        ))
    }

    private fun chooseStop() {
        val dialog = Dialog(this, R.style.Theme_TvPlayer_Dialog)
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_stop, null)
        dialog.setContentView(view)

        val current = stopAfterCount() to stopMinutes()
        val bindings = listOf(
            R.id.choice_none to (0 to 0),
            R.id.choice_v1 to (1 to 0),
            R.id.choice_v2 to (2 to 0),
            R.id.choice_v3 to (3 to 0),
            R.id.choice_v4 to (4 to 0),
            R.id.choice_v5 to (5 to 0),
            R.id.choice_v6 to (6 to 0),
            R.id.choice_v7 to (7 to 0),
            R.id.choice_v8 to (8 to 0),
            R.id.choice_v9 to (9 to 0),
            R.id.choice_v10 to (10 to 0),
            R.id.choice_m15 to (0 to 15),
            R.id.choice_m30 to (0 to 30),
            R.id.choice_m45 to (0 to 45),
            R.id.choice_m60 to (0 to 60),
            R.id.choice_m90 to (0 to 90),
            R.id.choice_m120 to (0 to 120)
        )
        var initial: View? = null
        for ((id, choice) in bindings) {
            val btn = view.findViewById<Button>(id)
            val (n, min) = choice
            when {
                min > 0 -> btn.text = getString(R.string.choice_min, min)
                n > 0 -> btn.text = resources.getQuantityString(R.plurals.choice_videos, n, n)
            }
            if (choice == current) {
                btn.isSelected = true
                initial = btn
            }
            btn.setOnClickListener {
                prefs.edit().putInt("stopAfter", n).putInt("stopMinutes", min).apply()
                showStopAfter()
                dialog.dismiss()
            }
        }
        dialog.show()
        val widthPx = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            .coerceAtMost((740 * resources.displayMetrics.density).toInt())
        dialog.window?.setLayout(widthPx, WindowManager.LayoutParams.WRAP_CONTENT)
        initial?.post { initial.requestFocus() }
    }

    private fun showMessage(text: String?) {
        message.text = text
        message.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun onEntry(e: Entry) {
        val l = listing
        when {
            e.drive != null -> open(e.drive.dir, e.drive.dir, e.drive.name)
            e.file.isDirectory -> open(root ?: e.file, e.file, rootName)
            l != null && Media.isVideo(e.file) -> play(PlayerActivity.MODE_VIDEO, l.videos.indexOf(e.file), false)
            l != null && Media.isSong(e.file) -> play(PlayerActivity.MODE_MUSIC, l.songs.indexOf(e.file), false)
        }
    }

    /** Plays this folder from [start], or the folder of [file] from that file. */
    private fun play(mode: String, start: Int, shuffle: Boolean, all: Boolean = false, file: File? = null) {
        val folder = file?.parentFile ?: dir ?: return
        prefs.edit()
            .putString("dir", folder.path)
            .putString("root", root?.path)
            .putString("rootName", rootName)
            .apply()
        startPlayer.launch(
            Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_DIR, folder.path)
                .putExtra(PlayerActivity.EXTRA_ROOT, root?.path)
                .putExtra(PlayerActivity.EXTRA_MODE, mode)
                .putExtra(PlayerActivity.EXTRA_START, start.coerceAtLeast(0))
                .putExtra(PlayerActivity.EXTRA_FILE, file?.name)
                .putExtra(PlayerActivity.EXTRA_SHUFFLE, shuffle)
                .putExtra(PlayerActivity.EXTRA_ALL, all)
                .putExtra(PlayerActivity.EXTRA_STOP_AFTER, if (mode == PlayerActivity.MODE_VIDEO) stopAfterCount() else 0)
                .putExtra(PlayerActivity.EXTRA_STOP_MINUTES, if (mode == PlayerActivity.MODE_VIDEO) stopMinutes() else 0)
                .putExtra(PlayerActivity.EXTRA_SCREEN_OFF, mode == PlayerActivity.MODE_VIDEO && screenOff())
        )
    }

    /** Back goes up one folder, then to the drive list, then leaves. */
    private fun goBack() {
        val current = dir
        val r = root
        when {
            current == null -> finish()
            r == null || current == r || current.parentFile == null -> showDrives(autoOpen = false)
            else -> open(r, current.parentFile!!, rootName, focus = current)
        }
    }

    private class EntryHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val label: TextView = view.findViewById(R.id.label)
        val status: TextView = view.findViewById(R.id.status)
        val badge: TextView = view.findViewById(R.id.badge)
        val chevron: ImageView = view.findViewById(R.id.chevron)
    }

    private inner class EntryAdapter : RecyclerView.Adapter<EntryHolder>() {
        private var items: List<Entry> = emptyList()

        fun submit(entries: List<Entry>, resetScroll: Boolean = true) {
            val sameSize = !resetScroll && items.size == entries.size
            items = entries
            if (sameSize) {
                notifyItemRangeChanged(0, items.size, Unit)
            } else {
                @Suppress("NotifyDataSetChanged")
                notifyDataSetChanged()
                if (resetScroll) list.scrollToPosition(0)
            }
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EntryHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_entry, parent, false)
            return EntryHolder(v)
        }

        override fun onBindViewHolder(holder: EntryHolder, position: Int) {
            val e = items[position]
            holder.icon.setImageResource(e.icon)
            holder.icon.imageTintList = ContextCompat.getColorStateList(this@MainActivity, e.iconTint)
            holder.label.text = e.label
            if (e.status != null) {
                holder.status.text = e.status
                holder.status.visibility = View.VISIBLE
            } else {
                holder.status.visibility = View.GONE
            }
            if (e.badge != null) {
                holder.badge.text = e.badge
                holder.badge.visibility = View.VISIBLE
            } else {
                holder.badge.visibility = View.GONE
            }
            holder.chevron.visibility = if (e.hasChevron) View.VISIBLE else View.GONE
            holder.itemView.setOnClickListener { items.getOrNull(holder.bindingAdapterPosition)?.let(::onEntry) }
            // Down on the last item goes back to the first; not on key repeat, so holding Down stops at the end.
            holder.itemView.setOnKeyListener { _, code, ev ->
                val wrap = code == KeyEvent.KEYCODE_DPAD_DOWN && ev.action == KeyEvent.ACTION_DOWN &&
                    holder.bindingAdapterPosition == items.size - 1 && items.size > 1
                if (wrap && ev.repeatCount == 0) {
                    list.scrollToPosition(0)
                    list.post { list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
                }
                wrap
            }
        }
    }
}
