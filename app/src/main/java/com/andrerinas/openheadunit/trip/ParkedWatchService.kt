package com.andrerinas.openheadunit.trip

import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.main.MainActivity
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ScreenPower
import com.andrerinas.openheadunit.utils.Settings

/**
 * Brings the head unit back after a Parked app.
 *
 * The tile stops the head unit so nothing listens for the phone, and only opening it again undid
 * that. Nobody opens it again after a film at home: the next thing that happens is the unit being
 * picked up for a drive, and it sat there unlocked and silent because nothing was waking the phone.
 *
 * So this stays behind while the hold is on and watches the screen. A unit that went dark for long
 * enough is no longer being watched, and the next time someone is at it the head unit is started
 * again, the way the phone's Bluetooth would. A service because the screen can only be heard by a
 * process that is alive, and on some units the unlock broadcast never reaches one that is not.
 */
class ParkedWatchService : Service() {

    private var listening = false
    private var darkSince = 0L
    private var longestDarkMs = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> darkSince = SystemClock.elapsedRealtime()
                Intent.ACTION_SCREEN_ON -> {
                    noteLit()
                    // Behind a lock screen the screen coming on is not yet someone using the unit.
                    if (!keyguardLocked()) onSomeoneThere()
                }
                Intent.ACTION_USER_PRESENT -> {
                    noteLit()
                    onSomeoneThere()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        } catch (e: Exception) {
            AppLog.w("ParkedWatchService: could not stay in the foreground: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!ParkedMode.isOn(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!listening) {
            // Found dark on a restart, it has been dark since some earlier moment nobody recorded.
            // From now is the cautious reading: it can only end the hold later, never sooner.
            if (ScreenPower.isInteractive(this) == false) darkSince = SystemClock.elapsedRealtime()
            ContextCompat.registerReceiver(
                this, screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            listening = true
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (listening) {
            try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
            listening = false
        }
        super.onDestroy()
    }

    private fun noteLit() {
        if (darkSince <= 0L) return
        longestDarkMs = maxOf(longestDarkMs, SystemClock.elapsedRealtime() - darkSince)
        darkSince = 0L
    }

    private fun onSomeoneThere() {
        if (!ParkedMode.isOn(this)) {
            stopSelf()
            return
        }
        if (!ParkedMode.endedByWake(this, longestDarkMs)) return
        // Only a unit that starts with the phone's Bluetooth: any other waits to be opened.
        if (Settings.getAutoStartBtMacs(this).isNotEmpty()) {
            try {
                ContextCompat.startForegroundService(
                    this, Intent(this, AapService::class.java).setAction(AapService.ACTION_BT_AUTO_START)
                )
                AppLog.i("ParkedWatchService: the head unit is waiting for the phone again")
            } catch (e: Exception) {
                AppLog.w("ParkedWatchService: could not start the head unit: ${e.message}")
            }
        }
        stopSelf()
    }

    private fun keyguardLocked(): Boolean = try {
        (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
    } catch (e: Exception) {
        false
    }

    private fun notification() = NotificationCompat.Builder(this, App.defaultChannel)
        .setSmallIcon(R.drawable.ic_stat_aa)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setOngoing(true)
        .setContentTitle(getString(R.string.parked_watch_title))
        .setContentText(getString(R.string.parked_watch_text))
        .setContentIntent(
            PendingIntent.getActivity(
                this, 102,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE
                else PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    companion object {
        private const val NOTIFICATION_ID = 4207

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ParkedWatchService::class.java))
            } catch (e: Exception) {
                AppLog.w("ParkedWatchService: could not start: ${e.message}")
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ParkedWatchService::class.java))
            } catch (e: Exception) {
                AppLog.w("ParkedWatchService: could not stop: ${e.message}")
            }
        }
    }
}
