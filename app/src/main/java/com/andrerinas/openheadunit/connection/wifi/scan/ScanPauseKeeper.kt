package com.andrerinas.openheadunit.connection.wifi.scan

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * The order and the retries of [ProjectionScanPause], without Android. The setting it switches is
 * the whole unit's and cannot be read back, so the rule is: once "off" may have been sent, only a
 * confirmed "on" clears [pending]. An "on" too many is harmless, a missing one leaves the unit
 * unable to join a known network until it reboots.
 */
internal class ScanPauseKeeper(
    private val pending: () -> Boolean,
    private val setPending: (Boolean) -> Unit,
    /** Whether a command can be run at all right now. */
    private val route: suspend () -> Boolean,
    /** Sends the command, true only when it is confirmed. */
    private val switch: suspend (enable: Boolean) -> Boolean,
    private val log: (String) -> Unit = {},
) {
    private val lock = Mutex()

    /** Keeps the searches off until cancelled. A failure is tried again, not given up on. */
    suspend fun hold() {
        var failures = 0
        var announced = false
        while (true) {
            val ok = exclusively {
                if (!route()) false else {
                    // First, so that a process that dies in between still undoes it.
                    setPending(true)
                    switch(false)
                }
            }
            if (ok && !announced) {
                announced = true
                log("this unit's WiFi searches are paused for the session.")
            }
            failures = if (ok) 0 else failures + 1
            // Android can switch the searches back on for a network request, so a success is renewed.
            delay(if (ok) ScanControlRenewal.INTERVAL_MS else RETRY_MS[(failures - 1).coerceAtMost(RETRY_MS.lastIndex)])
        }
    }

    /** Puts the searches back. What it cannot do now stays [pending] for the next session or start. */
    suspend fun restore() {
        for (wait in listOf(0L) + RETRY_MS) {
            delay(wait)
            val done = exclusively {
                if (!pending()) return@exclusively true
                val on = route() && switch(true)
                if (on) {
                    setPending(false)
                    log("WiFi searches are back on.")
                }
                on
            }
            if (done) return
        }
    }

    /**
     * One command at a time, never cut short. The check is after the lock: a hold cancelled while
     * it waited for a restore must not send its "off" behind that restore's "on".
     */
    private suspend fun exclusively(command: suspend () -> Boolean): Boolean = lock.withLock {
        coroutineContext.ensureActive()
        withContext(NonCancellable) { command() }
    }

    companion object {
        val RETRY_MS = listOf(5_000L, 15_000L, 30_000L, 60_000L, 5 * 60_000L)
    }
}
