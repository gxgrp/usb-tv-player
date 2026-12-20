package cc.gaoxun.tvplayer

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The panel Menu opens on the left: Up/Down pick a row, OK or Left/Right change it, Back or Menu close it. Focus stays behind it. */
class SidePanel(private val context: Context, parent: ViewGroup, private val onOpenChanged: (Boolean) -> Unit = {}) {
    class Row(val icon: () -> Int, val label: String, val value: () -> String, val change: (Int) -> Unit)

    companion object {
        private const val HIDE_MS = 10_000L
        private const val SLIDE_MS = 180L
        private val KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MENU
        )

        /** The stop choice as the panel shows it. */
        fun stopValue(context: Context, videos: Int, minutes: Int): String = when {
            minutes > 0 -> context.getString(R.string.choice_min, minutes)
            videos > 0 -> context.resources.getQuantityString(R.plurals.choice_videos, videos, videos)
            else -> context.getString(R.string.dont_stop)
        }
    }

    private val view = LayoutInflater.from(context).inflate(R.layout.side_panel, parent, false)
    private val rowsView: LinearLayout = view.findViewById(R.id.panel_rows)
    private val handler = Handler(Looper.getMainLooper())
    private val autoHide = Runnable { hide() }
    private var rows: List<Row> = emptyList()
    private var selected = 0
    /** The key that closed the panel: its release is taken too, so Back doesn't also leave the screen. */
    private var closedBy = -1
    var isOpen = false
        private set

    init {
        view.visibility = View.GONE
        parent.addView(view)
    }

    fun show(list: List<Row>) {
        if (list.isEmpty()) return
        rows = list
        selected = 0
        rowsView.removeAllViews()
        repeat(rows.size) { rowsView.addView(LayoutInflater.from(context).inflate(R.layout.item_panel_row, rowsView, false)) }
        refresh()
        isOpen = true
        view.animate().cancel()
        view.visibility = View.VISIBLE
        view.translationX = -offscreen()
        view.animate().translationX(0f).setDuration(SLIDE_MS).start()
        handler.removeCallbacks(autoHide)
        handler.postDelayed(autoHide, HIDE_MS)
        onOpenChanged(true)
    }

    fun hide() {
        if (!isOpen) return
        isOpen = false
        handler.removeCallbacks(autoHide)
        view.animate().cancel()
        view.animate().translationX(-offscreen()).setDuration(SLIDE_MS).withEndAction {
            if (!isOpen) view.visibility = View.GONE
        }.start()
        onOpenChanged(false)
    }

    private fun offscreen() = if (view.width > 0) view.width.toFloat() else 400 * context.resources.displayMetrics.density

    /** Shows the rows' current values. */
    fun refresh() {
        rows.forEachIndexed { i, row ->
            val v = rowsView.getChildAt(i) ?: return@forEachIndexed
            val on = i == selected
            v.isSelected = on
            v.findViewById<ImageView>(R.id.icon).setImageResource(row.icon())
            v.findViewById<TextView>(R.id.label).text = row.label
            v.findViewById<TextView>(R.id.value).text = if (on) "‹  ${row.value()}  ›" else row.value()
        }
    }

    /** Takes the panel's keys while it's open; others, such as play/pause, go on to the screen behind. */
    fun handleKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (!isOpen) {
            if (event.action == KeyEvent.ACTION_UP && code == closedBy) {
                closedBy = -1
                return true
            }
            return false
        }
        if (code !in KEYS) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        handler.removeCallbacks(autoHide)
        handler.postDelayed(autoHide, HIDE_MS)
        val first = event.repeatCount == 0
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (first || selected > 0) move(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (first || selected < rows.size - 1) move(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (first) change(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> if (first) change(1)
            else -> if (first) {
                closedBy = code
                hide()
            }
        }
        return true
    }

    private fun move(by: Int) {
        selected = Math.floorMod(selected + by, rows.size)
        refresh()
    }

    private fun change(by: Int) {
        rows.getOrNull(selected)?.change?.invoke(by)
        refresh()
    }
}
