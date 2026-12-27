package com.andrerinas.openheadunit.connection.wifi.scan

import android.os.IBinder
import kotlin.system.exitProcess

/**
 * A command, not a part of the app: a root or adb shell runs [main] through `app_process`, because
 * the call below needs a permission no app gets. It asks Android 8-10 to stop, or start again, the
 * unit's own search for WiFi networks. The same call [WifiScanUserService] makes through Shizuku,
 * which a unit with root does not need. Named in proguard-project.txt.
 */
object WifiScanSwitch {
    const val DONE = "scan-switch: done"

    @JvmStatic
    fun main(args: Array<String>) {
        val enable = when (args.firstOrNull()) {
            "on" -> true
            "off" -> false
            else -> { println("usage: on|off"); exitProcess(2) }
        }
        try {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "wifi") as IBinder
            val wifi = Class.forName("android.net.wifi.IWifiManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            Class.forName("android.net.wifi.IWifiManager")
                .getMethod("enableWifiConnectivityManager", Boolean::class.javaPrimitiveType)
                .invoke(wifi, enable)
            println(DONE)
            exitProcess(0)
        } catch (e: Throwable) {
            println("scan-switch: failed: ${e.cause ?: e}")
            exitProcess(1)
        }
    }
}
