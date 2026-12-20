package cc.gaoxun.tvplayer

import java.io.File
import kotlin.random.Random

/** The player's play order, rebuilt from a folder scan and a few saved values when Android recreates the player. */
object Queue {
    /** [files] in play order; a shuffle comes out the same again for the same [seed], with [first] (if any) at its head. */
    fun <T> order(files: List<T>, shuffle: Boolean, seed: Long, first: T? = null): List<T> = when {
        !shuffle -> files
        first != null && first in files -> listOf(first) + files.filter { it != first }.shuffled(Random(seed))
        else -> files.shuffled(Random(seed))
    }

    /** Where to pick up: the file at [path] if it's still there, else the one now at [index]. */
    fun restoreIndex(files: List<File>, path: String?, index: Int): Int {
        val at = files.indexOfFirst { it.path == path }
        return if (at >= 0) at else index.coerceIn(0, (files.size - 1).coerceAtLeast(0))
    }
}
