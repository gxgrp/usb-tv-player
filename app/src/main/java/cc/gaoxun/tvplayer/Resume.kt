package cc.gaoxun.tvplayer

import android.content.Context
import java.io.File

/** Where each video stopped, and the video and song a folder's in-order play continues from. */
class Resume(context: Context) {
    private val prefs = context.getSharedPreferences("resume", Context.MODE_PRIVATE)

    fun position(f: File): Long = prefs.getLong("pos:" + f.path, 0L)

    fun save(f: File, positionMs: Long, durationMs: Long) {
        // Too near either end to be worth coming back to.
        if (positionMs < 10_000 || durationMs <= 0 || durationMs - positionMs < 30_000) clear(f)
        else prefs.edit().putLong("pos:" + f.path, positionMs).apply()
    }

    fun clear(f: File) = prefs.edit().remove("pos:" + f.path).apply()

    /** The file name in [dir] that "Continue" starts from, if any. */
    fun next(dir: File): String? = prefs.getString("next:" + dir.path, null)

    fun setNext(dir: File, name: String?) =
        prefs.edit().apply { if (name == null) remove("next:" + dir.path) else putString("next:" + dir.path, name) }.apply()

    /** The video played last, in any folder and order, unless it ended with nothing after it. */
    fun last(): File? = prefs.getString("last", null)?.let(::File)

    fun setLast(f: File?) = prefs.edit().apply { if (f == null) remove("last") else putString("last", f.path) }.apply()

    /** The song file name in [dir] that "Play music" starts from, if any. */
    fun song(dir: File): String? = prefs.getString("song:" + dir.path, null)

    fun setSong(dir: File, name: String) = prefs.edit().putString("song:" + dir.path, name).apply()
}
