package cc.gaoxun.tvplayer

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import java.io.File

class Drive(val name: String, val dir: File, val removable: Boolean)

object Drives {
    // Places some TV boxes mount USB drives outside StorageManager's list.
    private val EXTRA_ROOTS = listOf("/storage", "/mnt/usb", "/mnt/usb_storage", "/mnt/media_rw")

    /** USB drives first, internal storage last. */
    fun list(context: Context): List<Drive> {
        val found = LinkedHashMap<String, Drive>()
        val sm = context.getSystemService(StorageManager::class.java)
        for (v in sm.storageVolumes) {
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
            val dir = directory(v) ?: continue
            if (!readable(dir)) continue
            val name = v.getDescription(context) ?: dir.name
            found.putIfAbsent(key(dir), Drive(name, dir, v.isRemovable))
        }
        for (root in EXTRA_ROOTS) {
            val children = File(root).listFiles() ?: continue
            for (dir in children) {
                if (dir.name == "emulated" || dir.name == "self" || !dir.isDirectory || !readable(dir)) continue
                found.putIfAbsent(key(dir), Drive("${context.getString(R.string.usb)} (${dir.name})", dir, true))
            }
        }
        return found.values.sortedBy { !it.removable }
    }

    private fun readable(dir: File) = dir.canRead() && dir.listFiles() != null

    private fun key(dir: File) = runCatching { dir.canonicalPath }.getOrDefault(dir.path)

    private fun directory(v: StorageVolume): File? {
        if (Build.VERSION.SDK_INT >= 30) return v.directory
        return runCatching {
            StorageVolume::class.java.getMethod("getPathFile").invoke(v) as File?
        }.getOrNull()
    }
}
