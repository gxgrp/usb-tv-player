package cc.gaoxun.tvplayer

/** The time stop, kept as a wall-clock deadline: it runs on while the TV sleeps, which Handler delays don't. */
object StopTimer {
    /** The stop choices as (videos, minutes), in the order Left and Right step through them; (0, 0) is don't stop. */
    val CHOICES: List<Pair<Int, Int>> = listOf(0 to 0) + (1..10).map { it to 0 } + listOf(15, 30, 45, 60, 90, 120).map { 0 to it }

    /** The choice [by] steps from [current], wrapping around; one not in the list steps from don't stop. */
    fun step(current: Pair<Int, Int>, by: Int): Pair<Int, Int> {
        val at = CHOICES.indexOf(current).coerceAtLeast(0)
        return CHOICES[Math.floorMod(at + by, CHOICES.size)]
    }

    /** The deadline [minutes] after [now], or 0 for no time stop. */
    fun deadline(minutes: Int, now: Long): Long = if (minutes > 0) now + minutes * 60_000L else 0L

    /** Milliseconds left before [deadline]: 0 once it has passed, [Long.MAX_VALUE] with no time stop. */
    fun left(deadline: Long, now: Long): Long =
        if (deadline <= 0) Long.MAX_VALUE else (deadline - now).coerceAtLeast(0L)

    /** Whether play may start: on screen, not paused by the user, and before the deadline. */
    fun mayPlay(visible: Boolean, wantPlay: Boolean, deadline: Long, now: Long): Boolean =
        visible && wantPlay && left(deadline, now) > 0
}
