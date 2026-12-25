package cc.gaoxun.tvplayer

/** Carries on with a file that fails part way, rather than losing the rest of it. */
class Recovery {
    enum class Kind { READ, DECODE, DECODER_INIT, OTHER }

    sealed interface Step {
        /** Again from the same place; with the software decoder when [software] is set. */
        data object Retry : Step
        data class JumpTo(val positionMs: Long) : Step
        data object GiveUp : Step
    }

    /** The software decoder comes first, for the rest of the file the TV's own decoder failed on. */
    @Volatile
    var software = false
        private set

    private var path: String? = null
    private var retried = false
    private var jumps = 0
    private var lastAt = 0L

    fun next(path: String, positionMs: Long, durationMs: Long, kind: Kind): Step {
        if (path != this.path) reset(path)
        // Played well past the last trouble: this is a new one.
        else if (positionMs > lastAt + CLEAR_MS) {
            retried = false
            jumps = 0
        }
        val at = maxOf(positionMs, lastAt)
        lastAt = at
        when (kind) {
            Kind.OTHER -> return Step.GiveUp
            Kind.READ -> if (!retried) {
                retried = true
                return Step.Retry
            }
            Kind.DECODE, Kind.DECODER_INIT -> if (!software) {
                software = true
                return Step.Retry
            }
        }
        if (kind == Kind.DECODER_INIT || jumps >= JUMPS_MS.size) return Step.GiveUp
        val to = at + JUMPS_MS[jumps++]
        if (to >= durationMs) return Step.GiveUp
        lastAt = to
        return Step.JumpTo(to)
    }

    /** Another file plays now. True if the player has to load its decoder again to leave the software one. */
    fun moved(path: String): Boolean {
        if (path == this.path) return false
        val was = software
        reset(path)
        return was
    }

    private fun reset(path: String) {
        this.path = path
        software = false
        retried = false
        jumps = 0
        lastAt = 0L
    }

    private companion object {
        const val CLEAR_MS = 30_000L
        /** Growing, since play restarts from the key frame before, which can lie ahead of the bad part. */
        val JUMPS_MS = longArrayOf(5_000, 10_000, 20_000, 40_000)
    }
}
