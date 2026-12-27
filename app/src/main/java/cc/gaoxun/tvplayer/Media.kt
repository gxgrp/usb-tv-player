package cc.gaoxun.tvplayer

import java.io.File

/** What a folder holds, each list in natural name order. */
class Listing(val folders: List<File>, val videos: List<File>, val songs: List<File>)

object Media {
    private val VIDEO = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "ts", "3gp", "flv", "mpg", "mpeg")
    private val AUDIO = setOf("mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "amr", "mka")

    /** Folders that Android, Windows and disk checks make on a drive. */
    private val SYSTEM = setOf("lost.dir", "lost+found", "system volume information", "\$recycle.bin", "recycler")
    private val FOUND = Regex("found\\.\\d{3}")

    private fun isSystem(name: String, atRoot: Boolean): Boolean {
        val n = name.lowercase()
        // Elsewhere, "Android" may well be the owner's own folder.
        return n in SYSTEM || FOUND.matches(n) || (atRoot && n == "android")
    }

    fun isVideo(f: File) = f.extension.lowercase() in VIDEO
    fun isSong(f: File) = f.extension.lowercase() in AUDIO

    /** Null if the folder can't be read. Hidden entries (".x", macOS "._x") and system folders are skipped; [root] is the drive's top. */
    fun list(dir: File, root: File): Listing? {
        val visible = try {
            dir.listFiles()?.filter { !it.name.startsWith(".") && !it.isHidden } ?: return null
        } catch (_: SecurityException) {
            return null
        }
        val folders = ArrayList<File>()
        val videos = ArrayList<File>()
        val songs = ArrayList<File>()
        for (f in visible) {
            when {
                f.isDirectory -> if (!isSystem(f.name, atRoot = dir == root)) folders.add(f)
                isVideo(f) -> videos.add(f)
                isSong(f) -> songs.add(f)
            }
        }
        return Listing(folders.sortedWith(byName), videos.sortedWith(byName), songs.sortedWith(byName))
    }

    /** Videos in this folder and all folders inside it, at most [limit]; throws [InterruptedException] once the thread is interrupted. */
    fun allVideos(dir: File, root: File, limit: Int = 50_000): List<File> {
        val out = ArrayList<File>()
        val seen = HashSet<String>()
        val pending = ArrayDeque(listOf(dir))
        while (pending.isNotEmpty() && out.size < limit) {
            checkInterrupted()
            val d = pending.removeFirst()
            if (!seen.add(runCatching { d.canonicalPath }.getOrDefault(d.path))) continue
            val l = list(d, root) ?: continue
            out.addAll(l.videos)
            pending.addAll(l.folders)
        }
        return if (out.size > limit) out.subList(0, limit) else out
    }

    /** How to name [f] from [dir]: "video" in it, "folder › video" anywhere below; null when it's elsewhere. */
    fun labelFrom(dir: File, f: File): String? {
        if (!f.path.startsWith(dir.path + File.separator)) return null
        val name = f.nameWithoutExtension.ifEmpty { f.name }
        return if (f.parentFile == dir) name else "${f.parentFile?.name} › $name"
    }

    /** The first folder after [dir] beside it, in name order, that holds videos; never outside the drive at [root]. */
    fun nextVideoFolder(root: File, dir: File): Pair<File, List<File>>? {
        if (root.path.isEmpty() || !dir.path.startsWith(root.path + File.separator)) return null
        val siblings = dir.parentFile?.let { list(it, root) }?.folders ?: return null
        return siblings.asSequence()
            .filter { byName.compare(it, dir) > 0 }
            .firstNotNullOfOrNull { f -> checkInterrupted(); list(f, root)?.videos?.takeIf { it.isNotEmpty() }?.let { f to it } }
    }

    /** True when [f] went away with its folder (a drive pulled out), rather than being one missing or bad file. */
    fun unavailable(f: File): Boolean {
        return try {
            if (f.exists()) false
            else {
                val siblings = f.parentFile?.list() ?: return true
                // A removed drive can leave its mount point behind, empty.
                siblings.isEmpty()
            }
        } catch (_: SecurityException) {
            true
        }
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
    }

    val byName: Comparator<File> = Comparator { a, b -> naturalCompare(a.name, b.name) }

    /** Compares names so "2" sorts before "10"; letters ignore case. */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }
}
