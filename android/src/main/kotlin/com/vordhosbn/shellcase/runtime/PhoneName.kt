package com.vordhosbn.shellcase.runtime

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.system.Os

/** Read the Android host name before entering Cortex, where HOSTNAME is localhost. */
internal object PhoneName {
    fun read(context: Context): String {
        val deviceName = try {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        } catch (_: SecurityException) {
            null
        }
        return choose(Os.uname().nodename, deviceName, Build.MODEL)
    }

    private val separators = Regex("[\\p{Cc}\\p{Z}]+")

    fun choose(hostname: String?, deviceName: String?, model: String?): String {
        for (candidate in listOfNotNull(hostname, deviceName, model)) {
            val name = candidate.replace(separators, " ").trim()
            if (name.isEmpty() || name.substringBefore('.').equals("localhost", ignoreCase = true) ||
                name.equals("(none)", ignoreCase = true) || name.equals(Build.UNKNOWN, ignoreCase = true)) continue
            // T3 names fit in 64 UTF-16 units. Don't cut through a surrogate pair.
            return name.take(64).dropLastWhile { it.isHighSurrogate() }.trimEnd()
        }
        return "Shellcase"
    }
}
