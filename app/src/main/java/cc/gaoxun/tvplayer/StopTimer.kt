package cc.gaoxun.tvplayer

/** The time stop, kept as a wall-clock deadline: it runs on while the TV sleeps, which Handler delays don't. */
object StopTimer {
    /** The deadline [minutes] after [now], or 0 for no time stop. */
    fun deadline(minutes: Int, now: Long): Long = if (minutes > 0) now + minutes * 60_000L else 0L

    /** Milliseconds left before [deadline]: 0 once it has passed, [Long.MAX_VALUE] with no time stop. */
    fun left(deadline: Long, now: Long): Long =
        if (deadline <= 0) Long.MAX_VALUE else (deadline - now).coerceAtLeast(0L)

    /** Whether play may start: on screen, not paused by the user, and before the deadline. */
    fun mayPlay(visible: Boolean, wantPlay: Boolean, deadline: Long, now: Long): Boolean =
        visible && wantPlay && left(deadline, now) > 0
}
