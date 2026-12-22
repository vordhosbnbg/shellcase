package com.vordhosbn.shellcase

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.vordhosbn.shellcase.navigation.Destination
import com.vordhosbn.shellcase.runtime.CortexRuntime
import com.vordhosbn.shellcase.tools.AndroidAccess
import com.vordhosbn.shellcase.ui.HostScreen

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var screen: HostScreen
    private val tick = object : Runnable {
        override fun run() {
            screen.refresh()
            consumeRequest()
            main.postDelayed(this, 350)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = CortexRuntime(this)
        screen = HostScreen(this, HostService.sessions, runtime.workspace, { runtime.ready },
            ::start, savedInstanceState?.getString("screen")?.let(Destination::parse)?.page ?: Destination.HOST)
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = android.window.OnBackInvokedCallback { screen.back() }
            screen.onUbuntuChanged = { visible ->
                if (visible) onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
            }
            if (screen.showingUbuntu) screen.onUbuntuChanged(true)
        }
        setContentView(screen.root)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Back handling for Android 12 and earlier")
    override fun onBackPressed() {
        if (!screen.back()) super.onBackPressed()
    }

    private fun start(job: Job, input: String) {
        HostService.launch(this, job, input)
        if (job == Job.SERVE) AndroidAccess.requestNotifications(this)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        screen.permissionResult(requestCode)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("screen", screen.page.key)
        super.onSaveInstanceState(outState)
    }

    // Re-read installed files when returning to the UI, including after process death.
    override fun onResume() {
        super.onResume()
        screenRequests.foreground = this
        screen.refresh(force = true)
        main.postDelayed(tick, 350)
    }

    override fun onPause() {
        if (screenRequests.foreground === this) screenRequests.foreground = null
        accessHost.requests.pause()
        main.removeCallbacks(tick)
        screen.pause()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (screenRequests.foreground === this) consumeRequest()
    }

    private fun consumeRequest() {
        if (intent?.action == "com.vordhosbn.shellcase.OPEN_SCREEN") {
            screenRequests.take(intent)?.let { openScreen(it) }
        } else if (intent?.action == "com.vordhosbn.shellcase.REVIEW_ACCESS") {
            accessHost.requests.review(this, intent)
        }
    }

    internal fun openScreen(target: Destination) = screen.open(target)

    override fun onDestroy() {
        screen.dismiss()
        super.onDestroy()
    }
}
