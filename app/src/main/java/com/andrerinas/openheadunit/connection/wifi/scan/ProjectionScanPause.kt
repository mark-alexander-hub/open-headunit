package com.andrerinas.openheadunit.connection.wifi.scan

import android.content.Context
import android.os.Build
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.LibsuAvailability
import com.andrerinas.openheadunit.utils.OemAppManager
import com.andrerinas.openheadunit.utils.WifiStackRecovery
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Stops this unit's own WiFi searches for the length of a session.
 *
 * Every search takes the radio off the channel the phone is on. On the K9 the search itself is
 * short, but after it Android asks each public hotspot in range about itself (Passpoint, ANQP) and
 * waits two seconds on that hotspot's channel for an answer a moving car never gets. Every freeze
 * of 0.8 s or longer on 19 Dec 2026, 13 in 247 minutes, sat next to one of those queries.
 *
 * Android 8-10 only: that is where [WifiScanSwitch]'s call exists. It leaves the WiFi Direct group
 * alone and also stops the unit joining a known network meanwhile. A reboot undoes it, so nothing
 * here can outlive one. Later versions, and units without root, have [WifiScanControl].
 */
object ProjectionScanPause {

    /** A link drop usually comes straight back; the searches wait this long before they resume. */
    private const val RESUME_HOLD_MS = 45_000L

    val isSupported: Boolean get() = Build.VERSION.SDK_INT in 26..29

    // Its own scope: the service's is cancelled on destroy, which is exactly when the undo runs.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var job: Job? = null

    @Synchronized
    fun onSessionStarted(context: Context) {
        val app = context.applicationContext
        job?.cancel()
        job = null
        if (!isSupported || !App.provide(app).settings.pauseWifiScanWhileProjecting) return
        job = scope.launch {
            // Android can switch the searches back on for a network request, so ask again.
            while (isActive) {
                if (!lock.withLock { pause(app) }) return@launch
                delay(ScanControlRenewal.INTERVAL_MS)
            }
        }
    }

    /** Also the recovery path on process start, after a session that never ended cleanly. */
    @Synchronized
    fun onSessionEnded(context: Context, holdForResume: Boolean = false) {
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch {
            if (holdForResume) delay(RESUME_HOLD_MS)
            // Only the wait can be cancelled, never the restore itself.
            withContext(NonCancellable) { lock.withLock { resume(app) } }
        }
    }

    private suspend fun pause(context: Context): Boolean = withContext(NonCancellable) {
        val settings = App.provide(context).settings
        if (!ensureRoute(context)) return@withContext false
        val first = !settings.wifiScanPausedBySession
        // Flag first: if the process dies in between, the next start still undoes it.
        settings.wifiScanPausedBySession = true
        val ok = run(context, "off")
        if (ok && first) AppLog.i("ProjectionScanPause: this unit's WiFi searches are paused for the session.")
        if (!ok && first) settings.wifiScanPausedBySession = false
        ok
    }

    private suspend fun resume(context: Context) {
        val settings = App.provide(context).settings
        if (!settings.wifiScanPausedBySession || !ensureRoute(context)) return
        if (run(context, "on")) {
            settings.wifiScanPausedBySession = false
            AppLog.i("ProjectionScanPause: WiFi searches are back on.")
        }
    }

    internal fun command(apkPath: String, state: String): String =
        "CLASSPATH='$apkPath' app_process /system/bin ${WifiScanSwitch::class.java.name} $state"

    private suspend fun run(context: Context, state: String): Boolean {
        val (code, out) = try {
            OemAppManager.executeCommand(context, command(context.applicationInfo.sourceDir, state))
        } catch (e: Exception) {
            -1 to (e.message ?: e.javaClass.simpleName)
        }
        val ok = code == 0 && out.contains(WifiScanSwitch.DONE)
        if (!ok) AppLog.w("ProjectionScanPause: could not switch WiFi searches $state (code=$code): ${out.take(200)}")
        return ok
    }

    private suspend fun ensureRoute(context: Context): Boolean {
        if (OemAppManager.checkAvailableBackend() != OemAppManager.ExecutionBackend.NONE) return true
        // As in ProjectionAirplaneMode: ask for root only where the user already granted it.
        if (App.provide(context).settings.wifiRestartRootGranted && LibsuAvailability.usable() &&
            Shell.isAppGrantedRoot() == null && WifiStackRecovery.requestRoot()) return true
        AppLog.w("ProjectionScanPause: no root and no local ADB, WiFi searches stay on.")
        return false
    }
}
