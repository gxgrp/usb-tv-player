package cc.gaoxun.tvplayer

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private class Entry(val label: String, val icon: Int, val file: File, val drive: Drive?)

    private lateinit var title: TextView
    private lateinit var actions: View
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
    private val adapter = EntryAdapter()

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("state", MODE_PRIVATE) }
    private val resume by lazy { Resume(this) }

    /** The drive being browsed and the folder in it; both null on the drive list. */
    private var root: File? = null
    private var dir: File? = null
    private var listing: Listing? = null
    private var loadId = 0

    private val startPlayer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // Playing went on into the next folder: show that one, where Continue now points.
        val moved = result.data?.getStringExtra(PlayerActivity.EXTRA_DIR)?.let(::File) ?: return@registerForActivityResult
        val r = root ?: return@registerForActivityResult
        if (moved != dir && moved.isDirectory) {
            prefs.edit().putString("dir", moved.path).apply()
            open(r, moved)
        }
    }

    private val mediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val current = dir
            if (current != null && !current.exists()) showDrives(autoOpen = false)
            else if (current == null) showDrives(autoOpen = intent.action == Intent.ACTION_MEDIA_MOUNTED)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        title = findViewById(R.id.title)
        actions = findViewById(R.id.actions)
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
            prefs.edit().putBoolean("screenOff", !screenOff()).apply()
            showScreen()
        }
        showScreen()
        playMusic.setOnClickListener { play(PlayerActivity.MODE_MUSIC, listing?.let(::songIndex) ?: 0, shuffle = false) }
        shuffleMusic.setOnClickListener { play(PlayerActivity.MODE_MUSIC, 0, shuffle = true) }
        allow.setOnClickListener { askAccess() }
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
        io.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // A drive may have been removed while a video played.
        val current = dir
        if (current != null && !current.exists()) showDrives(autoOpen = false)
        // Back from playing: where to continue may have moved, and Menu may have switched the screen.
        else listing?.let {
            showContinue(it)
            showMusic(it)
            showScreen()
        }
    }

    private fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun hasAccess() = permissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun askAccess() = requestPermissions(permissions(), 1)

    @Deprecated("Activity result API isn't worth a dependency for one request")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (hasAccess()) {
            allow.visibility = View.GONE
            start()
        } else {
            title.text = getString(R.string.app_name)
            actions.visibility = View.GONE
            adapter.submit(emptyList())
            message.text = getString(R.string.need_access)
            message.visibility = View.VISIBLE
            allow.visibility = View.VISIBLE
            allow.requestFocus()
        }
    }

    /** Opens the last folder played if it's still there, else the drive list. */
    private fun start() {
        val last = prefs.getString("dir", null)?.let(::File)
        val lastRoot = prefs.getString("root", null)?.let(::File)
        if (last != null && lastRoot != null && last.isDirectory && last.canRead()) open(lastRoot, last)
        else showDrives(autoOpen = true)
    }

    private fun showDrives(autoOpen: Boolean) {
        root = null
        dir = null
        listing = null
        val id = ++loadId
        io.execute {
            val drives = Drives.list(this)
            main.post {
                if (id != loadId) return@post
                val usb = drives.filter { it.removable }
                if (autoOpen && usb.size == 1) {
                    open(usb[0].dir, usb[0].dir)
                    return@post
                }
                title.text = getString(R.string.drives)
                actions.visibility = View.GONE
                showMessage(if (usb.isEmpty()) getString(R.string.no_drives) else null)
                adapter.submit(drives.map {
                    Entry(it.name, if (it.removable) R.drawable.ic_drive else R.drawable.ic_folder, it.dir, it)
                })
                list.post { list.getChildAt(0)?.requestFocus() }
            }
        }
    }

    private fun open(driveRoot: File, folder: File, focus: File? = null) {
        root = driveRoot
        dir = folder
        listing = null
        val id = ++loadId
        title.text = folder.path
        io.execute {
            val l = Media.list(folder)
            // Counted after the list shows, since a whole drive can take a while.
            if (l != null && l.folders.isNotEmpty()) io.execute {
                val all = Media.allVideos(folder).size
                main.post { if (id == loadId) showShuffleAll(all, l) }
            }
            main.post {
                if (id != loadId) return@post
                listing = l
                if (l == null) {
                    actions.visibility = View.GONE
                    adapter.submit(emptyList())
                    showMessage(getString(R.string.cant_read))
                    return@post
                }
                val entries = l.folders.map { Entry(it.name, R.drawable.ic_folder, it, null) } +
                    l.videos.map { Entry(it.name, R.drawable.ic_video, it, null) } +
                    l.songs.map { Entry(it.name, R.drawable.ic_music, it, null) }
                adapter.submit(entries)
                showMessage(if (entries.isEmpty()) getString(R.string.empty_folder) else null)

                playVideos.text = getString(R.string.play_videos, l.videos.size)
                showMusic(l)
                playVideos.visibility = if (l.videos.isNotEmpty()) View.VISIBLE else View.GONE
                showContinue(l)
                shuffleVideos.visibility = if (l.videos.size > 1) View.VISIBLE else View.GONE
                shuffleAll.visibility = View.GONE
                stopAfter.visibility = playVideos.visibility
                screen.visibility = playVideos.visibility
                playMusic.visibility = if (l.songs.isNotEmpty()) View.VISIBLE else View.GONE
                shuffleMusic.visibility = if (l.songs.size > 1) View.VISIBLE else View.GONE
                actions.visibility = if (l.videos.isEmpty() && l.songs.isEmpty()) View.GONE else View.VISIBLE

                val at = focus?.let { f -> entries.indexOfFirst { it.file == f } } ?: -1
                when {
                    at >= 0 -> {
                        list.scrollToPosition(at)
                        list.post { list.findViewHolderForAdapterPosition(at)?.itemView?.requestFocus() }
                    }
                    actions.isVisible ->
                        listOf(continueVideos, playVideos, playMusic).first { it.isVisible }.requestFocus()
                    else -> list.post { list.getChildAt(0)?.requestFocus() }
                }
            }
        }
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
        // Back from playing part way: Continue is what you'd press next.
        if (name != null && !wasShown && playVideos.hasFocus()) continueVideos.requestFocus()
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
        stopAfter.visibility = View.VISIBLE
        screen.visibility = View.VISIBLE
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
    private fun screenOff() = prefs.getBoolean("screenOff", false)

    private fun showScreen() = screen.setText(if (screenOff()) R.string.screen_off else R.string.screen_on)

    /** Count and minutes for each choice, in the order shown. */
    private val stopChoices = listOf(0 to 0) + (1..10).map { it to 0 } + listOf(15, 30, 45, 60, 90, 120).map { 0 to it }

    private fun chooseStop() {
        val labels = stopChoices.map { (n, min) ->
            when {
                min > 0 -> getString(R.string.after_min, min)
                n > 0 -> resources.getQuantityString(R.plurals.after_videos, n, n)
                else -> getString(R.string.dont_stop)
            }
        }.toTypedArray()
        val now = stopChoices.indexOf(stopAfterCount() to stopMinutes()).coerceAtLeast(0)
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.stop_title)
            .setSingleChoiceItems(labels, now) { dialog, which ->
                val (n, min) = stopChoices[which]
                prefs.edit().putInt("stopAfter", n).putInt("stopMinutes", min).apply()
                showStopAfter()
                dialog.dismiss()
            }
            .show()
            // The remote starts on the current choice, once the list has laid out.
            .listView.let { list -> list.post { list.setSelection(now) } }
    }

    private fun showMessage(text: String?) {
        message.text = text
        message.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun onEntry(e: Entry) {
        val l = listing
        when {
            e.drive != null -> open(e.drive.dir, e.drive.dir)
            e.file.isDirectory -> open(root ?: e.file, e.file)
            l != null && Media.isVideo(e.file) -> play(PlayerActivity.MODE_VIDEO, l.videos.indexOf(e.file), false)
            l != null && Media.isSong(e.file) -> play(PlayerActivity.MODE_MUSIC, l.songs.indexOf(e.file), false)
        }
    }

    private fun play(mode: String, start: Int, shuffle: Boolean, all: Boolean = false) {
        val folder = dir ?: return
        prefs.edit().putString("dir", folder.path).putString("root", root?.path).apply()
        startPlayer.launch(
            Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_DIR, folder.path)
                .putExtra(PlayerActivity.EXTRA_ROOT, root?.path)
                .putExtra(PlayerActivity.EXTRA_MODE, mode)
                .putExtra(PlayerActivity.EXTRA_START, start.coerceAtLeast(0))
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
            else -> open(r, current.parentFile!!, focus = current)
        }
    }

    private inner class EntryAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var items: List<Entry> = emptyList()

        fun submit(entries: List<Entry>) {
            items = entries
            @Suppress("NotifyDataSetChanged")
            notifyDataSetChanged()
            list.scrollToPosition(0)
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_entry, parent, false)
            return object : RecyclerView.ViewHolder(v) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val e = items[position]
            val v = holder.itemView as TextView
            v.text = e.label
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(e.icon, 0, 0, 0)
            v.setOnClickListener { items.getOrNull(holder.bindingAdapterPosition)?.let(::onEntry) }
        }
    }
}
