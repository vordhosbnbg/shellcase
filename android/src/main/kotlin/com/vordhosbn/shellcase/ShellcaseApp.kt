package com.vordhosbn.shellcase

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.content.Context
import com.vordhosbn.shellcase.access.AccessHost
import com.vordhosbn.shellcase.bluetooth.BluetoothHost
import com.vordhosbn.shellcase.camera.CameraHost
import com.vordhosbn.shellcase.cellular.CellHost
import com.vordhosbn.shellcase.gps.GpsHost
import com.vordhosbn.shellcase.microphone.MicHost
import com.vordhosbn.shellcase.navigation.ScreenRequests
import com.vordhosbn.shellcase.nfc.NfcHost
import com.vordhosbn.shellcase.sensors.SensorHost
import com.vordhosbn.shellcase.usb.UsbHost
import com.vordhosbn.shellcase.wifi.WifiHost

class ShellcaseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Count visible activities so opening Camera or Microphone keeps foreground checks.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0

            override fun onActivityStarted(activity: Activity) {
                if (++started == 1) HostService.health.setVisible(true)
            }

            override fun onActivityStopped(activity: Activity) {
                if (--started == 0) HostService.health.setVisible(false)
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    // One set of attachment grants across activities and the running T3 service.
    internal val usb by lazy { UsbHost(this) }
    internal val bluetooth by lazy { BluetoothHost(this) }
    internal val wifi by lazy { WifiHost(this) }
    internal val cellular by lazy { CellHost(this) }
    internal val nfc by lazy { NfcHost(this) }
    internal val gps by lazy { GpsHost(this) }
    internal val sensors by lazy { SensorHost(this) }
    internal val camera by lazy { CameraHost(this) }
    internal val mic by lazy { MicHost(this) }
    internal val screens by lazy { ScreenRequests(this) }
    internal val access by lazy { AccessHost(this) }
}

internal val Context.usbHost get() = (applicationContext as ShellcaseApp).usb
internal val Context.bluetoothHost get() = (applicationContext as ShellcaseApp).bluetooth
internal val Context.wifiHost get() = (applicationContext as ShellcaseApp).wifi
internal val Context.cellHost get() = (applicationContext as ShellcaseApp).cellular
internal val Context.nfcHost get() = (applicationContext as ShellcaseApp).nfc
internal val Context.gpsHost get() = (applicationContext as ShellcaseApp).gps
internal val Context.sensorHost get() = (applicationContext as ShellcaseApp).sensors
internal val Context.cameraHost get() = (applicationContext as ShellcaseApp).camera
internal val Context.micHost get() = (applicationContext as ShellcaseApp).mic
internal val Context.screenRequests get() = (applicationContext as ShellcaseApp).screens
internal val Context.accessHost get() = (applicationContext as ShellcaseApp).access
