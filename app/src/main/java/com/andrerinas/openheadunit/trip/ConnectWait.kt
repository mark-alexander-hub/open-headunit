package com.andrerinas.openheadunit.trip

/**
 * Since when a connection has been wanted, on one clock. The unit coming on starts the wait and the
 * phone's arrival restarts it, once: a phone that has to try again is a slow connection and must
 * show as one, while a unit that was simply on before its phone was near is not.
 */
internal class ConnectWait(start: Long, private val maxWaitMs: Long) {
    @Volatile var since = start
        private set
    private var arrivedAt = -1L

    @Synchronized
    fun restart(now: Long) {
        since = now
        arrivedAt = -1L
    }

    @Synchronized
    fun phoneArrived(now: Long) {
        // An arrival this old came to nothing; the next one is a new wait.
        if (arrivedAt >= 0 && now - arrivedAt <= maxWaitMs) return
        since = now
        arrivedAt = now
    }
}
