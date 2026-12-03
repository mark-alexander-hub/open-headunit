package com.andrerinas.openheadunit.trip

import android.content.Context
import android.os.SystemClock
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ScreenPower

/** When a Bluetooth connect from the phone is left unanswered because the user is watching something. */
object ParkedPolicy {

    /** Long enough for a film; after it a forgotten hold cannot keep the next drive from starting. */
    const val MAX_HOLD_MS = 3 * 60 * 60 * 1000L

    /**
     * @param ageMs since a Parked app was opened, on a clock that restarts with the unit, so a
     *   reboot reads as negative and ends the hold.
     * @param screenOn null when it cannot be read. Only a lit screen holds: a dark one is a unit
     *   nobody is watching, and the phone arriving then is a drive beginning.
     */
    fun holdsAutoStart(ageMs: Long, screenOn: Boolean?): Boolean =
        ageMs in 0 until MAX_HOLD_MS && screenOn == true

    /** A break in a film is shorter than this; a unit left dark for longer has been put down. */
    const val MIN_DARK_MS = 15 * 60 * 1000L

    /**
     * Whether someone picking the unit up finds the hold over, so the head unit can go back to
     * waiting for the phone. A young hold on a unit that was never dark for long is someone coming
     * back to the film.
     *
     * @param ageMs as in [holdsAutoStart]; negative is a reboot, which ends it too.
     * @param longestDarkMs the longest the screen stayed dark since the Parked app was opened.
     */
    fun endsAtWake(ageMs: Long, longestDarkMs: Long): Boolean =
        ageMs !in 0 until MAX_HOLD_MS || longestDarkMs >= MIN_DARK_MS
}

/**
 * Keeps Android Auto from taking the screen back while a Parked app is open.
 *
 * Opening the head unit wakes the phone, and the phone then starts a session over whatever is on
 * the screen - which, a second after a Parked tile is tapped, is the video. So the tile stops the
 * head unit and raises this hold; the phone's Bluetooth connecting is then left alone while the
 * screen is lit. Coming back to the head unit's own screen ends it, and so does a dark screen.
 * [ParkedWatchService] ends it for a unit that was put down and picked up again.
 */
object ParkedMode {

    private const val PREFS = "trip_log"
    private const val KEY_SINCE = "parked-since"

    fun enter(context: Context) {
        // commit: the head unit is stopped straight after this and its process may go with it.
        prefs(context).edit().putLong(KEY_SINCE, SystemClock.elapsedRealtime()).commit()
        AppLog.i("ParkedMode: on - Android Auto stays asleep until the head unit is opened again")
        ParkedWatchService.start(context)
    }

    fun leave(context: Context, why: String) {
        val p = prefs(context)
        if (!p.contains(KEY_SINCE)) return
        p.edit().remove(KEY_SINCE).commit()
        AppLog.i("ParkedMode: off, $why")
        ParkedWatchService.stop(context)
    }

    fun isOn(context: Context): Boolean = prefs(context).contains(KEY_SINCE)

    /** Asked when the phone's Bluetooth connects. Ends a hold that no longer applies. */
    fun holdsAutoStart(context: Context): Boolean {
        val since = prefs(context).getLong(KEY_SINCE, -1L)
        if (since < 0) return false
        val hold = ParkedPolicy.holdsAutoStart(
            SystemClock.elapsedRealtime() - since, ScreenPower.isInteractive(context)
        )
        if (!hold) leave(context, "the screen is dark or the hold ran out")
        return hold
    }

    /**
     * Asked when someone is at the unit again. Ends a hold nobody is watching under and says so,
     * so the head unit can be started again; a hold someone is coming back to is left alone.
     */
    fun endedByWake(context: Context, longestDarkMs: Long): Boolean {
        val since = prefs(context).getLong(KEY_SINCE, -1L)
        if (since < 0) return false
        val age = SystemClock.elapsedRealtime() - since
        if (!ParkedPolicy.endsAtWake(age, longestDarkMs)) return false
        leave(context, "picked up ${age / 60_000} min after it began, dark for up to ${longestDarkMs / 60_000} min")
        return true
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
